package com.fotoframe.engine

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil.imageLoader
import coil.request.ImageRequest
import com.fotoframe.App
import com.fotoframe.data.db.Photo
import com.fotoframe.source.DeleteResult
import com.fotoframe.source.SmbSource
import com.fotoframe.data.prefs.FitMode
import com.fotoframe.data.prefs.SlideshowSettings
import com.fotoframe.data.prefs.enabledMuseums
import com.fotoframe.data.prefs.ncConfigured
import com.fotoframe.data.prefs.musicVolumeAt
import com.fotoframe.data.prefs.sleepingAt
import com.fotoframe.source.Folder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/**
 * Кадр на экране. Обычно это один снимок, но два вертикальных
 * показываются рядом: поодиночке такой снимок либо теряет при обрезке
 * половину изображения, либо оставляет широкие поля по бокам, а вдвоём
 * они заполняют экран целиком.
 */
data class Slide(
    val photo: Photo,
    val displayUrl: String,
    val second: Photo? = null,
    val secondUrl: String? = null
) {
    val isPair: Boolean get() = second != null && secondUrl != null

    /** Все снимки кадра — например, чтобы отметить показанными. */
    val photos: List<Photo> get() = if (second != null) listOf(photo, second) else listOf(photo)
}

/**
 * Состояние обзора папок.
 *
 * Один обзор обслуживает любой источник: и сетевую папку, и Яндекс.Диск —
 * оба умеют перечислять подпапки через общий интерфейс.
 */
data class BrowseState(
    val visible: Boolean = false,
    val sourceId: String = "",
    val title: String = "",
    /** Для чего выбирают папку: "photos" (по умолчанию) или "music". */
    val purpose: String = "photos",
    /** Текущий путь внутри источника. */
    val path: String = "",
    /** Путь, откуда пришли, — для кнопки «наверх». */
    val stack: List<String> = emptyList(),
    val entries: List<Folder> = emptyList(),
    /** Название текущей папки — для папок устройства, где путь это номер альбома. */
    val pathName: String = "",
    val loading: Boolean = false,
    val error: String? = null
)

data class SlideshowState(
    val current: Slide? = null,
    val settings: SlideshowSettings = SlideshowSettings(),
    val totalPhotos: Int = 0,
    val paused: Boolean = false,
    val message: String? = null,

    /** Пользователь ушёл назад по истории — показ на паузе, пока не вернётся. */
    val inHistory: Boolean = false,

    /**
     * Ручное увеличение с пульта. 1 — как есть. Пока кадр увеличен,
     * автосмена стоит: рассматривать снимок и одновременно ждать, что он
     * уедет по таймеру, — плохое сочетание.
     */
    val zoom: Float = 1f,

    /** Смещение увеличенного кадра, -1..1 — доля от максимально возможного сдвига. */
    val panX: Float = 0f,
    val panY: Float = 0f,

    /** Меню действий над кадром. Пока открыто, показ стоит. */
    val menu: ActionMenu? = null,

    /** Системный диалог удаления, который должна показать Activity. */
    val pendingDelete: PendingDelete? = null,

    /** Погода для подписи; null — выключена или пока не загрузилась. */
    val weather: Weather? = null,

    /** 1.3: рамка спит по расписанию экрана — чёрный экран или тусклые часы, ни показа, ни загрузок. */
    val settingsLoaded: Boolean = false,
    val running: Boolean = false,
    val sleeping: Boolean = false
) {
    val zoomed: Boolean get() = zoom > 1.01f
}

/** Город из поиска для погоды. */
data class City(val name: String, val region: String, val lat: Float, val lon: Float)

/** Запрос системного подтверждения на удаление локального файла. */
data class PendingDelete(val photoId: Long, val request: android.app.PendingIntent)

/**
 * Пункт меню действий. [photoId] — скрыть этот снимок; [openSettings] —
 * открыть настройки (делает Activity); ни того ни другого — закрыть меню.
 */
data class MenuItem(
    val label: String,
    val photoId: Long? = null,
    /** 2.1: скрыть вместе с [photoId] и этот — второй снимок пары. */
    val alsoPhotoId: Long? = null,
    val openSettings: Boolean = false,
    /** Убрать файл из хранилища. Требует подтверждения — см. [ActionMenu.confirm]. */
    val deleteId: Long? = null,
    /** Повернуть снимок на [rotateBy] градусов. Меню при этом остаётся открытым. */
    val rotateId: Long? = null,
    val favoriteId: Long? = null,
    val details: Boolean = false,
    /** 2.2: взять этот снимок фоном за рамой. */
    val wallId: Long? = null,
    val rotateBy: Int = 0
)

/**
 * @param confirm true — это второй шаг: подтверждение удаления файла.
 *   Удаление в один клик с пульта — слишком лёгкий способ потерять снимок.
 * @param subtitle пояснение над списком (имя файла при подтверждении)
 */
data class ActionMenu(
    val items: List<MenuItem>,
    val selected: Int = 0,
    val confirm: Boolean = false,
    val subtitle: String? = null
)

class SlideshowViewModel(app: Application) : AndroidViewModel(app) {

    private val application = app as App
    private val dao = application.database.photoDao()
    private val picker = PhotoPicker(dao)
    private val indexer = Indexer(dao, application.settingsStore)
    private val filter = ContentFilter(dao)
    private val enricher = PhotoEnricher(application, dao, application.sources)

    private val _state = MutableStateFlow(SlideshowState())
    val state: StateFlow<SlideshowState> = _state.asStateFlow()

    private var browseJob: Job? = null
    private val _browse = MutableStateFlow(BrowseState())
    val browse: StateFlow<BrowseState> = _browse.asStateFlow()

    private var loop: Job? = null

    /** Когда сменился кадр в последний раз. От этого момента идёт отсчёт. */
    private var lastAdvanceAt = 0L

    /** Следующий кадр готовится, пока показывается текущий. */
    /**
     * Очередь готовых кадров. Готовый — значит ссылка получена, файл
     * скачан, дата и лица разобраны; у ближайших [MEMORY_AHEAD] картинка
     * ещё и раскодирована в память. Держать раскодированными все нельзя:
     * на 4K это по 33 МБ на кадр. А скачанные лежат на диске и
     * раскодируются за долю секунды — этого хватает, чтобы перемотка
     * вперёд не упиралась в сеть.
     */
    private val queue = ArrayDeque<Slide>()
    private val lowMemory = (app.getSystemService(android.content.Context.ACTIVITY_SERVICE)
        as android.app.ActivityManager).let { it.isLowRamDevice || it.memoryClass <= 128 }
    private val memoryAhead = if (lowMemory) 1 else MEMORY_AHEAD
    private val queueDepth = if (lowMemory) 2 else PREFETCH_DEPTH
    private var fillJob: Job? = null
    private var warmJob: Job? = null

    /** Ручное обновление уже идёт — повторное нажатие не запускает второе. */
    private var indexing = false
    private var pendingReindex: ((String) -> Unit)? = null
    private var selectionRevision = 0
    private var changingSelection = false

    /**
     * Лента показанных кадров. Кнопка «влево» отматывает по ней назад,
     * «вправо» — вперёд и дальше к новым. Держим два десятка: этого хватает,
     * чтобы вернуться к понравившемуся снимку, и не растёт память.
     */
    private val history = ArrayDeque<Slide>()

    /** Где мы в истории. -1 значит «на живом краю», история не листается. */
    private var historyPos = -1

    /**
     * Смена кадра — по одному за раз. Её вызывают и цикл по таймеру, и
     * кнопка «вправо», и ошибка загрузки; без замка две смены могли идти
     * одновременно и отмечать показанными два снимка за один интервал.
     */
    private val advanceLock = Mutex()

    /** Кадров подряд, которые не удалось загрузить. */
    private var loadFailures = 0

    private var weatherJob: Job? = null

    private val weatherService = WeatherService(application.sources)
    private val videoProbe = VideoProbe(application, application.sources)
    private val _nowPlaying = MutableStateFlow<String?>(null)

    /** Что сейчас играет — для подписи в настройках. */
    val nowPlaying: StateFlow<String?> = _nowPlaying.asStateFlow()

    private val music = MusicPlayer(application, application.sources, viewModelScope) { _nowPlaying.value = it }

    /** Найденные города для выбора в настройках. */
    private val _cities = MutableStateFlow<List<City>>(emptyList())
    val cities: StateFlow<List<City>> = _cities.asStateFlow()

    private val _hidden = MutableStateFlow<List<Photo>>(emptyList())

    /** Скрытые с пульта снимки — для списка в настройках. */
    val hiddenPhotos: StateFlow<List<Photo>> = _hidden.asStateFlow()

    /** Показ идёт в экранной заставке — музыка там только по отдельной настройке. */
    private var inScreensaver = false

    /** Настройки прочитаны с диска — до этого кадры не собираются. */
    private val settingsReady = kotlinx.coroutines.CompletableDeferred<Unit>()

    init {
        viewModelScope.launch {
            var lastSources: List<String?>? = null
            var lastComposition: List<Boolean>? = null

            var lastMinVideo: Int? = null
            var lastArt: Pair<String, Set<String>>? = null
            application.settingsStore.settings.collect { s ->
                val previous = _state.value.settings
                _state.value = _state.value.copy(settings = s, settingsLoaded = true)
                // Первые настройки с диска пришли — показ может собирать кадры.
                // До этого в состоянии стояли значения по умолчанию, и первые
                // пять кадров очереди собирались по ним: пары включены, музыка
                // выключена, фильтр по умолчанию. Отсюда «выключил пары, а
                // они всё равно идут» после каждого запуска.
                if (!settingsReady.isCompleted) settingsReady.complete(Unit)

                // Пары и отсев серий решаются при сборке кадра, а очередь
                // держит собранные заранее: выключил пары — ещё пять
                // кадров шли парами. Теперь очередь сбрасывается.
                // Исходники Диска вместо превью — тоже: очередь собрана с превью.
                val composition = listOf(s.pairPortraits, s.pairByContent, s.skipSimilar, s.yandexOriginals, s.ncOriginals)
                if (lastComposition != null && composition != lastComposition) clearQueue()
                lastComposition = composition

                // Сменили порог коротких роликов — пересчитать допуск.
                if (lastMinVideo != null && s.minVideoSeconds != lastMinVideo) {
                    tryOrNull { filter.apply(s) }
                    clearQueue()
                }
                lastMinVideo = s.minVideoSeconds

                // Музыка следует за настройками. start сам решает, нужно ли
                // что-то менять: тот же источник — продолжает играть, другой —
                // перезапускается. Раньше музыка стартовала из start() показа
                // до того, как настройки успевали прочитаться с диска, видела
                // «выключено» — и больше не запускалась.
                applyMusic(s)

                // Источник подключили или отключили — пересчитать допуск,
                // чтобы его снимки сразу вошли в показ или вышли из него.
                val sources = listOf(s.yandexToken, s.smbHost, s.smbShare, s.ncConfigured().toString())
                if (lastSources != null && sources != lastSources) {
                    tryOrNull { filter.apply(s) }
                    clearQueue()
                }
                lastSources = sources

                // Сменили режим (фото ↔ картины) или набор музеев — пересчитать
                // допуск и сбросить очередь, чтобы следующий же кадр был из
                // нового режима. Музеи, которых ещё нет в индексе, подтянуть.
                val art = s.showMode to s.enabledMuseums()
                val favoritesChanged = s.showMode == "favorites" && s.favorites != previous.favorites
                if (lastArt != null && (art != lastArt || favoritesChanged)) {
                    selectionRevision++
                    changingSelection = true
                    clearQueue()
                    history.clear()
                    historyPos = -1
                    _state.value = _state.value.copy(current = null, menu = null, message = null,
                        inHistory = false, paused = false, zoom = 1f)
                    try {
                        filter.apply(s)
                    } finally {
                        changingSelection = false
                        lastAdvanceAt = 0L
                    }
                    if (s.showMode == "art") ensureMuseumsIndexed(s)
                    if (s.showMode == "video") ensureVideosIndexed()
                } else if (lastArt == null && s.showMode == "art") {
                    ensureMuseumsIndexed(s)
                }
                lastArt = art
            }
        }
        viewModelScope.launch {
            dao.observeCount().collect { count ->
                _state.value = _state.value.copy(totalPhotos = count)
            }
        }
    }

    /**
     * Единое решение, играть ли музыку и как громко. Зовётся при смене
     * настроек, запуске, возврате в приложение и раз в минуту из цикла
     * показа — ради ночного режима.
     */
    private fun SlideshowSettings.nightNow() = sleepingAt()

    private fun applyMusic(s: SlideshowSettings = _state.value.settings) {
        val allowed = settingsReady.isCompleted &&
            showRunning && !s.nightNow() &&
            s.showMode != "video" &&
            (!inScreensaver || s.musicInScreensaver)
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val volume = s.musicVolumeAt(hour)
        if (!allowed || volume == 0) music.stop()
        else music.start(s.copy(musicVolume = volume))
    }

    /** Когда запустили показ — чтобы измерять время до первого кадра. */
    private var startedAt = 0L

    /** Показ запущен и не остановлен. Отдельно от [loop]: тот присваивается уже после старта корутины. */
    private var showRunning = false

    /**
     * Запуск показа. [screensaver] — показ внутри экранной заставки: музыка
     * там играет, только если это включено отдельной настройкой. Кадры
     * начинают собираться, когда настройки прочитаны с диска.
     */
    /*
     * Цикл показа просыпается не реже раза в секунду и сверяется с
     * [lastAdvanceAt]: так пропуск кадра кнопкой начинает отсчёт заново,
     * а смена интервала в настройках действует сразу, а не со следующего
     * кадра.
     */
    fun start(screensaver: Boolean = false) {
        inScreensaver = screensaver
        showRunning = true
        if (_state.value.current == null) startedAt = System.currentTimeMillis()
        if (loop?.isActive == true) { applyMusic(); return }
        loop = viewModelScope.launch {
            settingsReady.await()
            val asleep = _state.value.settings.nightNow()
            _state.value = _state.value.copy(running = true, sleeping = asleep,
                menu = if (asleep) null else _state.value.menu)
            if (!asleep) startWeather()
            applyMusic()
            // Вернулись в приложение — кадр на экране досматривается, а не
            // сменяется в ту же секунду.
            if (!asleep && _state.value.current == null) advance() else lastAdvanceAt = System.currentTimeMillis()
            var musicCheckedAt = System.currentTimeMillis()
            while (true) {
                // Ночной режим музыки: раз в минуту сверить громкость с часами.
                if (System.currentTimeMillis() - musicCheckedAt > 60_000 && !_state.value.sleeping) {
                    musicCheckedAt = System.currentTimeMillis()
                    applyMusic()
                }
                val s = _state.value
                // 1.3: расписание экрана — ночью не листаем и ничего не качаем (кадры не берутся из очереди,
                // значит она и не пополняется); утром — сразу новый кадр
                val sleepNow = s.settings.sleepingAt()
                if (sleepNow != s.sleeping) {
                    _state.value = _state.value.copy(sleeping = sleepNow, menu = null)
                    if (sleepNow) {
                        fillJob?.cancel()
                        warmJob?.cancel()
                        weatherJob?.cancel()
                        music.stop()
                    } else {
                        startWeather()
                        if (s.settings.showMode == "art") ensureMuseumsIndexed(s.settings)
                        applyMusic()
                        advance()
                        continue
                    }
                }
                if (sleepNow) {
                    lastAdvanceAt = System.currentTimeMillis()
                    delay(15_000)
                    continue
                }
                if (s.paused || s.inHistory || s.zoomed || s.menu != null) {
                    // Стоим: снимок, к которому вернулись или который поставили
                    // на паузу, не должен уехать сразу после возобновления.
                    lastAdvanceAt = System.currentTimeMillis()
                    delay(500)
                    continue
                }
                // Ролик идёт до конца — его сменит [onVideoEnded], не таймер.
                if (s.current?.photo?.isVideo == true) {
                    lastAdvanceAt = System.currentTimeMillis()
                    delay(500)
                    continue
                }
                // Пока кадра на экране нет, пробуем чаще: ждать полный
                // интервал перед пустым экраном незачем.
                val interval = if (s.current == null) EMPTY_RETRY_MS
                else s.settings.intervalSeconds * 1000L
                val due = lastAdvanceAt + interval
                val wait = due - System.currentTimeMillis()
                if (wait > 0) {
                    delay(wait.coerceAtMost(1000))
                    continue
                }
                // Сторож: если кадр висит втрое дольше интервала, значит
                // предыдущая смена где-то застряла. Пишем в лог и меняем
                // кадр принудительно — рамка на стене не должна замирать
                // из-за одной неудачной подготовки.
                val stuckFor = System.currentTimeMillis() - lastAdvanceAt
                if (stuckFor > s.settings.intervalSeconds * 3000L) {
                    Log.w(TAG, "Кадр висит ${stuckFor / 1000} с — принудительная смена")
                }
                advance()
            }
        }
    }

    fun stop() {
        showRunning = false
        _state.value = _state.value.copy(running = false)
        weatherJob?.cancel()
        warmJob?.cancel()
        loop?.cancel()
        loop = null
        fillJob?.cancel()
        music.stop()
    }

    /**
     * Приложение ушло с экрана — «Домой» или поверх включилась заставка.
     * Показ останавливается целиком, а не только музыка: прежде он шёл в
     * фоне и качал снимки, а под заставкой работали два показа сразу,
     * каждый со своей очередью, и вытесняли из общего кэша файлы друг
     * друга — к утру оба показывали «не удалось загрузить».
     */
    fun suspendShow() = stop()

    private val _musicFolders = MutableStateFlow<List<String>>(emptyList())
    val musicFolders: StateFlow<List<String>> = _musicFolders.asStateFlow()

    fun loadMusicFolders() {
        viewModelScope.launch { _musicFolders.value = tryOrNull { music.deviceFolders() }.orEmpty() }
    }

    /**
     * Плеер узнал длительность ролика. Запоминаем; если ролик короче
     * порога, а заранее этого узнать не удалось, — сразу дальше.
     */
    fun onVideoDuration(photoId: Long, ms: Long) {
        viewModelScope.launch {
            if (ms <= 0) return@launch
            dao.setDuration(photoId, ms)
            val min = _state.value.settings.minVideoSeconds * 1000L
            if (ms < min) {
                dao.setEnabledByIds(listOf(photoId), false)
                dropFromQueue(photoId)
                Log.i(TAG, "Видео: короткий ролик ${ms / 1000.0} с — пропущен")
                if (_state.value.current?.photo?.id == photoId) advance()
            }
        }
    }

    /** Ролик доиграл — следующий кадр, если показ не на паузе. */
    fun onVideoEnded(photoId: Long) {
        viewModelScope.launch {
            val s = _state.value
            if (s.current?.photo?.id != photoId || s.paused) return@launch
            if (s.inHistory) _state.value = s.copy(inHistory = false)
            advance()
        }
    }

    /**
     * Ролик не открылся или оборвался — дальше, не застревая на нём. Если
     * формат не поддерживается, ролик скрывается: иначе он выпадал бы снова
     * и снова. Скрытый виден в настройках, его можно вернуть.
     */
    fun onVideoError(photoId: Long, unsupported: Boolean = false) {
        viewModelScope.launch {
            if (unsupported) {
                dao.setHidden(photoId, true)
                dropFromQueue(photoId)
                _state.value = _state.value.copy(message = "Ролик в неподдерживаемом формате пропущен и скрыт")
                clearMessageLater()
            }
            if (_state.value.current?.photo?.id != photoId) return@launch
            delay(1_500)
            if (_state.value.current?.photo?.id == photoId) advance()
        }
    }

    /** После выдачи разрешения на аудио — собрать список заново. */
    fun restartMusic() {
        music.stop()
        applyMusic()
    }

    override fun onCleared() {
        music.stop()
        super.onCleared()
    }

    /**
     * Центральная кнопка. В обычном режиме — пауза. Если листали историю —
     * возврат к живому показу с того кадра, что на экране.
     */
    fun togglePause() {
        val s = _state.value
        if (s.inHistory) {
            historyPos = -1
            lastAdvanceAt = System.currentTimeMillis()
            _state.value = s.copy(inHistory = false, paused = false)
        } else {
            _state.value = s.copy(paused = !s.paused)
        }
    }

    // ---------- Увеличение с пульта ----------

    /** Следующая ступень масштаба. На последней ступени ничего не меняет. */
    fun zoomIn() {
        val s = _state.value
        if (s.current == null || s.current.photo.isVideo) return
        val next = ZOOM_STEPS.firstOrNull { it > s.zoom + 0.01f } ?: return
        _state.value = s.copy(zoom = next)
    }

    /** Ступень назад; с первой ступени — возврат к обычному показу. */
    fun zoomOut() {
        val s = _state.value
        val prev = ZOOM_STEPS.lastOrNull { it < s.zoom - 0.01f } ?: return
        if (prev <= 1f) resetZoom() else _state.value = s.copy(zoom = prev)
    }

    /**
     * Сдвиг увеличенного кадра. Шаг — четверть максимального хода, так что
     * от края до края восемь нажатий. За пределы кадра не выходит.
     */
    fun pan(dx: Float, dy: Float) {
        val s = _state.value
        if (!s.zoomed) return
        _state.value = s.copy(
            panX = (s.panX + dx).coerceIn(-1f, 1f),
            panY = (s.panY + dy).coerceIn(-1f, 1f)
        )
    }

    /** Обычный масштаб. Отсчёт интервала начинается заново. */
    fun resetZoom() {
        val s = _state.value
        if (!s.zoomed) return
        lastAdvanceAt = System.currentTimeMillis()
        _state.value = s.copy(zoom = 1f, panX = 0f, panY = 0f)
    }

    // ---------- Меню действий и скрытие ----------

    /** Долгое нажатие OK: меню над текущим кадром. */
    fun openMenu() {
        val s = _state.value
        if (s.menu != null || s.sleeping) return
        // 1.6: показывать нечего (хранилище недоступно, папка пуста) — меню всё равно открывается,
        // с одним пунктом «Настройки»: иначе на планшете без пульта в них было не попасть.
        val slide = s.current ?: run {
            _state.value = s.copy(menu = ActionMenu(listOf(MenuItem("Настройки", openSettings = true), MenuItem("Отмена")), selected = 0))
            return
        }

        val second = slide.second
        val hide = if (second != null) {
            listOf(
                MenuItem("Скрыть левый снимок", photoId = slide.photo.id),
                MenuItem("Скрыть правый снимок", photoId = second.id),
                MenuItem("Скрыть оба снимка", photoId = slide.photo.id, alsoPhotoId = second.id)
            )
        } else {
            listOf(MenuItem("Скрыть этот снимок", photoId = slide.photo.id))
        }
        val remove = if (second != null) {
            listOf(
                MenuItem("Удалить левый с хранилища", deleteId = slide.photo.id),
                MenuItem("Удалить правый с хранилища", deleteId = second.id)
            )
        } else {
            listOf(MenuItem("Удалить с хранилища", deleteId = slide.photo.id))
        }
        // Поворот — для первого снимка кадра; у пары второй поворачивается
        // из того же меню отдельными пунктами.
        // Ролик не поворачивается — только снимки.
        val rotate = if (slide.photo.isVideo) emptyList<MenuItem>() else listOf(
            MenuItem("Повернуть по часовой", rotateId = slide.photo.id, rotateBy = 90),
            MenuItem("Повернуть против часовой", rotateId = slide.photo.id, rotateBy = -90)
        ) + if (second != null) {
            listOf(MenuItem("Повернуть правый по часовой", rotateId = second.id, rotateBy = 90))
        } else {
            emptyList()
        }
        val favorites = slide.photos.mapIndexedNotNull { index, photo ->
            if (photo.isVideo || photo.sourceId in com.fotoframe.source.MUSEUM_SOURCES) return@mapIndexedNotNull null
            val side = if (second == null) "" else if (index == 0) " · слева" else " · справа"
            val action = if (photo.id in s.settings.favorites) "Убрать из избранного" else "В избранное"
            MenuItem(action + side, favoriteId = photo.id)
        }
        // 2.2: фото своей стены — фоном за рамой. У пары не предлагаем: вертикальный снимок на стену экрана не годится.
        val wall = if (second != null || slide.photo.isVideo || slide.photo.sourceId in com.fotoframe.source.MUSEUM_SOURCES)
            emptyList() else listOf(MenuItem("Сделать стеной за рамой", wallId = slide.photo.id))
        val items = favorites + MenuItem("Сведения о кадре", details = true) +
            MenuItem("Настройки", openSettings = true) + rotate + wall + hide + remove + MenuItem("Отмена")
        _state.value = s.copy(menu = ActionMenu(items, selected = 0))
    }

    /** Второй шаг: подтверждение удаления конкретного файла. */
    private fun askConfirm(photo: Photo) {
        val where = when (photo.sourceId) {
            "smb" -> "Файл переедет в папку «${SmbSource.TRASH_DIR}» на сетевом хранилище"
            "yandex" -> "Файл переедет в Корзину Яндекс.Диска"
            "nc" -> "Файл переедет в Корзину Диска"
            else -> "Файл будет удалён с устройства"
        }
        _state.value = _state.value.copy(
            menu = ActionMenu(
                items = listOf(
                    MenuItem("Нет, оставить"),
                    MenuItem("Да, удалить", deleteId = photo.id)
                ),
                selected = 0,
                confirm = true,
                subtitle = "${photo.displayName}\n$where"
            )
        )
    }

    fun closeMenu() {
        val s = _state.value
        if (s.menu == null) return
        lastAdvanceAt = System.currentTimeMillis()
        _state.value = s.copy(menu = null)
    }

    /**
     * Выбор пункта пальцем: подсветить и сразу выполнить. На пульте те же
     * два шага разнесены на стрелки и OK.
     */
    fun menuPick(index: Int): MenuItem? {
        val s = _state.value
        val m = s.menu ?: return null
        if (index !in m.items.indices) return null
        _state.value = s.copy(menu = m.copy(selected = index))
        return menuSelect()
    }

    fun menuMove(delta: Int) {
        val s = _state.value
        val m = s.menu ?: return
        val next = (m.selected + delta).mod(m.items.size)
        _state.value = s.copy(menu = m.copy(selected = next))
    }

    /**
     * Выполнить выбранный пункт. Возвращает его — Activity решает, что
     * делать с настройками и с системным диалогом удаления.
     */
    fun menuSelect(): MenuItem? {
        val m = _state.value.menu ?: return null
        val item = m.items.getOrNull(m.selected) ?: return null

        when {
            item.details -> {
                val state = _state.value
                val info = state.current?.photos?.joinToString("\n\n") { photoDetails(it) }
                _state.value = state.copy(menu = ActionMenu(listOf(MenuItem("Закрыть")), subtitle = info))
            }
            item.favoriteId != null -> {
                closeMenu()
                viewModelScope.launch { application.settingsStore.toggleFavorite(item.favoriteId) }
            }
            item.rotateId != null -> rotate(item.rotateId, item.rotateBy)
            item.wallId != null -> makeWall(item.wallId)
            item.photoId != null -> hide(listOfNotNull(item.photoId, item.alsoPhotoId))
            item.deleteId != null && !m.confirm -> {
                // Первый выбор — только спросить.
                val slide = _state.value.current
                val photo = when (item.deleteId) {
                    slide?.photo?.id -> slide.photo
                    slide?.second?.id -> slide.second
                    else -> null
                }
                if (photo != null) askConfirm(photo) else closeMenu()
            }
            item.deleteId != null -> deleteFile(item.deleteId)
            else -> closeMenu()
        }
        return item
    }

    /**
     * Убрать файл из хранилища. Локальные снимки на Android 11+ требуют
     * системного диалога — тогда состояние получает [SlideshowState.pendingDelete],
     * и его показывает Activity.
     */
    fun deleteFile(photoId: Long) {
        viewModelScope.launch {
            val slide = _state.value.current
            val photo = when (photoId) {
                slide?.photo?.id -> slide.photo
                slide?.second?.id -> slide.second
                else -> null
            } ?: dao.photoById(photoId)

            if (photo == null) {
                _state.value = _state.value.copy(menu = null)
                return@launch
            }

            val source = application.sources.byId(photo.sourceId)
            val result = if (source == null) {
                DeleteResult.Failed("Источник ${photo.sourceId} не найден")
            } else {
                try {
                    source.delete(photo)
                } catch (e: Throwable) {
                    e.rethrowIfCancelled()
                    DeleteResult.Failed(e.message ?: "Не удалось удалить")
                }
            }

            when (result) {
                is DeleteResult.Done -> {
                    forget(photo.id)
                    _state.value = _state.value.copy(
                        menu = null,
                        message = "${photo.displayName}: ${result.note}"
                    )
                    clearMessageLater()
                }
                is DeleteResult.NeedsConfirmation -> {
                    _state.value = _state.value.copy(
                        menu = null,
                        pendingDelete = PendingDelete(photo.id, result.request)
                    )
                }
                is DeleteResult.Failed -> {
                    _state.value = _state.value.copy(menu = null, message = result.reason)
                    clearMessageLater()
                }
                is DeleteResult.Unsupported -> {
                    _state.value = _state.value.copy(menu = null, message = result.reason)
                    clearMessageLater()
                }
            }
        }
    }

    /** Системный диалог показан и получен ответ. */
    fun onDeleteConfirmed(photoId: Long, granted: Boolean) {
        viewModelScope.launch {
            _state.value = _state.value.copy(pendingDelete = null)
            if (!granted) return@launch
            forget(photoId)
            _state.value = _state.value.copy(message = "Снимок удалён с устройства")
            clearMessageLater()
        }
    }

    /** Файла больше нет: убрать из индекса, из истории и с экрана. */
    private suspend fun forget(photoId: Long) {
        dao.deleteById(photoId)

        val kept = history.filterNot { it.contains(photoId) }
        history.clear()
        history.addAll(kept)
        historyPos = -1
        dropFromQueue(photoId)

        if (_state.value.current?.contains(photoId) == true) {
            _state.value = _state.value.copy(current = null, menu = null, inHistory = false, zoom = 1f)
            advance()
        }
    }

    private fun clearMessageLater() {
        viewModelScope.launch {
            delay(MESSAGE_MS)
            val s = _state.value
            if (s.current != null) _state.value = s.copy(message = null)
        }
    }

    /**
     * Повернуть снимок на [delta] градусов, навсегда. Обновляется и запись,
     * и то, что на экране: кадр перерисовывается сразу, меню остаётся
     * открытым — часто нужно два нажатия подряд.
     */
    fun rotate(photoId: Long, delta: Int) {
        viewModelScope.launch {
            val cur = _state.value.current ?: return@launch
            val target = cur.photos.firstOrNull { it.id == photoId } ?: return@launch
            val degrees = ((target.rotation + delta) % 360 + 360) % 360
            dao.setRotation(photoId, degrees)

            fun Slide.withRotation(): Slide = when (photoId) {
                photo.id -> copy(photo = photo.copy(rotation = degrees))
                second?.id -> copy(second = second?.copy(rotation = degrees))
                else -> this
            }
            _state.value = _state.value.copy(current = cur.withRotation())
            for (i in history.indices) history[i] = history[i].withRotation()
        }
    }

    /**
     * 2.2: снимок с экрана становится стеной за рамой. Копия размером с экран лежит в папке приложения, поэтому
     * стена не зависит от хранилища. Сам снимок уходит из показа: вернуть его можно там же, где остальные скрытые.
     */
    private fun makeWall(photoId: Long) {
        val slide = _state.value.current?.takeIf { it.photo.id == photoId } ?: return closeMenu()
        closeMenu()
        viewModelScope.launch {
            val file = tryOrNull { saveWall(slide.photo, slide.displayUrl) }
            if (file == null) {
                _state.value = _state.value.copy(message = "Не удалось сохранить фото стены")
            } else {
                application.settingsStore.setWallPhoto(file.name)
                withContext(Dispatchers.IO) {
                    file.parentFile?.listFiles { f -> f.name.startsWith(WALL_PREFIX) && f.name != file.name }?.forEach { it.delete() }
                }
                val s = _state.value.settings
                val framed = s.matPhotos || s.matArt || s.framePhotos != com.fotoframe.data.prefs.FrameStyle.NONE ||
                    s.frameArt != com.fotoframe.data.prefs.FrameStyle.NONE
                hide(listOf(photoId)).join()
                _state.value = _state.value.copy(
                    message = if (framed) "Стена готова. Вернуть цвет можно в разделе «Оформление»"
                    else "Стена сохранена. Чтобы её увидеть, включите раму в разделе «Оформление»"
                )
            }
            clearMessageLater()
        }
    }

    private suspend fun saveWall(photo: Photo, url: String): java.io.File? {
        val screen = application.resources.displayMetrics
        val long = maxOf(screen.widthPixels, screen.heightPixels).coerceAtMost(WALL_MAX_PX)
        val short = minOf(screen.widthPixels, screen.heightPixels).coerceAtMost(WALL_MAX_PX)
        // Больше экрана не нужно. Узкую панораму вписываем: заполнив экран по высоте, она заняла бы всю память.
        val panorama = photo.width > 0 && photo.height > 0 &&
            maxOf(photo.width, photo.height) > 2.5f * minOf(photo.width, photo.height)
        val portrait = (screen.heightPixels > screen.widthPixels) != (photo.rotation % 180 != 0)
        val req = ImageRequest.Builder(application).data(url)
            .size(if (portrait) short else long, if (portrait) long else short)
            .scale(if (panorama) coil.size.Scale.FIT else coil.size.Scale.FILL)
            .allowHardware(false).build()
        val r = application.imageLoader.execute(req) as? coil.request.SuccessResult ?: return null
        val loaded = (r.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return null
        return withContext(Dispatchers.IO) {
            val turned = if (photo.rotation == 0) loaded else android.graphics.Bitmap.createBitmap(
                loaded, 0, 0, loaded.width, loaded.height,
                android.graphics.Matrix().apply { postRotate(photo.rotation.toFloat()) }, true)
            val file = java.io.File(application.filesDir, "$WALL_PREFIX${System.currentTimeMillis()}.jpg")
            val saved = tryOrNull {
                file.outputStream().use { turned.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
            } == true
            if (saved) file else { file.delete(); null }
        }
    }

    /**
     * Скрыть снимки из показа: один или оба у пары. Файлы не трогаются. Кадры, в которых
     * они были, уходят из истории, а если такой на экране — сразу следующий.
     */
    fun hide(photoIds: List<Long>): Job =
        viewModelScope.launch {
            photoIds.forEach { dao.setHidden(it, true) }

            val kept = history.filterNot { slide -> photoIds.any { slide.contains(it) } }
            history.clear()
            history.addAll(kept)
            historyPos = -1

            photoIds.forEach { dropFromQueue(it) }

            val s = _state.value
            if (s.current?.let { slide -> photoIds.any { slide.contains(it) } } == true) {
                _state.value = s.copy(current = null, menu = null, inHistory = false, zoom = 1f)
                advance()
            } else {
                _state.value = s.copy(menu = null)
            }
        }

    /**
     * Серия почти одинаковых кадров: та же папка, полторы минуты по времени
     * съёмки, хэш ближе порога. Показан один — остальные в этом цикле
     * пропускаются (без счётчика показов, чтобы не искажать статистику).
     * Снимки без хэша не трогаются: он считается по мере дообработки.
     */
    private suspend fun skipSeriesOf(photo: Photo) {
        val hash = photo.phash ?: return
        val album = photo.albumName ?: return
        val near = dao.neighboursInTime(
            photo.id, album,
            photo.takenAt - SERIES_WINDOW_MS,
            photo.takenAt + SERIES_WINDOW_MS
        )
        val similar = near.filter { other ->
            val h = other.phash
            h != null && ImageSignals.hamming(hash, h) <= SERIES_MAX_DISTANCE
        }
        if (similar.isNotEmpty()) {
            dao.skipInCycle(similar.map { it.id })
            Log.i(TAG, "Серия: ${photo.displayName} + ещё ${similar.size} похожих, пропущены в этом цикле")
        }
    }

    private fun Slide.contains(photoId: Long): Boolean =
        photo.id == photoId || second?.id == photoId

    // ---------- Погода ----------

    /**
     * Обновление погоды идёт своим циклом, не привязанным к смене кадров:
     * сама служба отдаёт кэш и ходит в сеть не чаще раза в полчаса, а
     * здесь достаточно регулярно её спрашивать.
     */
    private fun startWeather() {
        weatherJob?.cancel()
        if (!showRunning || _state.value.settings.nightNow()) return
        weatherJob = viewModelScope.launch {
            while (true) {
                val s = application.settingsStore.settings.first()
                if (s.showWeather && (s.weatherLat != 0f || s.weatherLon != 0f)) {
                    val w = tryOrNull {
                        weatherService.current(
                            s.weatherLat.toDouble(), s.weatherLon.toDouble(),
                            s.yandexWeatherKey, s.yandexRefreshMinutes
                        )
                    }
                    _state.value = _state.value.copy(weather = w)
                } else if (_state.value.weather != null) {
                    _state.value = _state.value.copy(weather = null)
                }
                delay(WEATHER_POLL_MS)
            }
        }
    }

    /** Погоду просят обновить сразу — например, после выбора города. */
    fun refreshWeather() {
        weatherService.invalidate()
        startWeather()
    }

    /**
     * Поиск города для погоды. Тот же Open-Meteo, отдельная служба
     * геокодирования: без ключа и с русскими названиями.
     */
    fun searchCity(query: String) {
        if (query.isBlank()) {
            _cities.value = emptyList()
            return
        }
        viewModelScope.launch {
            _cities.value = tryOrNull { findCities(query) }.orEmpty()
        }
    }

    /**
     * Город по внешнему IP-адресу подключения. На приставке нет GPS, а
     * определение по Wi-Fi идёт через сервисы Google, которых на многих
     * приставках нет. IP есть всегда, и для домашнего интернета город
     * провайдера почти всегда совпадает с городом пользователя. Ошибается
     * при VPN и у части мобильных операторов — поэтому город не
     * сохраняется сам, а появляется в списке, и человек его подтверждает.
     */
    fun detectCity(onDone: (String) -> Unit) {
        viewModelScope.launch {
            val c = tryOrNull { cityByIp() }
            if (c != null) {
                _cities.value = listOf(c)
                onDone("По сети определён город: ${c.name}. Проверьте регион и выберите его в списке")
            } else {
                onDone("Не удалось определить город по сети — найдите его поиском")
            }
        }
    }

    private suspend fun cityByIp(): City? = withContext(Dispatchers.IO) {
        fun get(url: String): kotlinx.serialization.json.JsonObject? = try {
            application.sources.httpClient()
                .newCall(
                    okhttp3.Request.Builder().url(url)
                        .header("User-Agent", "FotoFrame/0.8 (Android TV photo frame)")
                        .build()
                )
                .execute()
                .use { r ->
                    if (!r.isSuccessful) null
                    else r.body?.string()?.let {
                        kotlinx.serialization.json.Json.parseToJsonElement(it) as? kotlinx.serialization.json.JsonObject
                    }
                }
        } catch (e: Exception) {
            Log.w(TAG, "Город по сети: ${url.substringAfter("//").substringBefore('/')} — ${e.message}")
            null
        }

        fun kotlinx.serialization.json.JsonObject.str(k: String) =
            (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it.isNotBlank() }

        // ipwho.is — отвечает по-русски.
        get("https://ipwho.is/?lang=ru")?.let { o ->
            if (o.str("success") == "true") {
                val lat = o.str("latitude")?.toFloatOrNull()
                val lon = o.str("longitude")?.toFloatOrNull()
                val name = o.str("city")
                if (lat != null && lon != null && name != null) {
                    return@withContext City(
                        name = name,
                        region = listOfNotNull(o.str("region"), o.str("country")).joinToString(", "),
                        lat = lat,
                        lon = lon
                    )
                }
            }
        }

        // ipapi.co — запасной, названия по-английски.
        get("https://ipapi.co/json/")?.let { o ->
            if (o.str("error") != "true") {
                val lat = o.str("latitude")?.toFloatOrNull()
                val lon = o.str("longitude")?.toFloatOrNull()
                val name = o.str("city")
                if (lat != null && lon != null && name != null) {
                    return@withContext City(
                        name = name,
                        region = listOfNotNull(o.str("region"), o.str("country_name")).joinToString(", "),
                        lat = lat,
                        lon = lon
                    )
                }
            }
        }
        null
    }

    /**
     * Поиск города: сперва Open-Meteo, при его недоступности —
     * OpenStreetMap (Nominatim), который приложение и так использует для
     * подписей мест. Open-Meteo бывает недоступен из сети целиком.
     */
    private suspend fun findCities(query: String): List<City> =
        findCitiesOpenMeteo(query).ifEmpty { findCitiesNominatim(query) }

    private suspend fun findCitiesNominatim(query: String): List<City> = withContext(Dispatchers.IO) {
        val url = "https://nominatim.openstreetmap.org/search" +
            "?q=" + java.net.URLEncoder.encode(query.trim(), "UTF-8") +
            "&format=jsonv2&limit=8&accept-language=ru&addressdetails=1"
        val body = try {
            application.sources.httpClient()
                .newCall(
                    okhttp3.Request.Builder().url(url)
                        .header("User-Agent", "FotoFrame/0.8 (Android TV photo frame)")
                        .build()
                )
                .execute()
                .use { if (it.isSuccessful) it.body?.string() else null }
        } catch (e: Exception) {
            e.rethrowIfCancelled()
            null
        } ?: return@withContext emptyList()

        val arr = runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(body) as? kotlinx.serialization.json.JsonArray
        }.getOrNull() ?: return@withContext emptyList()

        arr.mapNotNull { item ->
            val o = item as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            fun str(obj: kotlinx.serialization.json.JsonObject?, key: String) =
                (obj?.get(key) as? kotlinx.serialization.json.JsonPrimitive)?.content
            val lat = str(o, "lat")?.toFloatOrNull() ?: return@mapNotNull null
            val lon = str(o, "lon")?.toFloatOrNull() ?: return@mapNotNull null
            val addr = o["address"] as? kotlinx.serialization.json.JsonObject
            val name = str(addr, "city") ?: str(addr, "town") ?: str(addr, "village")
                ?: str(o, "name") ?: return@mapNotNull null
            val region = listOfNotNull(str(addr, "state"), str(addr, "country")).joinToString(", ")
            City(name = name, region = region, lat = lat, lon = lon)
        }.distinctBy { it.name + it.region }
    }

    private suspend fun findCitiesOpenMeteo(query: String): List<City> = withContext(Dispatchers.IO) {
        val url = "https://geocoding-api.open-meteo.com/v1/search" +
            "?name=" + java.net.URLEncoder.encode(query.trim(), "UTF-8") +
            "&count=8&language=ru&format=json"

        val body = try {
            application.sources.httpClient()
                .newCall(okhttp3.Request.Builder().url(url).build())
                .execute()
                .use { if (it.isSuccessful) it.body?.string() else null }
        } catch (e: Exception) {
            e.rethrowIfCancelled()
            null
        } ?: return@withContext emptyList()

        val results = runCatching {
            (kotlinx.serialization.json.Json.parseToJsonElement(body)
                as? kotlinx.serialization.json.JsonObject)
                ?.get("results") as? kotlinx.serialization.json.JsonArray
        }.getOrNull() ?: return@withContext emptyList()

        results.mapNotNull { item ->
            val o = item as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            fun str(key: String) =
                (o[key] as? kotlinx.serialization.json.JsonPrimitive)?.content
            val name = str("name") ?: return@mapNotNull null
            val lat = str("latitude")?.toFloatOrNull() ?: return@mapNotNull null
            val lon = str("longitude")?.toFloatOrNull() ?: return@mapNotNull null
            // Область и страна в подписи: «Пушкин» есть и под Петербургом,
            // и в других местах.
            val where = listOfNotNull(str("admin1"), str("country")).joinToString(", ")
            City(name = name, region = where, lat = lat, lon = lon)
        }
    }

    fun loadHidden() {
        viewModelScope.launch { _hidden.value = dao.hiddenPhotos(HIDDEN_LIST_LIMIT) }
    }

    fun unhide(photoId: Long) {
        viewModelScope.launch {
            dao.setHidden(photoId, false)
            _hidden.value = dao.hiddenPhotos(HIDDEN_LIST_LIMIT)
        }
    }

    /**
     * Убрать из хранилища все скрытые снимки разом. Локальные файлы
     * пропускаются: каждый потребовал бы отдельного системного диалога,
     * а это десятки нажатий подряд. Их удаляют по одному с кадра.
     */
    fun deleteHidden(onDone: (String) -> Unit) {
        viewModelScope.launch {
            var done = 0
            var skipped = 0
            val problems = LinkedHashSet<String>()

            for (photo in dao.hiddenPhotos(HIDDEN_LIST_LIMIT)) {
                val source = application.sources.byId(photo.sourceId)
                if (source == null || photo.sourceId == "local") {
                    skipped++
                    continue
                }
                val result = try {
                    source.delete(photo)
                } catch (e: Throwable) {
                    e.rethrowIfCancelled()
                    DeleteResult.Failed(e.message ?: "ошибка")
                }
                when (result) {
                    is DeleteResult.Done -> { dao.deleteById(photo.id); done++ }
                    is DeleteResult.Failed -> problems += result.reason
                    is DeleteResult.Unsupported -> problems += result.reason
                    is DeleteResult.NeedsConfirmation -> skipped++
                }
            }

            _hidden.value = dao.hiddenPhotos(HIDDEN_LIST_LIMIT)

            val report = buildString {
                append("Убрано файлов: $done")
                if (skipped > 0) append("\nПропущено (снимки с устройства удаляются по одному): $skipped")
                problems.take(3).forEach { append("\n").append(it) }
            }
            onDone(report)
        }
    }

    fun unhideAll() {
        viewModelScope.launch {
            dao.unhideAll()
            _hidden.value = emptyList()
        }
    }

    /**
     * Картинка не загрузилась (битый файл, ссылка истекла, кэш вытеснен).
     * Не ждём интервал с чёрным экраном — сразу следующий кадр. Если так
     * несколько раз подряд, показываем сообщение и ждём как обычно: иначе
     * при лежащем хранилище перебор шёл бы без пауз.
     */
    fun reportLoadFailure(photoId: Long) {
        val s = _state.value
        if (s.current?.photo?.id != photoId || s.inHistory) return

        loadFailures++
        if (loadFailures > MAX_LOAD_FAILURES) {
            _state.value = s.copy(message = lowSpaceMessage() ?: "Снимки не загружаются. Проверьте сеть и хранилище.")
            return
        }
        viewModelScope.launch { advance() }
    }

    /**
     * Самая частая причина «ничего не грузится» после суток работы — место
     * на устройстве кончилось из-за других приложений. Тогда говорим это
     * прямо, с цифрой.
     */
    private fun lowSpaceMessage(): String? {
        val mb = StorageGuard.lowSpaceMb
        if (mb < 0) return null
        return "На устройстве почти не осталось места: свободно $mb МБ. Рамке негде хранить " +
            "снимки перед показом. Освободите место — удалите ненужные приложения или " +
            "очистите их кэш в настройках Android."
    }

    /** Картинка на экране — цепочка неудач прервана. */
    fun reportLoadSuccess(photoId: Long) {
        if (_state.value.current?.photo?.id == photoId) loadFailures = 0
    }

    /** Кнопка «вправо»: вперёд по истории, а с её края — к новому кадру. */
    fun skip() {
        viewModelScope.launch {
            if (historyPos in 0 until history.size - 1) {
                historyPos++
                showFromHistory()
            } else {
                historyPos = -1
                _state.value = _state.value.copy(inHistory = false)
                advance()
            }
        }
    }

    /**
     * Кнопка «влево»: назад по показанным кадрам.
     *
     * Пока листаем историю, автосмена стоит — иначе снимок, к которому
     * вернулись, тут же уехал бы по таймеру. Показ возобновляется, когда
     * дошли обратно до края или нажали центральную кнопку.
     */
    fun back() {
        viewModelScope.launch {
            if (history.isEmpty()) return@launch

            val pos = if (historyPos < 0) history.size - 1 else historyPos
            if (pos <= 0) return@launch

            historyPos = pos - 1
            showFromHistory()
        }
    }

    private fun showFromHistory() {
        val slide = history.getOrNull(historyPos) ?: return
        _state.value = _state.value.copy(
            current = slide,
            message = null,
            inHistory = true
        )
    }

    private suspend fun advance() = advanceLock.withLock {
        if (!showRunning || changingSelection || _state.value.settings.nightNow()) return@withLock
        val revision = selectionRevision
        if (_state.value.menu != null) return@withLock
        // Отсчёт с начала попытки: даже неудачная смена не должна
        // превращать цикл в плотный перебор.
        lastAdvanceAt = System.currentTimeMillis()

        val settings = _state.value.settings
        val currentId = _state.value.current?.photo?.id

        // Кадр, подготовленный заранее. Если из-за гонки быстрых нажатий
        // он совпал с текущим — готовим другой.
        // Кадр, который успел попасть в пару и уже показан, пропускаем:
        // партнёр в пару берётся из ещё не показанных, а очередь этого
        // не знает.
        val recent = history.takeLast(6).flatMap { it.photos.map { p -> p.id } }.toSet()
        var slide: Slide? = null
        while (queue.isNotEmpty()) {
            val head = queue.removeFirst()
            val ids = head.photos.map { it.id }
            if (head.photo.id != currentId && ids.none { it in recent }) { slide = head; break }
        }

        if (slide == null) slide = buildSlideWithRetry(settings)

        // Переход начинается только когда картинка уже в памяти: иначе
        // анимация уходила в тёмное, а новый кадр появлялся, когда его
        // успевали раскодировать. Для кадра из очереди это мгновенно —
        // он уже прогрет; для собранного на месте — ждём, но недолго.
        // Самый первый кадр не ждёт: перехода ещё нет, защищать нечего,
        // а человек смотрит на пустой экран.
        if (slide != null && currentId != null) warmToMemory(slide)

        if (revision != selectionRevision || !showRunning || _state.value.menu != null) return@withLock
        // Время до первого кадра — главная мера скорости для рамки.
        if (slide != null && currentId == null && startedAt > 0) {
            Log.i(TAG, "Первый кадр через ${System.currentTimeMillis() - startedAt} мс после запуска")
            startedAt = 0
        }

        if (slide == null) {
            // Причина — точная: «нет фотографий» пишется только когда их
            // действительно нет. Отсеянные фильтром и отключённые источники
            // — другая история, и человек должен понимать, куда смотреть.
            val total = dao.countAll()
            val enabled = dao.countEnabled()
            val mode = _state.value.settings.showMode
            if (revision != selectionRevision) return@withLock
            val msg = when {
                // Идёт обход — пустота временная, найденное появится само.
                indexing && enabled == 0 ->
                    if (mode == "video") "Собираю список роликов с хранилищ — при первом включении это несколько минут."
                    else "Обновляю список — кадры появятся, как только найдутся."
                mode == "favorites" && enabled == 0 ->
                    "Нет доступных избранных. Включите «Все фото» и в меню снимка нажмите «В избранное»."
                mode == "local" && enabled == 0 ->
                    "Выберите папку на устройстве или флешке в разделе «Источники»."
                total == 0 ->
                    "Нет проиндексированных фотографий. Откройте настройки и выберите источник."
                enabled == 0 ->
                    "В индексе $total снимков, но все отсеяны фильтром содержимого или " +
                        "относятся к отключённым источникам. Проверьте настройки."
                // Сетевая папка не отвечает — говорим об этом прямо. Самая
                // частая причина — компьютер с общей папкой уснул: в Windows
                // сон по умолчанию через полчаса, и рамка «ломалась» ровно
                // через 30–40 минут. Переподключение рамка пробует сама при
                // каждом кадре, так что проснулся компьютер — показ пошёл.
                application.sources.smb.isDown() ->
                    "Сетевая папка не отвечает (${application.sources.smb.lastError ?: "нет связи"}). " +
                        "Если папка на компьютере — он мог уйти в сон: разбудите его или отключите " +
                        "сон в настройках электропитания Windows. Рамка подключится сама, как только " +
                        "папка станет доступна."
                else -> lowSpaceMessage()
                    ?: "Не удалось получить снимок из источника. Проверьте сеть и хранилище."
            }
            _state.value = _state.value.copy(message = msg)
            return@withLock
        }

        // Пометка ставится в момент фактического показа, а не при подготовке:
        // иначе пропущенные кадры выпадали бы из круга, а пауза повторов
        // отсчитывалась бы не от того времени. У пары отмечаются оба снимка.
        val shownAt = System.currentTimeMillis()
        slide.photos.forEach { dao.markShown(it.id, shownAt) }
        if (_state.value.settings.skipSimilar) {
            slide.photos.forEach { skipSeriesOf(it) }
        }

        if (revision != selectionRevision || !showRunning || _state.value.menu != null) return@withLock
        history.addLast(slide)
        while (history.size > HISTORY_LIMIT) history.removeFirst()
        historyPos = -1

        _state.value = _state.value.copy(
            current = slide,
            message = null,
            inHistory = false,
            zoom = 1f,
            panX = 0f,
            panY = 0f,
            menu = null
        )
        lastAdvanceAt = System.currentTimeMillis()

        // Готовим следующий кадр заранее: к моменту смены и ссылка получена,
        // и сам файл уже лежит в кэше — сеть показ не задерживает.
        ensureQueue()

        // Очередь сдвинулась: ближайшие кадры раскодировать сейчас, пока
        // идёт показ, а не в момент смены. Уже готовые берутся из памяти
        // мгновенно.
        warmJob?.cancel()
        val upcoming = queue.take(memoryAhead)
        warmJob = viewModelScope.launch {
            for (next in upcoming) warmToMemory(next, WARM_BACKGROUND_MS)
        }
    }

    /**
     * Наполнение очереди в фоне, по одному кадру за раз. Второй запуск
     * при уже идущем — ничего не делает.
     */
    private fun ensureQueue() {
        if (changingSelection || !showRunning || _state.value.settings.nightNow() || fillJob?.isActive == true) return
        fillJob = viewModelScope.launch {
            settingsReady.await()
            while (queue.size < queueDepth) {
                // Наполнение постепенное. Первый запасной кадр нужен срочно —
                // он и есть следующий показ. Остальные могут подождать:
                // скачать и разобрать пять файлов подряд сразу после запуска
                // значит занять сеть и процессор ровно в те секунды, когда
                // идёт первый показ и первый наезд.
                if (queue.isNotEmpty()) {
                    delay(if (queue.size < memoryAhead) FILL_GAP_SOON_MS else FILL_GAP_LATER_MS)
                }

                val settings = _state.value.settings
                // (1.3: неудачный кадр отсеивается возвратом null — пробуем ещё пару раз, а не бросаем очередь)
                val reserved = reservedIds()
                if (reserved.size >= _state.value.totalPhotos) break
                val slide = buildSlide(settings, exclude = reserved)
                    ?: buildSlide(settings, exclude = reserved)
                    ?: buildSlide(settings, exclude = reserved) ?: break
                queue.addLast(slide)
                // Ближайшие — сразу в память, остальные лежат на диске.
                // В фоне ждать можно дольше: два исходника с Диска по 8 МБ
                // за пять секунд на медленной сети не успевали.
                if (queue.indexOf(slide) < memoryAhead) warmToMemory(slide, WARM_BACKGROUND_MS)
            }
        }
    }

    private fun clearQueue() {
        fillJob?.cancel()
        warmJob?.cancel()
        queue.clear()
        if (loop?.isActive == true) ensureQueue()
    }

    /**
     * Картина из музея узнаёт подпись при первом показе — при получении
     * ссылки. Перечитываем запись, чтобы кадр ушёл на экран уже с ней.
     */
    private suspend fun afterResolve(p: Photo): Photo =
        if (p.sourceId in com.fotoframe.source.MUSEUM_SOURCES) dao.photoById(p.id) ?: p else p

    /**
     * Первое включение режима «Видео»: прежние версии ролики не собирали.
     * Обычный обход источников — теперь он видит и видео; уже известные
     * снимки не трогаются, так что добавятся только ролики.
     */
    private fun ensureVideosIndexed() {
        viewModelScope.launch {
            if (_state.value.settings.nightNow() || dao.countVideos() > 0) return@launch
            reindex { report -> Log.i(TAG, "Видео: первый обход — $report") }
        }
    }

    /** Музеи, выбранные в режиме картин, которых ещё нет в индексе. */
    private var museumIndexing = false

    private fun ensureMuseumsIndexed(s: com.fotoframe.data.prefs.SlideshowSettings) {
        // Сборщик настроек и старт показа могут позвать это почти разом —
        // второй обход поверх первого только мешал бы.
        if (museumIndexing || s.nightNow()) return
        viewModelScope.launch {
            val missing = s.enabledMuseums().filter { dao.countAllBySource(it) == 0 }
            if (missing.isEmpty() || museumIndexing || _state.value.settings.showMode != "art") return@launch
            museumIndexing = true
            try {
                // Пока грузится список, на экране остаётся прежний кадр, а если
                // его нет — «Готовлю первый кадр…». Потом сразу первая картина.
                indexMuseums(s)
                tryOrNull { filter.apply(application.settingsStore.settings.first()) }
                clearQueue()
                val cur = _state.value.current
                if (_state.value.settings.showMode == "art" && (cur == null || cur.photo.sourceId !in com.fotoframe.source.MUSEUM_SOURCES)) advance()
            } finally {
                museumIndexing = false
            }
        }
    }

    /** Обход выбранных музеев. Возвращает строку для отчёта. */
    private suspend fun indexMuseums(s: com.fotoframe.data.prefs.SlideshowSettings, force: Boolean = false): String {
        val parts = ArrayList<String>()
        val wanted = s.enabledMuseums()
        for (m in application.sources.museums) {
            if (m.id in wanted) parts += "${m.title}: " + indexer.index(m, "*", force).describe()
        }
        return parts.joinToString("\n")
    }

    /** Снимки, которые уже на экране, в очереди или только что показаны. */
    private fun reservedIds(): Set<Long> {
        val ids = HashSet<Long>()
        _state.value.current?.photos?.forEach { ids += it.id }
        queue.forEach { slide -> slide.photos.forEach { ids += it.id } }
        history.takeLast(6).forEach { slide -> slide.photos.forEach { ids += it.id } }
        return ids
    }

    private fun dropFromQueue(photoId: Long) {
        queue.removeAll { it.contains(photoId) }
    }

    /**
     * Раскодировать кадр в память ровно так, как его запросит экран, и
     * дождаться. «Ровно так» — главное: загрузчик берёт из памяти только
     * картинку не меньше запрошенной. Прежде кадр готовился вписанным в
     * экран, а половина пары с обрезкой просит больше по ширине — память
     * не подходила, снимок раскодировался заново при показе, и на
     * исходниках с NAS или Диска вторая половина пары появлялась на
     * полторы-две секунды позже первой. Размытая подложка тоже готовится
     * заранее: на исходнике в 12 Мп и её раскодирование заметно.
     */
    private suspend fun warmToMemory(slide: Slide, timeoutMs: Long = WARM_TIMEOUT_MS) {
        if (slide.photo.isVideo) return
        val dm = application.resources.displayMetrics
        val w = dm.widthPixels.coerceAtLeast(1).toFloat()
        val h = dm.heightPixels.coerceAtLeast(1).toFloat()
        val settings = _state.value.settings
        val requests = ArrayList<ImageRequest>()

        // Повёрнутый вручную снимок раскодируется неповёрнутым — в рамку
        // с переставленными сторонами.
        fun add(url: String, photo: Photo, boxW: Float, boxH: Float, crop: Boolean) {
            val sideways = photo.rotation % 180 != 0
            val rw = (if (sideways) boxH else boxW).roundToInt().coerceAtLeast(1)
            val rh = (if (sideways) boxW else boxH).roundToInt().coerceAtLeast(1)
            requests += ImageRequest.Builder(application)
                .data(url)
                .size(rw, rh)
                .scale(if (crop) coil.size.Scale.FILL else coil.size.Scale.FIT)
                .build()
        }

        val second = slide.second
        val secondUrl = slide.secondUrl
        val backdrop: Boolean
        if (second != null && secondUrl != null) {
            val t = com.fotoframe.ui.pairTiles(w, h, dm.density, slide.photo, second)
            add(slide.displayUrl, slide.photo, t.leftW, t.height, t.crop)
            add(secondUrl, second, t.rightW, t.height, t.crop)
            backdrop = settings.fitMode != FitMode.FIT_BLACK
        } else {
            val mode = com.fotoframe.ui.effectiveFitMode(
                slide.photo.width.toFloat(), slide.photo.height.toFloat(), slide.photo.isPortrait,
                w, h, settings.fitMode, settings.portraitFitWhole
            )
            add(slide.displayUrl, slide.photo, w, h, mode == FitMode.FILL || mode == FitMode.KEN_BURNS)
            backdrop = mode == FitMode.FIT_BLUR
        }
        if (backdrop) {
            listOfNotNull(slide.displayUrl, secondUrl).forEach {
                requests += com.fotoframe.ui.backdropRequest(application, it)
            }
        }

        // Все сразу, а не по очереди: снимки пары раскодируются параллельно.
        withTimeoutOrNull(timeoutMs) {
            kotlinx.coroutines.coroutineScope {
                requests.map { r ->
                    async { tryOrNull { application.imageLoader.execute(r) } }
                }.awaitAll()
            }
        }
    }

    /**
     * Несколько попыток подряд: если у конкретного снимка не получилась
     * ссылка (сеть моргнула, файл пропал), случайный выбор почти наверняка
     * предложит другой. Это заменяет чёрный кадр на следующий рабочий.
     */
    private suspend fun buildSlideWithRetry(settings: SlideshowSettings): Slide? {
        repeat(4) {
            buildSlide(settings)?.let { return it }
            if (dao.countEnabled() == 0) return null
        }
        return null
    }

    private suspend fun buildSlide(
        settings: SlideshowSettings,
        exclude: Set<Long> = emptySet()
    ): Slide? {
        // Выборка случайная и про очередь не знает: тот же снимок может
        // выпасть дважды, пока первый ещё не показан. Несколько попыток
        // это исправляют почти всегда.
        var picked: Photo? = null
        // Роликов коротких бывает много подряд — попыток больше.
        val attempts = if (settings.showMode == "video") 12 else 6
        for (attempt in 0 until attempts) {
            val p = picker.next(settings) ?: return null
            if (p.id in exclude) continue
            // Длительность ролика неизвестна — узнаём сейчас, по заголовку
            // файла. Короткий отмечается и больше не выбирается.
            if (p.isVideo && p.durationMs == 0L && settings.minVideoSeconds > 0) {
                val ms = tryOrNull { videoProbe.durationMs(p) }
                if (ms != null) {
                    dao.setDuration(p.id, ms)
                    if (ms < settings.minVideoSeconds * 1000L) {
                        dao.setEnabledByIds(listOf(p.id), false)
                        Log.i(TAG, "Видео: «${p.displayName}» — ${ms / 1000.0} с, короче порога, пропущен")
                        continue
                    }
                }
            }
            picked = p
            break
        }
        // При заполнении очереди нельзя брать уже занятый кадр. На коротком
        // списке это приводило к повторной подготовке одного и того же файла.
        val chosen = picked ?: return null
        if (!settings.acceptsSelection(chosen)) return null
        val source = application.sources.byId(chosen.sourceId) ?: return null
        // Место на устройстве — до записи, а не после отказа.
        tryOrNull { withContext(Dispatchers.IO) { StorageGuard.ensureRoom(application) } }

        // Ролик: только адрес для плеера. Не скачивается, не разбирается,
        // в пару не встаёт.
        if (chosen.isVideo) {
            val videoUri = tryOrNull { source.resolveVideoUri(chosen) } ?: return null
            return Slide(chosen, videoUri)
        }

        val url = tryOrNull { source.resolveDisplayUrl(chosen) } ?: return null

        // Подписи для этого кадра считаются здесь же, а не ждут очереди
        // сплошного прохода: на архиве в десятки тысяч снимков очередь
        // добирается до случайно выбранного кадра практически никогда.
        // Кадр готовится заранее, пока показывается предыдущий, так что
        // время на чтение заголовка есть; ограничение — чтобы медленное
        // хранилище не задержало смену.
        val base = afterResolve(chosen)
        val photo = withTimeoutOrNull(ENRICH_TIMEOUT_MS) {
            tryOrNull { enricher.enrichNow(base, url) }
        } ?: base

        // 1.3: отсев неудачных кадров (смазанные, тёмные, пересвеченные) — свои снимки, не картины
        if (settings.skipPoor && photo.sourceId !in com.fotoframe.source.MUSEUM_SOURCES) {
            val q = qualityOf(photo, url)
            if (q >= 2) {
                dao.skipInCycle(listOf(photo.id))
                Log.i(TAG, "Качество: ${photo.displayName} — " + when (q) { 2 -> "смазан"; 3 -> "слишком тёмный"; else -> "пересвечен" } + ", пропущен")
                return null
            }
        }

        if (!settings.pairPortraits) return Slide(photo, url)

        if (!isPortrait(photo)) {
            Log.i(
                TAG,
                "Кадр ${photo.displayName} (${photo.sourceId}): одиночный, " +
                    "размеры ${photo.width}×${photo.height}, metaDone=${photo.metaDone}, попыток ${photo.metaTries}"
            )
            return Slide(photo, url)
        }

        val pair = findPartner(photo, settings)
        if (pair == null) {
            Log.i(
                TAG,
                "Кадр ${photo.displayName}: вертикальный, партнёр не найден " +
                    "(вертикальных с размерами в индексе: ${dao.countPortraits()})"
            )
            return Slide(photo, url)
        }
        Log.i(TAG, "Кадр ${photo.displayName}: пара с ${pair.first.displayName} (${pair.first.sourceId})")
        return Slide(photo, url, pair.first, pair.second)
    }

    /** 1.3: качество кадра — посчитанное раньше или сейчас по уменьшенной копии (файл уже в кэше). */
    private suspend fun qualityOf(p: Photo, url: String): Int {
        if (p.quality != 0) return p.quality
        val req = coil.request.ImageRequest.Builder(application).data(url).size(512).allowHardware(false).build()
        val r = tryOrNull { coil.Coil.imageLoader(application).execute(req) } as? coil.request.SuccessResult ?: return 1
        val bm = (r.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return 1
        val q = tryOrNull { withContext(Dispatchers.Default) { ImageSignals.quality(bm) } } ?: 1
        dao.setQuality(p.id, q)
        return q
    }

    /**
     * Ориентация известна только по размерам из EXIF. Пока они не
     * прочитаны, снимок в пару не берётся: ошибиться здесь хуже, чем
     * показать его одиночным кадром.
     */
    private fun isPortrait(photo: Photo): Boolean =
        photo.width > 0 && photo.height > photo.width

    /**
     * Второй вертикальный снимок и ссылка на него.
     *
     * Сначала пробуем ту же папку — пара из одной поездки смотрится
     * осмысленнее случайного соседства, — потом любую.
     */
    private suspend fun findPartner(
        photo: Photo,
        settings: SlideshowSettings
    ): Pair<Photo, String>? {
        val cooldown = if (settings.repeatCooldownDays > 0) {
            System.currentTimeMillis() - settings.repeatCooldownDays * DAY_MS
        } else 0L

        // Пара по содержимому: к снимку с людьми — снимок с людьми, к
        // снимку без людей — без. Требование мягкое: если подходящего
        // не нашлось, берём любой, иначе на архиве, где лица ещё не
        // досчитаны, пары просто перестали бы складываться.
        //
        // faceCount = -1 значит «лица ещё не искали». Такой снимок ни к
        // одной из групп не относится, и ограничение к нему не
        // применяется — подбирается как раньше.
        val byContent = settings.pairByContent && photo.faceCount >= 0
        val people = if (byContent && photo.faceCount > 0) 1 else 0
        val noPeople = if (byContent && photo.faceCount == 0) 1 else 0

        // Снимки, уже занятые очередью готовых кадров и экраном, в пару
        // не годятся: они ещё не отмечены показанными, и выборка их не
        // отсекает. Без этого один и тот же снимок оказывался в двух
        // соседних кадрах — один раз основным, второй раз партнёром.
        val reserved = reservedIds()

        suspend fun pick(): Photo? =
            dao.randomPortrait(photo.id, photo.albumName, cooldown, people, noPeople)
                ?: dao.randomPortrait(photo.id, null, cooldown, people, noPeople)
                ?: dao.randomPortrait(photo.id, null, 0L, people, noPeople)
                ?: dao.leastRecentPortraitLike(photo.id, people, noPeople)
                // Подходящих по содержимому не осталось — лучше пара
                // «человек с салатом», чем одинокий кадр с широкими полями.
                ?: dao.randomPortrait(photo.id, null, cooldown)
                ?: dao.randomPortrait(photo.id, null, 0L)
                ?: dao.leastRecentPortrait(photo.id)

        var found: Photo? = null
        for (attempt in 0 until 5) {
            val c = pick() ?: break
            if (c.id !in reserved) { found = c; break }
        }
        // Неизменяемая копия — чтобы компилятор уверенно знал, что дальше
        // там не null, в том числе внутри лямбд ниже.
        val candidate = found ?: return null
        if (!settings.acceptsSelection(candidate)) return null

        // Партнёр — не дубль первого кадра: два одинаковых снимка рядом
        // выглядят как ошибка. Проверка дешёвая, но работает только когда
        // у обоих посчитан хэш.
        val h1 = photo.phash
        val h2 = candidate.phash
        if (h1 != null && h2 != null && ImageSignals.hamming(h1, h2) <= SERIES_MAX_DISTANCE) {
            Log.i(TAG, "Пара: ${candidate.displayName} слишком похож на ${photo.displayName}, ищем другого")
            dao.skipInCycle(listOf(candidate.id))
            return null
        }

        val source = application.sources.byId(candidate.sourceId) ?: return null
        val url = tryOrNull { source.resolveDisplayUrl(candidate) } ?: return null

        val partnerBase = afterResolve(candidate)
        val enriched = withTimeoutOrNull(ENRICH_TIMEOUT_MS) {
            tryOrNull { enricher.enrichNow(partnerBase, url) }
        } ?: partnerBase

        return enriched to url
    }

    // ---------- Перенос настроек ----------

    /** Файл настроек в папке приложения — доступен через adb pull/push. */
    private fun settingsFile(): java.io.File =
        java.io.File(application.getExternalFilesDir(null) ?: application.filesDir, com.fotoframe.source.SmbSource.SETTINGS_FILE)

    fun exportSettings(toStorage: Boolean, onDone: (String) -> Unit) {
        viewModelScope.launch {
            val json = tryOrNull { application.settingsStore.exportJson() }
                ?: return@launch onDone("Не удалось собрать настройки")
            val bytes = json.toByteArray(Charsets.UTF_8)
            if (toStorage) {
                val ok = application.sources.smb.writeFrameFile(com.fotoframe.source.SmbSource.SETTINGS_FILE, bytes)
                onDone(
                    if (ok) "Настройки сохранены на хранилище: ${com.fotoframe.source.SmbSource.FRAME_DIR}\\${com.fotoframe.source.SmbSource.SETTINGS_FILE}"
                    else "Не удалось записать на хранилище: ${application.sources.smb.lastError ?: "нет связи"}"
                )
            } else {
                val f = settingsFile()
                val ok = tryOrNull { withContext(Dispatchers.IO) { f.writeBytes(bytes); true } } ?: false
                onDone(if (ok) "Настройки сохранены в файл: ${f.absolutePath}" else "Не удалось записать файл")
            }
        }
    }

    fun importSettings(fromStorage: Boolean, onDone: (String) -> Unit) {
        viewModelScope.launch {
            val bytes = if (fromStorage) {
                application.sources.smb.readFrameFile(com.fotoframe.source.SmbSource.SETTINGS_FILE)
                    ?: return@launch onDone("На хранилище нет файла настроек (${com.fotoframe.source.SmbSource.FRAME_DIR}\\${com.fotoframe.source.SmbSource.SETTINGS_FILE})")
            } else {
                val f = settingsFile()
                tryOrNull { withContext(Dispatchers.IO) { if (f.exists()) f.readBytes() else null } }
                    ?: return@launch onDone("Файла нет: ${f.absolutePath}")
            }
            val n = try {
                application.settingsStore.importJson(String(bytes, Charsets.UTF_8))
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                return@launch onDone("Файл настроек не подошёл: ${e.message}")
            }
            // Источники могли смениться — пересчитать допуск и обойти заново.
            clearQueue()
            onDone("Применено настроек: $n. Обновляю список…")
            reindex { onDone("Применено настроек: $n. $it") }
        }
    }

    /** Сколько записей от источника в индексе — для кнопки удаления. */
    private val _sourceCounts = MutableStateFlow<Map<String, Int>>(emptyMap())
    val sourceCounts: StateFlow<Map<String, Int>> = _sourceCounts.asStateFlow()

    fun loadSourceCounts() {
        viewModelScope.launch {
            _sourceCounts.value = listOf("local", "yandex", "smb", "nc", "met", "cleveland", "hermitage", "tretyakov", "rusmuseum")
                .associateWith { dao.countAllBySource(it) } + ("video" to dao.countVideos())
        }
    }

    /**
     * Убрать из индекса всё от источника. Для случая, когда источник
     * отключён насовсем: держать его записи незачем, они только
     * раздувают счётчики.
     */
    fun removeSourcePhotos(sourceId: String, onDone: (String) -> Unit) {
        viewModelScope.launch {
            val n = dao.countAllBySource(sourceId)
            dao.deleteBySource(sourceId)

            val kept = history.filterNot { it.photos.any { p -> p.sourceId == sourceId } }
            history.clear()
            history.addAll(kept)
            historyPos = -1
            clearQueue()

            val cur = _state.value.current
            if (cur != null && cur.photos.any { it.sourceId == sourceId }) {
                _state.value = _state.value.copy(inHistory = false)
                advance()
            }
            loadSourceCounts()
            onDone("Удалено из индекса: $n")
        }
    }

    /**
     * Пересчёт фильтра. Вызывается после каждой правки настроек содержимого —
     * переиндексация при этом не нужна, потому что фильтр только переставляет
     * флаг допуска у уже собранных записей.
     */
    fun applyFilter(onDone: (String) -> Unit = {}) {
        viewModelScope.launch {
            val s = application.settingsStore.settings.first()
            val r = filter.apply(s)
            clearQueue()
            onDone(r.describe())
        }
    }

    // ---------- Обзор папок ----------

    /**
     * Открывает обзор для источника. Корень у каждого свой: у сетевой папки
     * это верх шары, у Яндекс.Диска — disk:/.
     */
    fun openBrowser(sourceId: String, title: String, purpose: String = "photos") {
        val root = when (sourceId) {
            "yandex" -> "disk:/"
            // Сетевая папка начинается со списка общих папок хранилища —
            // кроме папки с музыкой: она внутри уже выбранной общей папки.
            "smb" -> if (purpose == "music") "" else SHARES_ROOT
            else -> ""
        }
        _browse.value = BrowseState(
            visible = true,
            sourceId = sourceId,
            title = title,
            purpose = purpose,
            path = root,
            stack = emptyList(),
            loading = true
        )
        loadFolders(root)
    }

    fun browseInto(folder: Folder) {
        val current = _browse.value

        // Выбор общей папки: сохраняем её в настройки и заходим в корень.
        if (folder.path.startsWith(SHARE_PREFIX)) {
            val shareName = folder.path.removePrefix(SHARE_PREFIX)
            browseJob?.cancel()
            browseJob = viewModelScope.launch {
                val s = application.settingsStore.settings.first()
                application.settingsStore.setSmb(s.smbHost, shareName, s.smbUser, s.smbPassword, "")
                _browse.value = _browse.value.copy(
                    path = "",
                    stack = current.stack + current.path,
                    loading = true,
                    error = null
                )
                loadFolders("")
            }
            return
        }

        _browse.value = current.copy(
            path = folder.path,
            pathName = folder.name,
            stack = current.stack + current.path,
            loading = true,
            error = null
        )
        loadFolders(folder.path)
    }

    /** Возврат на уровень выше. Со дна стека закрывает обзор. */
    fun browseUp() {
        val current = _browse.value
        if (current.stack.isEmpty()) {
            closeBrowser()
            return
        }
        val parent = current.stack.last()
        _browse.value = current.copy(
            path = parent,
            pathName = "",
            stack = current.stack.dropLast(1),
            loading = true,
            error = null
        )
        loadFolders(parent)
    }

    fun closeBrowser() {
        browseJob?.cancel()
        _browse.value = BrowseState()
    }

    /** Текущий путь выбран пользователем. null — выбирать здесь нечего (список шар). */
    fun chosenPath(): String? = _browse.value.path.takeIf { it != SHARES_ROOT }

    private fun loadFolders(path: String) {
        browseJob?.cancel()
        browseJob = viewModelScope.launch {
            val state = _browse.value
            val source = application.sources.byId(state.sourceId)

            if (source == null) {
                _browse.value = state.copy(loading = false, error = "Источник недоступен")
                return@launch
            }

            // Верхний уровень сетевого хранилища — его общие папки. Шара
            // ещё не выбрана, поэтому обычная проверка готовности здесь
            // не подходит.
            if (state.sourceId == "smb" && path == SHARES_ROOT) {
                val smb = application.sources.smb
                val shares = tryOrNull { smb.listShares() }.orEmpty()
                ensureActive()
                _browse.value = _browse.value.copy(
                    loading = false,
                    entries = shares.map { Folder(path = SHARE_PREFIX + it, name = it) },
                    error = if (shares.isEmpty()) {
                        "Не удалось получить список общих папок. Проверьте адрес, " +
                            "имя пользователя и пароль." +
                            (smb.lastError?.let { "\n\n" + it } ?: "")
                    } else {
                        null
                    }
                )
                return@launch
            }

            if (tryOrNull { source.isReady() } != true) {
                // Показываем настоящую причину, а не общую фразу: без этого
                // неверный пароль, отсутствующая шара и несогласованный
                // протокол выглядят на экране одинаково — и, что хуже,
                // сообщение про NAS уходило и для Яндекс.Диска.
                val detail = when (source) {
                    is com.fotoframe.source.SmbSource -> source.lastError
                    is com.fotoframe.source.yandex.YandexDiskSource -> source.lastError
                    is com.fotoframe.source.NextcloudSource -> source.lastError
                    else -> null
                }
                val head = when (state.sourceId) {
                    "yandex" -> "Не удалось подключиться к Яндекс.Диску."
                    "smb" -> "Не удалось подключиться. Проверьте адрес, общую папку, имя пользователя и пароль."
                    "nc" -> "Не удалось подключиться к Диску. Проверьте адрес, имя и пароль приложения."
                    else -> "Не удалось подключиться."
                }
                ensureActive()
                _browse.value = state.copy(
                    loading = false,
                    error = head + (detail?.let { "\n\n" + it } ?: "")
                )
                return@launch
            }

            // Текст ошибки нужен в окне обзора, а отмену проглатывать нельзя —
            // поэтому не tryOrNull, а явный перехват.
            var failure: String? = null
            val folders = try {
                source.listFolders(path.ifBlank { null })
            } catch (e: Throwable) {
                e.rethrowIfCancelled()
                failure = "Ошибка чтения: ${e.message}"
                emptyList()
            }
            ensureActive()
            _browse.value = _browse.value.copy(
                loading = false,
                entries = folders,
                error = failure
            )
        }
    }

    // ---------- Обновление индекса ----------

    /**
     * Обновление при запуске — только если с прошлого прошло достаточно
     * времени. Заставка открывает это окно по несколько раз в день, и
     * полный обход трёх источников при каждом запуске мешал показу.
     */
    fun reindexIfStale(maxAgeMs: Long, onDone: (String) -> Unit = {}) {
        viewModelScope.launch {
            // 1.4: «только вручную» — и при запуске тоже не обходим
            val settings = application.settingsStore.settings.first()
            if (settings.indexEveryHours == 0 || settings.nightNow()) return@launch
            val last = application.settingsStore.lastIndexAt()
            if (System.currentTimeMillis() - last >= maxAgeMs) reindex(onDone = onDone)
        }
    }

    /**
     * Ручное обновление индекса с экрана настроек.
     *
     * @param force удалять пропавшие записи, даже если их подозрительно
     *   много. Для случая, когда пользователь сам переложил архив.
     */
    fun reindex(force: Boolean = false, onDone: (String) -> Unit = {}) {
        if (indexing) {
            if (!force) pendingReindex = onDone
            onDone(if (force) "Обновление уже идёт" else "Обновлю список после текущего обхода")
            return
        }
        indexing = true

        viewModelScope.launch {
            val report = StringBuilder()
            try {
                val settings = application.settingsStore.settings.first()

                // В режиме картин «обновить список» — это про музеи.
                if (settings.showMode == "art") {
                    report.append(indexMuseums(settings, force))
                    val f = filter.apply(application.settingsStore.settings.first())
                    report.append("\nК показу допущено ${f.enabled}")
                    onDone(report.toString().trim())
                    clearQueue()
                    return@launch
                }

                val all = ArrayList<Pair<String, Indexer.Result>>()
                val local = indexer.index(application.sources.local, settings.localFolder.ifBlank { "*" }, force)
                all += "local" to local
                report.append("Устройство: ${local.describe()}")

                if (settings.showMode != "local" && settings.yandexToken != null) {
                    val r = indexer.index(application.sources.yandex, settings.yandexFolder, force)
                    all += "yandex" to r
                    report.append("\nЯндекс.Диск: ${r.describe()}")
                } else {
                    report.append("\nЯндекс.Диск: токен не задан")
                }

                if (settings.showMode != "local" && settings.smbHost.isNotBlank() && settings.smbShare.isNotBlank()) {
                    val r = indexer.index(application.sources.smb, settings.smbFolder, force)
                    all += "smb" to r
                    val detail = application.sources.smb.lastError
                    report.append("\nСетевая папка: " + if (r.ok) r.describe() else (detail ?: r.error))
                }

                if (settings.showMode != "local" && settings.ncConfigured()) {
                    val r = indexer.index(application.sources.nextcloud, settings.ncFolder, force)
                    all += "nc" to r
                    val detail = application.sources.nextcloud.lastError
                    report.append("\nДиск: " + if (r.ok) r.describe() else (detail ?: r.error))
                }

                val s = application.settingsStore.settings.first()
                val f = filter.apply(s)
                report.append("\n" + f.describe())
                application.settingsStore.setLastIndex(System.currentTimeMillis(), "кнопкой, " + Indexer.summary(all))
                onDone(report.toString().trim())

                // Ручное обновление — повод дать ещё попытки тому, что не
                // удалось прочитать: возможно, хранилище снова в сети.
                dao.resetTries()
                clearQueue()
                loadSourceCounts()
            } finally {
                indexing = false
                val pending = pendingReindex
                pendingReindex = null
                if (pending != null) reindex(onDone = pending)
            }

            // Дообработка идёт фоном и может занять часы, показ её не ждёт.
            // Порядок важен: сперва дешёвый разбор EXIF по всей коллекции
            // (даты и координаты), затем города, и только потом поиск лиц.
            tryOrNull {
                enricher.enrichAll {
                    onDone(report.toString().trim() + "\n" + placesReport())
                }
            }
        }
    }

    /**
     * Что происходит с коллекцией и с кадром на экране. Показывается при
     * открытии настроек: по ней видно, идёт ли дообработка, застряла ли,
     * и почему у конкретного снимка нет подписи.
     */
    fun showDiagnostics(onDone: (String) -> Unit) {
        viewModelScope.launch { onDone(diagnostics()) }
    }

    /** Последние строки W/E из журнала самой рамки, коротко. */
    private suspend fun recentProblems(): List<String> = withContext(Dispatchers.IO) {
        runCatching {
            val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "800", "-v", "time", "*:W"))
            val out = p.inputStream.bufferedReader().readLines()
            p.destroy()
            val ours = setOf(
                "Slideshow", "PhotoEnricher", "SmbSource", "IndexWorker", "Video", "Music",
                "Museum", "Weather", "Storage", "Indexer", "YandexDisk", "FotoFrame", "Nextcloud"
            )
            out.filter { line ->
                // «09-27 12:49:19.915 W/Video(27722): …»
                val tag = line.substringAfter(' ').substringAfter(' ').substringAfter('/').substringBefore('(').trim()
                val text = line.substringAfter("): ", "").trimStart()
                // 1.8: без строк стека («at com.…», «Caused by…» оставляем) — иначе одна ошибка сетевой
                // папки занимала весь экран и прятала остальное
                (tag in ours || line.contains("AndroidRuntime") || line.contains("FATAL")) &&
                    !text.startsWith("at ") && !text.startsWith("...")
            }
                .asReversed().distinctBy { it.substringAfter("): ", it) }.asReversed()   // повторы — один раз, последний
                .takeLast(12)
                .map { line ->
                    val time = line.substringAfter(' ').substringBefore('.')
                    val text = line.substringAfter("): ", line)
                    "$time  " + text.take(140)
                }
        }.getOrDefault(emptyList())
    }

    private suspend fun diagnostics(): String {
        val max = PhotoEnricher.MAX_TRIES
        val total = dao.countEnabled()
        val lines = ArrayList<String>()

        lines += "Коллекция: $total к показу " +
            "(устройство ${dao.countBySource("local")}, " +
            "Яндекс ${dao.countBySource("yandex")}, " +
            "сеть ${dao.countBySource("smb")}, " +
            "Диск ${dao.countBySource("nc")})"
        lines += "EXIF прочитан: ${dao.countMetaDone()}, " +
            "в очереди: ${dao.countNeedingMeta(max)}, " +
            "не читается: ${dao.countMetaStuck(max)}"
        lines += "Настоящая дата съёмки: ${dao.countExactDate()}"
        lines += "С координатами: ${dao.countWithCoords()}, " +
            "с местом: ${dao.countWithPlace()}, " +
            "ждут геокодер: ${dao.countPlacePending()}, " +
            "места нет: ${dao.countPlaceEmpty()}"
        lines += if (indexing) "Обновление списка идёт" else "Обновление списка не идёт"

        val shownId = _state.value.current?.photo?.id
        val p = shownId?.let { dao.byId(it) }
        if (p != null) {
            val date = when {
                p.takenAtExact -> "настоящая"
                p.metaDone -> "в EXIF нет — показана не будет"
                p.metaTries >= max -> "EXIF не читается (попыток ${p.metaTries})"
                else -> "EXIF ещё не читали (попыток ${p.metaTries})"
            }
            val placeName = p.placeName
            val place = when {
                p.latitude == null -> "координат нет"
                placeName == null -> "координаты есть, места ещё нет (попыток ${p.placeTries})"
                placeName.isEmpty() -> "координаты есть, геокодер не нашёл названия"
                else -> placeName
            }
            lines += "Текущий кадр: ${p.sourceId}, ${p.displayName}"
            lines += "  дата: $date; место: $place"
            // Координаты — чтобы сверить с другой программой, откуда место.
            val la = p.latitude
            val lo = p.longitude
            if (la != null && lo != null) {
                lines += "  координаты: %.5f, %.5f".format(java.util.Locale.US, la, lo)
            }
        }

        // Последние предупреждения и ошибки самой рамки — прямо на экране.
        // Пользователю не нужны adb и компьютер: открыл диагностику в момент
        // сбоя, сфотографировал экран. Приложение читает только свой журнал,
        // разрешений для этого не нужно.
        val recent = recentProblems()
        if (recent.isNotEmpty()) {
            lines += ""
            lines += "Последние предупреждения:"
            lines += recent
        }
        // Свободное место — частый подозреваемый, пусть будет на виду.
        lines += "Свободно на устройстве: %.0f МБ".format(application.cacheDir.usableSpace / 1048576.0)

        return lines.joinToString("\n")
    }

    /** Короткая сводка по подписям — чтобы видеть, что дообработка идёт. */
    private suspend fun placesReport(): String {
        val places = dao.countWithPlace()
        val pending = dao.countNeedingMeta(PhotoEnricher.MAX_TRIES)
        return "Снимков с местом съёмки: $places" +
            if (pending > 0) ", ещё разбирается: $pending" else ""
    }

    companion object {
        private const val TAG = "Slideshow"

        /** Виртуальный корень обзора сетевого хранилища: список общих папок. */
        const val SHARES_ROOT = "\u0000shares"

        /** Путь элемента в этом списке: префикс + имя общей папки. */
        const val SHARE_PREFIX = "\u0000share:"

        private const val HISTORY_LIMIT = 20

        /** Потолок на разбор кадра перед показом: заголовок, место, лица. */
        private const val ENRICH_TIMEOUT_MS = 15_000L

        private const val DAY_MS = 24L * 60 * 60 * 1000

        /** Ступени увеличения. Первая — обычный показ. */
        /** 2.2: файлы с фото стены в папке приложения; длинная сторона не больше [WALL_MAX_PX]. */
        private const val WALL_PREFIX = "wall_"
        private const val WALL_MAX_PX = 2560

        private val ZOOM_STEPS = listOf(1f, 1.5f, 2f, 3f, 4f)

        /** После стольких нечитаемых кадров подряд — сообщение и обычная пауза. */
        private const val MAX_LOAD_FAILURES = 5

        /** Сколько скрытых показывать в настройках. */
        private const val HIDDEN_LIST_LIMIT = 100

        /** Через сколько убрать сообщение об удалении. */
        private const val MESSAGE_MS = 6_000L

        /** Повтор попытки, пока на экране пусто. */
        private const val EMPTY_RETRY_MS = 5_000L

        /** Сколько кадров держать готовыми впереди. */
        private const val PREFETCH_DEPTH = 5

        /** Сколько из них — раскодированными в памяти. */
        private const val MEMORY_AHEAD = 2

        /** Пауза перед вторым запасным кадром — он ещё близко. */
        private const val FILL_GAP_SOON_MS = 3_000L

        /** Пауза перед остальными — они понадобятся через минуту-две. */
        private const val FILL_GAP_LATER_MS = 8_000L

        /** Потолок ожидания раскодировки перед показом. */
        private const val WARM_TIMEOUT_MS = 5_000L

        /** Подготовка кадра очереди в фоне — экран её не ждёт. */
        private const val WARM_BACKGROUND_MS = 30_000L

        /** Окно серии по времени съёмки — в обе стороны. */
        private const val SERIES_WINDOW_MS = 90_000L

        /** Хэши ближе этого — почти одинаковые кадры (из 64 бит). */
        private const val SERIES_MAX_DISTANCE = 10

        /** Как часто спрашивать погоду. Сеть при этом трогается раз в полчаса. */
        private const val WEATHER_POLL_MS = 5L * 60 * 1000


    }
}
