package com.fotoframe.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

enum class PhotoOrder {
    /** Случайно, все снимки равноправны. */
    RANDOM,

    /** Случайно, но новые заметно чаще. */
    RANDOM_RECENT_FIRST,

    /** Строго от новых к старым. */
    NEWEST_FIRST,

    /** Строго от старых к новым — семейная хроника по порядку. */
    OLDEST_FIRST
}

enum class Transition {
    CROSSFADE,
    SLIDE,
    ZOOM_BLUR,
    PUSH_UP,

    /** Кадры как грани куба: старый уходит в глубину, новый выезжает. */
    CUBE,

    /** Новый кадр раскрывается кругом из центра. */
    CIRCLE,

    /** Новый кадр наезжает шторкой слева направо. */
    WIPE,

    /** Смена через белую вспышку. */
    FLASH,

    RANDOM
}

/** Как кадр вписывается в экран. */
/** 1.3: рама вокруг кадра в режиме «целиком» — как картина на стене (заставка LG, Samsung The Frame). */
enum class FrameStyle {
    NONE,
    /** Золотой багет. */
    GOLD,
    /** Тёмное дерево. */
    DARK_WOOD,
    /** Светлое дерево. */
    LIGHT_WOOD,
    /** Узкая чёрная, современная. */
    BLACK,
    /** Узкая белая, галерейная. */
    WHITE
}

/** 1.3: где погода: вместе с часами (как раньше) или в своём углу — не подпрыгивает от подписей кадра. */
enum class WeatherCorner { WITH_CLOCK, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

/** 2.1: угол экрана для часов с датой и для сведений о снимке. */
enum class ScreenCorner(val top: Boolean, val right: Boolean) {
    TOP_LEFT(true, false), TOP_RIGHT(true, true), BOTTOM_LEFT(false, false), BOTTOM_RIGHT(false, true);

    /** Тот же край по высоте, но слева или справа: подписи пары стоят каждая у своего снимка. */
    fun side(right: Boolean): ScreenCorner = entries.first { it.top == top && it.right == right }
}

/** 2.1: ширина рамы и паспарту — во сколько раз шире или уже обычной. */
enum class FrameWidth(val factor: Float) { NARROW(0.55f), MEDIUM(1f), WIDE(1.6f) }

/** 2.1: сколько стены видно вокруг картины: доля экрана под картину по ширине и по высоте. */
enum class WallMargin(val shareW: Float, val shareH: Float) { NONE(1f, 1f), SMALL(0.96f, 0.95f), NORMAL(0.90f, 0.88f) }

/** 2.1: цвет стены за рамой: [lit] — под лампой, [dark] — у краёв. */
enum class WallColor(val lit: Long, val dark: Long) {
    DARK(0xFF3B3631, 0xFF1A1714),
    BLACK(0xFF000000, 0xFF000000),
    GRAY(0xFF8C8F92, 0xFF55585B),
    BEIGE(0xFFD8CBB4, 0xFFA39478),
    GREEN(0xFF46604F, 0xFF22332A),
    BLUE(0xFF3F5670, 0xFF1C2938),
    LIGHT(0xFFF3F1EC, 0xFFCBC7BE),
    /** 2.2: своё фото стены — [SlideshowSettings.wallPhoto]; цвета видны, пока оно не загрузилось. */
    PHOTO(0xFF3B3631, 0xFF1A1714)
}

/** 2.1: рама у двух вертикальных снимков рядом: без рамы (как раньше), одна на двоих или у каждого своя. */
enum class PairFrame { NONE, COMMON, SEPARATE }

enum class FitMode {
    /** Целиком, поля закрашиваются размытым фоном из самого снимка. */
    FIT_BLUR,

    /** Целиком, поля чёрные. */
    FIT_BLACK,

    /** Заполнить экран, края обрезаются. */
    FILL,

    /** Заполнить и медленно двигать кадр — эффект Кена Бёрнса. */
    KEN_BURNS
}

data class SlideshowSettings(
    val intervalSeconds: Int = 20,
    val order: PhotoOrder = PhotoOrder.RANDOM_RECENT_FIRST,
    val transition: Transition = Transition.RANDOM,
    val transitionMillis: Int = 1200,
    val fitMode: FitMode = FitMode.FIT_BLUR,

    /**
     * Наезд на лицо. Работает поверх режима «во весь экран с наездом»:
     * если на снимке найдено лицо, камера ведёт к нему, а не к центру.
     */
    val faceFocus: Boolean = true,

    /**
     * Наезд на лицо и в режимах «целиком». Кадр появляется весь, с полями,
     * и за время показа медленно увеличивается к лицу — ровно настолько,
     * чтобы поля ушли. Только для горизонтальных снимков с найденным лицом.
     */
    val fitFaceZoom: Boolean = true,

    /**
     * Глубина наезда: во сколько раз кадр увеличивается за показ.
     * 1.0 — движения нет. Скорость отдельной настройкой не задаётся:
     * наезд всегда растянут на время показа, поэтому его темп задаётся
     * интервалом смены, а этим ползунком — насколько далеко он уедет.
     */
    val zoomStrength: Float = 1.12f,

    /**
     * Доля показа, за которую наезд успевает пройти. 1.0 — движение
     * растянуто на весь кадр (спокойно), 0.3 — заканчивается за треть
     * показа и дальше кадр стоит крупным планом (заметно). При коротком
     * интервале только этим и получается сделать наезд быстрым.
     */
    val zoomPace: Float = 1f,

    /**
     * Наезд в режимах «целиком» и без лица в кадре — тогда просто от
     * центра. Иначе такие снимки стоят неподвижно.
     */
    val zoomWithoutFace: Boolean = true,

    /**
     * Пропускать серии почти одинаковых кадров: из десяти снимков с одной
     * точки за цикл показывается один. Похожесть — по перцептивному хэшу,
     * серия — та же папка и полторы минуты по времени съёмки.
     */
    val skipSimilar: Boolean = true,

    /**
     * Подбирать пару вертикальных по содержимому: снимок с людьми — к
     * снимку с людьми, без людей — к такому же. Иначе рядом с портретом
     * оказывается тарелка с ужином, и пара выглядит случайной, каковой
     * и является. Работает по числу найденных лиц; снимки, у которых
     * лица ещё не искали, в расчёт не берутся и подбираются как раньше.
     */
    val pairByContent: Boolean = true,

    /** Погода поверх кадра, рядом с часами. */
    val showWeather: Boolean = false,

    /**
     * Координаты для погоды. Задаются поиском города в настройках —
     * вводить широту и долготу с пульта никто не станет.
     */
    val weatherLat: Float = 0f,
    val weatherLon: Float = 0f,

    /** Название места, чтобы в настройках было видно, что выбрано. */
    val weatherPlace: String = "",

    /**
     * Личный ключ Яндекс Погоды, необязательный. Бесплатный тариф
     * «Погода для умного дома» — только для некоммерческого использования,
     * ключ у каждого свой. Задан — Яндекс спрашивается первым.
     */
    val yandexWeatherKey: String = "",

    /**
     * Как часто спрашивать Яндекс, в минутах, шаг 30: от 30 минут до
     * 6 часов. У бесплатного тарифа 30 запросов в сутки на ключ; раз в
     * 30 минут — это 48 с одного устройства, поэтому по умолчанию раз в
     * два часа (12 на устройство — укладываются и два устройства на одном
     * ключе). Короткий интервал оставлен для платных тарифов.
     */
    val yandexRefreshMinutes: Int = 120,

    /** Дописывать город в строку погоды на экране. */
    val showWeatherCity: Boolean = false,

    // ---------- Что показывать ----------

    /**
     * photos — свои фотографии (устройство, Диск, NAS); art — картины
     * музеев. Не смешиваются: в режиме картин нет ни одной фотографии.
     */
    val showMode: String = "photos",
    // Идентификаторы строк текущего индекса. Не переносить на другое устройство.
    val favorites: Set<Long> = emptySet(),

    /** Музеи в режиме картин — перемешиваются между собой. Российские — через Викиданные. */
    val artRusMuseum: Boolean = true,
    val artTretyakov: Boolean = true,
    val artHermitage: Boolean = true,
    val artMet: Boolean = true,
    val artCleveland: Boolean = true,

    /** Подпись картины: автор, название, год и музей. */
    val showArtCaption: Boolean = true,

    /** Подпись картины по-русски, если перевод есть; иначе — на языке музея. */
    val artRussian: Boolean = true,

    /**
     * Ролики короче этого, секунды, не показываются — случайные нажатия
     * «видео» вместо «фото» на телефоне. 0 — показывать все.
     */
    val minVideoSeconds: Int = 5,

    // ---------- Фон под снимком ----------

    /**
     * Насыщенность размытого фона, 0..1.5. 0 — чёрно-белый, 0.55 —
     * приглушённый (по умолчанию), 1.0 — как снимок, 1.5 — сочнее снимка.
     * Затемнение подстраивается само: чем насыщеннее, тем светлее.
     */
    val backdropSaturation: Float = 0.55f,

    // ---------- Фоновая музыка ----------

    /** off — выключена; device — музыка с устройства; smb — папка на NAS; stream — радио по адресу. */
    val musicMode: String = "off",

    /** Папка с музыкой на сетевом хранилище (внутри выбранной общей папки). */
    val musicSmbFolder: String = "",

    /**
     * Папка с музыкой на устройстве — относительный путь из аудиобиблиотеки
     * («Music/Jazz/»). Пусто — вся музыка.
     */
    val musicDeviceFolder: String = "",

    /** Адрес потока интернет-радио. */
    val musicStreamUrl: String = "",

    /** Громкость, 0..100. */
    val musicVolume: Int = 40,

    /** Ветер в строке погоды: «· ветер 7 м/с». */
    val showWind: Boolean = false,

    /**
     * Вторая строка погоды — осадки в ближайшие 12 часов: «дождь с 15:00».
     * Появляется, только когда есть что сказать.
     */
    val showPrecipHint: Boolean = false,

    /**
     * Насколько сильно новые снимки вытесняют старые.
     * 1 — без приоритета, 5 — половина показов из свежих 4% коллекции.
     */
    val recencyBias: Float = 3f,

    /** Доля показов, отдаваемая пулу ещё не виденных новинок. */
    val freshBoost: Float = 0.3f,

    /** Сколько дней снимок считается новинкой. */
    val freshWindowDays: Int = 14,

    val showClock: Boolean = true,
    val showDate: Boolean = true,
    val showPhotoDate: Boolean = true,
    val showLocation: Boolean = true,

    /**
     * Имя файла под снимком. Для коллекций картин это по сути название
     * работы: «Айвазовский_Девятый_вал.jpg». Показывается без расширения,
     * подчёркивания — пробелами.
     */
    val showFileName: Boolean = false,
    val pairPortraits: Boolean = true,

    /**
     * Вертикальные снимки показывать целиком, даже когда для остальных
     * выбрано заполнение экрана. Вертикальный кадр на широком экране при
     * обрезке теряет около половины изображения, и это почти всегда хуже
     * полей по бокам.
     */
    val portraitFitWhole: Boolean = true,
    val keepScreenOn: Boolean = true,

    /** Не показывать снимок, если он был на экране за последние N дней. 0 — без ограничения. */
    val repeatCooldownDays: Int = 30,

    // --- Что не пускать на экран ---

    /** Минимальное разрешение в мегапикселях. 0 — не проверять. */
    val minMegapixels: Float = 2f,

    /** Минимальный вес файла в килобайтах. Отсекает иконки и мелкую графику. */
    val minFileSizeKb: Int = 300,

    /** Скриншоты, загрузки, папки мессенджеров. */
    val skipJunkFolders: Boolean = true,

    /** PNG почти всегда графика, а не снимок с камеры. */
    val skipPng: Boolean = true,

    /**
     * Предельное соотношение сторон. Отсекает штрихкоды, чеки, узкие
     * панорамы и длинные скриншоты переписки.
     */
    val maxAspectRatio: Float = 2.2f,

    val yandexToken: String? = null,
    val yandexFolder: String = "disk:/",

    // --- Сетевая папка (SMB2/SMB3) ---
    /** Адрес хранилища: IP или имя, без smb:// и без имени шары. */
    val smbHost: String = "",
    /** Имя общей папки верхнего уровня, например Photo или media. */
    val smbShare: String = "",
    /** Пустой пользователь означает гостевой доступ. */
    val smbUser: String = "",
    val smbPassword: String = "",
    val smbDomain: String = "",
    /** Подпапка внутри шары. Пусто — вся шара целиком. */
    val smbFolder: String = "",

    // --- 1.5: Диск на Nextcloud (WebDAV) — фото откуда угодно, не только из домашней сети ---
    /** Адрес Диска: https://disk.example.ru или просто disk.example.ru. */
    val ncUrl: String = "",
    val ncUser: String = "",
    /** Пароль приложения из настроек Диска (Безопасность), не основной пароль. */
    val ncPassword: String = "",
    /** Папка от корня Диска: «/Фото». Пусто — весь Диск. Подпапки обходятся всегда. */
    val ncFolder: String = "",
    /** Показывать исходные файлы, а не превью Диска (2560 точек). */
    val ncOriginals: Boolean = false,

    // ---------- Добавлено в 1.1 ----------

    /**
     * Папка на устройстве или флешке — идентификатор альбома (BUCKET_ID)
     * системной медиатеки. Пусто — все снимки устройства.
     */
    val localFolder: String = "",

    /** Название выбранной папки устройства — для показа в настройках. */
    val localFolderName: String = "",

    /**
     * Через сколько секунд после смены кадра появляются имя файла и подпись
     * картины. 0 — сразу. Задержка нужна, чтобы успеть угадать автора.
     */
    val captionDelaySeconds: Int = 0,

    /** 2.1: размер каждой надписи отдельно, 1.0 — обычный. До 2.1 размер был один на все. */
    val clockScale: Float = 1f,
    val dateScale: Float = 1f,
    val captionScale: Float = 1f,

    /** 2.1: угол часов с датой и угол сведений о снимке. */
    val clockCorner: ScreenCorner = ScreenCorner.BOTTOM_LEFT,
    val captionCorner: ScreenCorner = ScreenCorner.BOTTOM_LEFT,

    /** Музыка и в экранной заставке. По умолчанию нет: заставка включается сама, в том числе ночью. */
    val musicInScreensaver: Boolean = false,

    /** Ночной режим музыки: с [musicNightFrom] до [musicNightTo] часов громкость [musicNightVolume]. */
    val musicNight: Boolean = false,
    val musicNightFrom: Int = 23,
    val musicNightTo: Int = 7,

    /** Громкость ночью, 0..100. 0 — музыка ночью выключена. */
    val musicNightVolume: Int = 0,

    /** ПИН-код на вход в настройки. Пусто — без кода. */
    val settingsPin: String = "",

    /**
     * 1.3: блокировка (режим киоска) — планшет на подоконнике: приложение закреплено на экране (закрепление Android),
     * выход и вход в настройки — только по [settingsPin].
     */
    val kioskLock: Boolean = false,

    /** 1.3: часы, погода и подписи раз в несколько минут чуть сдвигаются — защита OLED-экрана от выгорания. */
    val burnInShift: Boolean = true,

    /** 1.3: «В этот день»: доля кадров (0–50 %) из снимков, сделанных в этот же день в прошлые годы; 0 — выключено. */
    val memoriesShare: Int = 20,
    /** Сколько дней до и после сегодняшней даты считается «этим днём». */
    val memoriesWindowDays: Int = 3,

    /**
     * 1.3: расписание экрана: вне промежутков показа рамка спит — чёрный экран или тусклые часы.
     * 2.2: [showWeekend] действует в субботу и воскресенье, если включено [weekendApart]; иначе дни одинаковые.
     */
    val screenSleep: Boolean = false,
    val showWeekday: List<ShowSpan> = listOf(ShowSpan(7 * 60, 23 * 60)),
    val showWeekend: List<ShowSpan> = listOf(ShowSpan(7 * 60, 23 * 60)),
    val weekendApart: Boolean = false,
    /** Ночью — тусклые часы (true) или совсем чёрный экран (false). */
    val sleepClock: Boolean = true,

    /** 1.3: рама и паспарту в режиме «целиком» — для своих снимков и для картин музеев отдельно. */
    val framePhotos: FrameStyle = FrameStyle.NONE,
    val matPhotos: Boolean = false,
    val frameArt: FrameStyle = FrameStyle.NONE,
    val matArt: Boolean = true,
    /** 2.1: размеры и стена — общие для своих снимков и картин. */
    val frameWidth: FrameWidth = FrameWidth.MEDIUM,
    val matWidth: FrameWidth = FrameWidth.MEDIUM,
    val wallMargin: WallMargin = WallMargin.NORMAL,
    val wallColor: WallColor = WallColor.DARK,
    /** 2.2: имя файла с фото стены в папке приложения; пусто — фото не выбирали. На другое устройство не переносится. */
    val wallPhoto: String = "",
    val pairFrame: PairFrame = PairFrame.COMMON,

    /** 1.3: не показывать смазанные, слишком тёмные и пересвеченные снимки. */
    val skipPoor: Boolean = false,

    /** 1.3: погода — угол; появление на [weatherShowSec] с раз в [weatherEveryMin] минут (0 — всегда видна). */
    val weatherCorner: WeatherCorner = WeatherCorner.WITH_CLOCK,
    val weatherShowSec: Int = 0,
    val weatherEveryMin: Int = 2,
    /** Описание погоды словами («переменная облачность»); выключено — только значок и цифры. */
    val weatherCondition: Boolean = true,
    /** Текущая погода и прогноз по дням одной строкой. */
    val weatherOneLine: Boolean = false,

    /** Запускать рамку после включения устройства. */
    val autostart: Boolean = false,

    /**
     * Яндекс.Диск: показывать исходные файлы, а не превью. Превью у Диска
     * не крупнее 1920 точек по ширине и заметно пережато — на 4K-экране
     * это видно. Исходник весит больше и дольше идёт по сети.
     */
    val yandexOriginals: Boolean = false,

    // ---------- Добавлено в 1.2 ----------

    /** Прогноз на несколько дней строкой под погодой: «пт ☀ +9°/+3°». */
    val showForecast: Boolean = false,

    /** На сколько дней вперёд, начиная с завтра. */
    val forecastDays: Int = 3,

    /**
     * Размер строк погоды. С 2.1 — сам по себе, а не поверх общего размера
     * надписей: общего больше нет.
     */
    val weatherScale: Float = 1f,

    /** 1.4: цвет часов, даты, погоды и подписей — жёлтый виден на любом кадре. */
    val textTint: TextTint = TextTint.WHITE,

    /** 1.4: как часто список снимков обновляется сам, в часах; 0 — только кнопкой. */
    val indexEveryHours: Int = 6
)

/** 1.4: цвета надписей поверх кадра. */
enum class TextTint(val argb: Long, val label: String) {
    WHITE(0xFFFFFFFF, "Белый"),
    YELLOW(0xFFFFE066, "Жёлтый"),
    ACID(0xFFE6FF00, "Кислотно-жёлтый"),
    CYAN(0xFF7FE7FF, "Голубой"),
    GREEN(0xFF7CFF8A, "Зелёный")
}

/** 1.4: варианты автообновления списка, часы; 0 — вручную. */
val INDEX_EVERY_CHOICES = listOf(1, 6, 24, 0)

private val Context.dataStore by preferencesDataStore("settings")

class SettingsStore(private val context: Context) {

    private object Keys {
        val interval = intPreferencesKey("interval_seconds")
        val order = stringPreferencesKey("photo_order")
        val transition = stringPreferencesKey("transition")
        val transitionMillis = intPreferencesKey("transition_millis")
        val fitMode = stringPreferencesKey("fit_mode")
        val faceFocus = booleanPreferencesKey("face_focus")
        val fitFaceZoom = booleanPreferencesKey("fit_face_zoom")
        val zoomStrength = floatPreferencesKey("zoom_strength")
        val zoomPace = floatPreferencesKey("zoom_pace")
        val zoomWithoutFace = booleanPreferencesKey("zoom_without_face")
        val skipSimilar = booleanPreferencesKey("skip_similar")
        val pairByContent = booleanPreferencesKey("pair_by_content")
        val showWeather = booleanPreferencesKey("show_weather")
        val weatherLat = floatPreferencesKey("weather_lat")
        val weatherLon = floatPreferencesKey("weather_lon")
        val weatherPlace = stringPreferencesKey("weather_place")
        val yandexWeatherKey = stringPreferencesKey("yandex_weather_key")
        /** Прежняя настройка в часах — читается, если новой ещё нет. */
        val yandexRefreshHoursLegacy = intPreferencesKey("yandex_refresh_hours")
        val yandexRefreshMinutes = intPreferencesKey("yandex_refresh_minutes")
        val showWeatherCity = booleanPreferencesKey("show_weather_city")
        val showWind = booleanPreferencesKey("show_wind")
        val backdropSaturation = floatPreferencesKey("backdrop_saturation")
        val favorites = androidx.datastore.preferences.core.stringSetPreferencesKey("favorites")
        val showMode = stringPreferencesKey("show_mode")
        val artMet = booleanPreferencesKey("art_met")
        val artRusMuseum = booleanPreferencesKey("art_rusmuseum")
        val artTretyakov = booleanPreferencesKey("art_tretyakov")
        val artHermitage = booleanPreferencesKey("art_hermitage")
        val artCleveland = booleanPreferencesKey("art_cleveland")
        val showArtCaption = booleanPreferencesKey("show_art_caption")
        val artRussian = booleanPreferencesKey("art_russian")
        val minVideoSeconds = intPreferencesKey("min_video_seconds")
        val musicMode = stringPreferencesKey("music_mode")
        val musicSmbFolder = stringPreferencesKey("music_smb_folder")
        val musicDeviceFolder = stringPreferencesKey("music_device_folder")
        val musicStreamUrl = stringPreferencesKey("music_stream_url")
        val musicVolume = intPreferencesKey("music_volume")
        val showPrecipHint = booleanPreferencesKey("show_precip_hint")
        val recencyBias = floatPreferencesKey("recency_bias")
        val freshBoost = floatPreferencesKey("fresh_boost")
        val freshWindowDays = intPreferencesKey("fresh_window_days")
        val showClock = booleanPreferencesKey("show_clock")
        val showDate = booleanPreferencesKey("show_date")
        val showPhotoDate = booleanPreferencesKey("show_photo_date")
        val showLocation = booleanPreferencesKey("show_location")
        val showFileName = booleanPreferencesKey("show_file_name")
        val pairPortraits = booleanPreferencesKey("pair_portraits")
        val portraitFitWhole = booleanPreferencesKey("portrait_fit_whole")
        val keepScreenOn = booleanPreferencesKey("keep_screen_on")
        val repeatCooldownDays = intPreferencesKey("repeat_cooldown_days")
        val minMegapixels = floatPreferencesKey("min_megapixels")
        val minFileSizeKb = intPreferencesKey("min_file_size_kb")
        val skipJunkFolders = booleanPreferencesKey("skip_junk_folders")
        val skipPng = booleanPreferencesKey("skip_png")
        val maxAspectRatio = floatPreferencesKey("max_aspect_ratio")
        val yandexToken = stringPreferencesKey("yandex_token")
        val yandexFolder = stringPreferencesKey("yandex_folder")
        val smbHost = stringPreferencesKey("smb_host")
        val smbShare = stringPreferencesKey("smb_share")
        val smbUser = stringPreferencesKey("smb_user")
        val smbPassword = stringPreferencesKey("smb_password")
        val smbDomain = stringPreferencesKey("smb_domain")
        val smbFolder = stringPreferencesKey("smb_folder")
        val ncUrl = stringPreferencesKey("nc_url")
        val ncUser = stringPreferencesKey("nc_user")
        val ncPassword = stringPreferencesKey("nc_password")
        val ncFolder = stringPreferencesKey("nc_folder")
        val ncOriginals = booleanPreferencesKey("nc_originals")
        val localFolder = stringPreferencesKey("local_folder")
        val localFolderName = stringPreferencesKey("local_folder_name")
        val captionDelaySeconds = intPreferencesKey("caption_delay_seconds")
        /** До 2.1: общий размер надписей и размер погоды поверх него. Только читаются — см. [scaleOf]. */
        val textScale = floatPreferencesKey("text_scale")
        val clockScale = floatPreferencesKey("clock_scale")
        val dateScale = floatPreferencesKey("date_scale")
        val captionScale = floatPreferencesKey("caption_scale")
        val weatherSize = floatPreferencesKey("weather_size")
        val clockCorner = stringPreferencesKey("clock_corner")
        val captionCorner = stringPreferencesKey("caption_corner")
        val frameWidth = stringPreferencesKey("frame_width")
        val matWidth = stringPreferencesKey("mat_width")
        val wallMargin = stringPreferencesKey("wall_margin")
        val wallColor = stringPreferencesKey("wall_color")
        val wallPhoto = stringPreferencesKey("wall_photo")
        val pairFrame = stringPreferencesKey("pair_frame")
        val musicInScreensaver = booleanPreferencesKey("music_in_screensaver")
        val musicNight = booleanPreferencesKey("music_night")
        val musicNightFrom = intPreferencesKey("music_night_from")
        val musicNightTo = intPreferencesKey("music_night_to")
        val musicNightVolume = intPreferencesKey("music_night_volume")
        val settingsPin = stringPreferencesKey("settings_pin")
        val kioskLock = booleanPreferencesKey("kiosk_lock")
        val burnInShift = booleanPreferencesKey("burn_in_shift")
        val memoriesShare = intPreferencesKey("memories_share")
        val memoriesWindowDays = intPreferencesKey("memories_window_days")
        val screenSleep = booleanPreferencesKey("screen_sleep")
        /** До 2.2: рамка спит с … до …, целые часы. Читаются, пока не заданы промежутки показа. */
        val sleepFrom = intPreferencesKey("sleep_from")
        val sleepTo = intPreferencesKey("sleep_to")
        val showWeekday = stringPreferencesKey("show_weekday")
        val showWeekend = stringPreferencesKey("show_weekend")
        val weekendApart = booleanPreferencesKey("weekend_apart")
        val sleepClock = booleanPreferencesKey("sleep_clock")
        val framePhotos = stringPreferencesKey("frame_photos")
        val matPhotos = booleanPreferencesKey("mat_photos")
        val frameArt = stringPreferencesKey("frame_art")
        val matArt = booleanPreferencesKey("mat_art")
        val skipPoor = booleanPreferencesKey("skip_poor")
        val weatherCorner = stringPreferencesKey("weather_corner")
        val weatherShowSec = intPreferencesKey("weather_show_sec")
        val weatherEveryMin = intPreferencesKey("weather_every_min")
        val weatherCondition = booleanPreferencesKey("weather_condition")
        val weatherOneLine = booleanPreferencesKey("weather_one_line")
        val autostart = booleanPreferencesKey("autostart")
        val yandexOriginals = booleanPreferencesKey("yandex_originals")
        val showForecast = booleanPreferencesKey("show_forecast")
        val forecastDays = intPreferencesKey("forecast_days")
        val weatherScale = floatPreferencesKey("weather_scale")
        val textTint = stringPreferencesKey("text_tint")
        val indexEveryHours = intPreferencesKey("index_every_hours")
        val lastIndexNote = stringPreferencesKey("last_index_note")

        /** Служебное, в SlideshowSettings не входит: показ на это не реагирует. */
        val lastIndexAt = longPreferencesKey("last_index_at")
    }

    val settings: Flow<SlideshowSettings> = context.dataStore.data.map { p ->
        val defaults = SlideshowSettings()
        SlideshowSettings(
            intervalSeconds = p[Keys.interval] ?: defaults.intervalSeconds,
            order = p[Keys.order]?.let { runCatching { PhotoOrder.valueOf(it) }.getOrNull() }
                ?: defaults.order,
            transition = p[Keys.transition]?.let { runCatching { Transition.valueOf(it) }.getOrNull() }
                ?: defaults.transition,
            transitionMillis = p[Keys.transitionMillis] ?: defaults.transitionMillis,
            fitMode = p[Keys.fitMode]?.let { runCatching { FitMode.valueOf(it) }.getOrNull() }
                ?: defaults.fitMode,
            faceFocus = p[Keys.faceFocus] ?: defaults.faceFocus,
            fitFaceZoom = p[Keys.fitFaceZoom] ?: defaults.fitFaceZoom,
            zoomStrength = p[Keys.zoomStrength] ?: defaults.zoomStrength,
            zoomPace = p[Keys.zoomPace] ?: defaults.zoomPace,
            zoomWithoutFace = p[Keys.zoomWithoutFace] ?: defaults.zoomWithoutFace,
            skipSimilar = p[Keys.skipSimilar] ?: defaults.skipSimilar,
            pairByContent = p[Keys.pairByContent] ?: defaults.pairByContent,
            showWeather = p[Keys.showWeather] ?: defaults.showWeather,
            weatherLat = p[Keys.weatherLat] ?: defaults.weatherLat,
            weatherLon = p[Keys.weatherLon] ?: defaults.weatherLon,
            weatherPlace = p[Keys.weatherPlace] ?: defaults.weatherPlace,
            yandexWeatherKey = p[Keys.yandexWeatherKey] ?: defaults.yandexWeatherKey,
            yandexRefreshMinutes = p[Keys.yandexRefreshMinutes]
                ?: p[Keys.yandexRefreshHoursLegacy]?.times(60)
                ?: defaults.yandexRefreshMinutes,
            showWeatherCity = p[Keys.showWeatherCity] ?: defaults.showWeatherCity,
            showWind = p[Keys.showWind] ?: defaults.showWind,
            backdropSaturation = p[Keys.backdropSaturation] ?: defaults.backdropSaturation,
            favorites = p[Keys.favorites].orEmpty().mapNotNull { it.toLongOrNull() }.toSet(),
            showMode = p[Keys.showMode] ?: defaults.showMode,
            artMet = p[Keys.artMet] ?: defaults.artMet,
            artRusMuseum = p[Keys.artRusMuseum] ?: defaults.artRusMuseum,
            artTretyakov = p[Keys.artTretyakov] ?: defaults.artTretyakov,
            artHermitage = p[Keys.artHermitage] ?: defaults.artHermitage,
            artCleveland = p[Keys.artCleveland] ?: defaults.artCleveland,
            showArtCaption = p[Keys.showArtCaption] ?: defaults.showArtCaption,
            artRussian = p[Keys.artRussian] ?: defaults.artRussian,
            minVideoSeconds = p[Keys.minVideoSeconds] ?: defaults.minVideoSeconds,
            musicMode = p[Keys.musicMode] ?: defaults.musicMode,
            musicSmbFolder = p[Keys.musicSmbFolder] ?: defaults.musicSmbFolder,
            musicDeviceFolder = p[Keys.musicDeviceFolder] ?: defaults.musicDeviceFolder,
            musicStreamUrl = p[Keys.musicStreamUrl] ?: defaults.musicStreamUrl,
            musicVolume = p[Keys.musicVolume] ?: defaults.musicVolume,
            showPrecipHint = p[Keys.showPrecipHint] ?: defaults.showPrecipHint,
            recencyBias = p[Keys.recencyBias] ?: defaults.recencyBias,
            freshBoost = p[Keys.freshBoost] ?: defaults.freshBoost,
            freshWindowDays = p[Keys.freshWindowDays] ?: defaults.freshWindowDays,
            showClock = p[Keys.showClock] ?: defaults.showClock,
            showDate = p[Keys.showDate] ?: defaults.showDate,
            showPhotoDate = p[Keys.showPhotoDate] ?: defaults.showPhotoDate,
            showLocation = p[Keys.showLocation] ?: defaults.showLocation,
            showFileName = p[Keys.showFileName] ?: defaults.showFileName,
            pairPortraits = p[Keys.pairPortraits] ?: defaults.pairPortraits,
            portraitFitWhole = p[Keys.portraitFitWhole] ?: defaults.portraitFitWhole,
            keepScreenOn = p[Keys.keepScreenOn] ?: defaults.keepScreenOn,
            repeatCooldownDays = p[Keys.repeatCooldownDays] ?: defaults.repeatCooldownDays,
            minMegapixels = p[Keys.minMegapixels] ?: defaults.minMegapixels,
            minFileSizeKb = p[Keys.minFileSizeKb] ?: defaults.minFileSizeKb,
            skipJunkFolders = p[Keys.skipJunkFolders] ?: defaults.skipJunkFolders,
            skipPng = p[Keys.skipPng] ?: defaults.skipPng,
            maxAspectRatio = p[Keys.maxAspectRatio] ?: defaults.maxAspectRatio,
            yandexToken = p[Keys.yandexToken],
            yandexFolder = p[Keys.yandexFolder] ?: defaults.yandexFolder,
            smbHost = p[Keys.smbHost] ?: defaults.smbHost,
            smbShare = p[Keys.smbShare] ?: defaults.smbShare,
            smbUser = p[Keys.smbUser] ?: defaults.smbUser,
            smbPassword = p[Keys.smbPassword] ?: defaults.smbPassword,
            smbDomain = p[Keys.smbDomain] ?: defaults.smbDomain,
            smbFolder = p[Keys.smbFolder] ?: defaults.smbFolder,
            ncUrl = p[Keys.ncUrl] ?: defaults.ncUrl,
            ncUser = p[Keys.ncUser] ?: defaults.ncUser,
            ncPassword = p[Keys.ncPassword] ?: defaults.ncPassword,
            ncFolder = p[Keys.ncFolder] ?: defaults.ncFolder,
            ncOriginals = p[Keys.ncOriginals] ?: defaults.ncOriginals,
            localFolder = p[Keys.localFolder] ?: defaults.localFolder,
            localFolderName = p[Keys.localFolderName] ?: defaults.localFolderName,
            captionDelaySeconds = p[Keys.captionDelaySeconds] ?: defaults.captionDelaySeconds,
            clockScale = scaleOf(p[Keys.clockScale], p[Keys.textScale]),
            dateScale = scaleOf(p[Keys.dateScale], p[Keys.textScale]),
            captionScale = scaleOf(p[Keys.captionScale], p[Keys.textScale]),
            clockCorner = enumOr(p[Keys.clockCorner], defaults.clockCorner),
            captionCorner = enumOr(p[Keys.captionCorner], defaults.captionCorner),
            frameWidth = enumOr(p[Keys.frameWidth], defaults.frameWidth),
            matWidth = enumOr(p[Keys.matWidth], defaults.matWidth),
            wallMargin = enumOr(p[Keys.wallMargin], defaults.wallMargin),
            // «Своё фото» могло прийти с настройками другой рамки, а самого фото здесь нет
            wallColor = enumOr(p[Keys.wallColor], defaults.wallColor)
                .takeIf { it != WallColor.PHOTO || !p[Keys.wallPhoto].isNullOrBlank() } ?: defaults.wallColor,
            wallPhoto = p[Keys.wallPhoto] ?: defaults.wallPhoto,
            pairFrame = enumOr(p[Keys.pairFrame], defaults.pairFrame),
            musicInScreensaver = p[Keys.musicInScreensaver] ?: defaults.musicInScreensaver,
            musicNight = p[Keys.musicNight] ?: defaults.musicNight,
            musicNightFrom = p[Keys.musicNightFrom] ?: defaults.musicNightFrom,
            musicNightTo = p[Keys.musicNightTo] ?: defaults.musicNightTo,
            musicNightVolume = p[Keys.musicNightVolume] ?: defaults.musicNightVolume,
            settingsPin = p[Keys.settingsPin] ?: defaults.settingsPin,
            kioskLock = p[Keys.kioskLock] ?: defaults.kioskLock,
            burnInShift = p[Keys.burnInShift] ?: defaults.burnInShift,
            memoriesShare = p[Keys.memoriesShare] ?: defaults.memoriesShare,
            memoriesWindowDays = p[Keys.memoriesWindowDays] ?: defaults.memoriesWindowDays,
            screenSleep = p[Keys.screenSleep] ?: defaults.screenSleep,
            showWeekday = weekdaySpans(p),
            showWeekend = parseSpans(p[Keys.showWeekend]) ?: weekdaySpans(p),
            weekendApart = p[Keys.weekendApart] ?: defaults.weekendApart,
            sleepClock = p[Keys.sleepClock] ?: defaults.sleepClock,
            framePhotos = p[Keys.framePhotos]?.let { runCatching { FrameStyle.valueOf(it) }.getOrNull() } ?: defaults.framePhotos,
            matPhotos = p[Keys.matPhotos] ?: defaults.matPhotos,
            frameArt = p[Keys.frameArt]?.let { runCatching { FrameStyle.valueOf(it) }.getOrNull() } ?: defaults.frameArt,
            matArt = p[Keys.matArt] ?: defaults.matArt,
            skipPoor = p[Keys.skipPoor] ?: defaults.skipPoor,
            weatherCorner = p[Keys.weatherCorner]?.let { runCatching { WeatherCorner.valueOf(it) }.getOrNull() } ?: defaults.weatherCorner,
            weatherShowSec = p[Keys.weatherShowSec] ?: defaults.weatherShowSec,
            weatherEveryMin = p[Keys.weatherEveryMin] ?: defaults.weatherEveryMin,
            weatherCondition = p[Keys.weatherCondition] ?: defaults.weatherCondition,
            weatherOneLine = p[Keys.weatherOneLine] ?: defaults.weatherOneLine,
            autostart = p[Keys.autostart] ?: defaults.autostart,
            yandexOriginals = p[Keys.yandexOriginals] ?: defaults.yandexOriginals,
            showForecast = p[Keys.showForecast] ?: defaults.showForecast,
            forecastDays = p[Keys.forecastDays] ?: defaults.forecastDays,
            weatherScale = scaleOf(p[Keys.weatherSize], p[Keys.textScale], p[Keys.weatherScale]),
            textTint = p[Keys.textTint]?.let { runCatching { TextTint.valueOf(it) }.getOrNull() } ?: defaults.textTint,
            indexEveryHours = p[Keys.indexEveryHours] ?: defaults.indexEveryHours
        )
    }

    suspend fun setInterval(seconds: Int) = edit { it[Keys.interval] = seconds }
    suspend fun setOrder(order: PhotoOrder) = edit { it[Keys.order] = order.name }
    suspend fun setTransition(t: Transition) = edit { it[Keys.transition] = t.name }
    suspend fun setTransitionMillis(ms: Int) = edit { it[Keys.transitionMillis] = ms }
    suspend fun setFitMode(mode: FitMode) = edit { it[Keys.fitMode] = mode.name }
    suspend fun setFaceFocus(v: Boolean) = edit { it[Keys.faceFocus] = v }
    suspend fun setFitFaceZoom(v: Boolean) = edit { it[Keys.fitFaceZoom] = v }
    suspend fun setZoomStrength(v: Float) = edit { it[Keys.zoomStrength] = v }
    suspend fun setZoomPace(v: Float) = edit { it[Keys.zoomPace] = v }
    suspend fun setZoomWithoutFace(v: Boolean) = edit { it[Keys.zoomWithoutFace] = v }
    suspend fun setSkipSimilar(v: Boolean) = edit { it[Keys.skipSimilar] = v }
    suspend fun setPairByContent(v: Boolean) = edit { it[Keys.pairByContent] = v }
    suspend fun setShowWeather(v: Boolean) = edit { it[Keys.showWeather] = v }

    suspend fun setYandexWeatherKey(v: String) = edit { it[Keys.yandexWeatherKey] = v.trim() }
    suspend fun setYandexRefreshMinutes(v: Int) =
        edit { it[Keys.yandexRefreshMinutes] = v.coerceIn(YANDEX_REFRESH_MIN, YANDEX_REFRESH_MAX) }
    suspend fun setShowWeatherCity(v: Boolean) = edit { it[Keys.showWeatherCity] = v }
    suspend fun setShowWind(v: Boolean) = edit { it[Keys.showWind] = v }
    suspend fun setBackdropSaturation(v: Float) = edit { it[Keys.backdropSaturation] = v.coerceIn(0f, 1.5f) }
    suspend fun toggleFavorite(id: Long) = edit { prefs ->
        val saved = prefs[Keys.favorites].orEmpty()
        val key = id.toString()
        prefs[Keys.favorites] = if (key in saved) saved - key else saved + key
    }

    suspend fun setShowMode(v: String) = edit { it[Keys.showMode] = v }
    suspend fun setArtMet(v: Boolean) = edit { it[Keys.artMet] = v }
    suspend fun setArtMuseum(id: String, v: Boolean) = edit {
        when (id) {
            "rusmuseum" -> it[Keys.artRusMuseum] = v
            "tretyakov" -> it[Keys.artTretyakov] = v
            "hermitage" -> it[Keys.artHermitage] = v
            "met" -> it[Keys.artMet] = v
            "cleveland" -> it[Keys.artCleveland] = v
        }
    }
    suspend fun setArtCleveland(v: Boolean) = edit { it[Keys.artCleveland] = v }
    suspend fun setShowArtCaption(v: Boolean) = edit { it[Keys.showArtCaption] = v }
    suspend fun setArtRussian(v: Boolean) = edit { it[Keys.artRussian] = v }
    suspend fun setMinVideoSeconds(v: Int) = edit { it[Keys.minVideoSeconds] = v.coerceIn(0, 60) }
    suspend fun setMusicMode(v: String) = edit { it[Keys.musicMode] = v }
    suspend fun setMusicSmbFolder(v: String) = edit { it[Keys.musicSmbFolder] = v }
    suspend fun setMusicDeviceFolder(v: String) = edit { it[Keys.musicDeviceFolder] = v }
    suspend fun setMusicStreamUrl(v: String) = edit { it[Keys.musicStreamUrl] = v.trim() }
    suspend fun setMusicVolume(v: Int) = edit { it[Keys.musicVolume] = v.coerceIn(0, 100) }
    suspend fun setShowPrecipHint(v: Boolean) = edit { it[Keys.showPrecipHint] = v }

    suspend fun setWeatherPlace(name: String, lat: Float, lon: Float) = edit {
        it[Keys.weatherPlace] = name
        it[Keys.weatherLat] = lat
        it[Keys.weatherLon] = lon
    }
    suspend fun setRecencyBias(value: Float) = edit { it[Keys.recencyBias] = value }
    suspend fun setFreshBoost(value: Float) = edit { it[Keys.freshBoost] = value }
    suspend fun setFreshWindowDays(days: Int) = edit { it[Keys.freshWindowDays] = days }
    suspend fun setShowClock(v: Boolean) = edit { it[Keys.showClock] = v }
    suspend fun setShowDate(v: Boolean) = edit { it[Keys.showDate] = v }
    suspend fun setShowPhotoDate(v: Boolean) = edit { it[Keys.showPhotoDate] = v }
    suspend fun setShowLocation(v: Boolean) = edit { it[Keys.showLocation] = v }
    suspend fun setShowFileName(v: Boolean) = edit { it[Keys.showFileName] = v }
    suspend fun setPairPortraits(v: Boolean) = edit { it[Keys.pairPortraits] = v }
    suspend fun setPortraitFitWhole(v: Boolean) = edit { it[Keys.portraitFitWhole] = v }
    suspend fun setKeepScreenOn(v: Boolean) = edit { it[Keys.keepScreenOn] = v }
    suspend fun setRepeatCooldownDays(days: Int) = edit { it[Keys.repeatCooldownDays] = days }
    suspend fun setMinMegapixels(v: Float) = edit { it[Keys.minMegapixels] = v }
    suspend fun setMinFileSizeKb(v: Int) = edit { it[Keys.minFileSizeKb] = v }
    suspend fun setSkipJunkFolders(v: Boolean) = edit { it[Keys.skipJunkFolders] = v }
    suspend fun setSkipPng(v: Boolean) = edit { it[Keys.skipPng] = v }
    suspend fun setMaxAspectRatio(v: Float) = edit { it[Keys.maxAspectRatio] = v }
    suspend fun setYandexToken(token: String?) = edit {
        if (token.isNullOrBlank()) it.remove(Keys.yandexToken) else it[Keys.yandexToken] = token
    }
    suspend fun setYandexFolder(path: String) = edit { it[Keys.yandexFolder] = path }

    suspend fun setSmbFolder(path: String) = edit { it[Keys.smbFolder] = path }

    suspend fun setNc(url: String, user: String, password: String) = edit {
        it[Keys.ncUrl] = url.trim()
        it[Keys.ncUser] = user.trim()
        it[Keys.ncPassword] = password
    }
    suspend fun setNcFolder(path: String) = edit { it[Keys.ncFolder] = path }
    suspend fun setNcOriginals(v: Boolean) = edit { it[Keys.ncOriginals] = v }

    suspend fun setLocalFolder(id: String, name: String) = edit {
        it[Keys.localFolder] = id
        it[Keys.localFolderName] = name
    }
    suspend fun setCaptionDelaySeconds(v: Int) = edit { it[Keys.captionDelaySeconds] = v.coerceIn(0, 120) }
    suspend fun setClockScale(v: Float) = edit { it[Keys.clockScale] = v.coerceIn(TEXT_SCALE_MIN, CLOCK_SCALE_MAX) }
    suspend fun setDateScale(v: Float) = edit { it[Keys.dateScale] = v.coerceIn(TEXT_SCALE_MIN, TEXT_SCALE_MAX) }
    suspend fun setCaptionScale(v: Float) = edit { it[Keys.captionScale] = v.coerceIn(TEXT_SCALE_MIN, TEXT_SCALE_MAX) }
    suspend fun setClockCorner(v: ScreenCorner) = edit { it[Keys.clockCorner] = v.name }
    suspend fun setCaptionCorner(v: ScreenCorner) = edit { it[Keys.captionCorner] = v.name }
    suspend fun setFrameWidth(v: FrameWidth) = edit { it[Keys.frameWidth] = v.name }
    suspend fun setMatWidth(v: FrameWidth) = edit { it[Keys.matWidth] = v.name }
    suspend fun setWallPhoto(file: String) = edit {
        it[Keys.wallPhoto] = file
        it[Keys.wallColor] = WallColor.PHOTO.name
    }
    suspend fun setWallMargin(v: WallMargin) = edit { it[Keys.wallMargin] = v.name }
    suspend fun setWallColor(v: WallColor) = edit { it[Keys.wallColor] = v.name }
    suspend fun setPairFrame(v: PairFrame) = edit { it[Keys.pairFrame] = v.name }
    suspend fun setMusicInScreensaver(v: Boolean) = edit { it[Keys.musicInScreensaver] = v }
    suspend fun setMusicNight(v: Boolean) = edit { it[Keys.musicNight] = v }
    suspend fun setMusicNightFrom(h: Int) = edit { it[Keys.musicNightFrom] = h.mod(24) }
    suspend fun setMusicNightTo(h: Int) = edit { it[Keys.musicNightTo] = h.mod(24) }
    suspend fun setMusicNightVolume(v: Int) = edit { it[Keys.musicNightVolume] = v.coerceIn(0, 100) }
    suspend fun setSettingsPin(v: String) = edit { it[Keys.settingsPin] = v.filter { c -> c.isDigit() }.take(8) }
    suspend fun setAutostart(v: Boolean) = edit { it[Keys.autostart] = v }
    suspend fun setKioskLock(v: Boolean) = edit { it[Keys.kioskLock] = v }
    suspend fun setBurnInShift(v: Boolean) = edit { it[Keys.burnInShift] = v }
    suspend fun setMemoriesShare(v: Int) = edit { it[Keys.memoriesShare] = v.coerceIn(0, 50) }
    suspend fun setMemoriesWindowDays(v: Int) = edit { it[Keys.memoriesWindowDays] = v.coerceIn(0, 14) }
    suspend fun setScreenSleep(v: Boolean) = edit { it[Keys.screenSleep] = v }
    suspend fun setShowWeekday(v: List<ShowSpan>) = edit { it[Keys.showWeekday] = v.encodeSpans() }
    suspend fun setShowWeekend(v: List<ShowSpan>) = edit { it[Keys.showWeekend] = v.encodeSpans() }
    suspend fun setWeekendApart(v: Boolean) = edit {
        // выходные начинают с того же расписания, что и будни, и дальше живут сами
        if (v && parseSpans(it[Keys.showWeekend]) == null) it[Keys.showWeekend] = weekdaySpans(it).encodeSpans()
        it[Keys.weekendApart] = v
    }

    /** 2.2: промежутки показа; из прежней версии — обратная сторона часов сна. */
    private fun weekdaySpans(p: Preferences): List<ShowSpan> = parseSpans(p[Keys.showWeekday])
        ?: listOf(ShowSpan((p[Keys.sleepTo] ?: 7).mod(24) * 60, (p[Keys.sleepFrom] ?: 23).mod(24) * 60))
    suspend fun setSleepClock(v: Boolean) = edit { it[Keys.sleepClock] = v }
    suspend fun setFramePhotos(v: FrameStyle) = edit { it[Keys.framePhotos] = v.name }
    suspend fun setMatPhotos(v: Boolean) = edit { it[Keys.matPhotos] = v }
    suspend fun setFrameArt(v: FrameStyle) = edit { it[Keys.frameArt] = v.name }
    suspend fun setMatArt(v: Boolean) = edit { it[Keys.matArt] = v }
    suspend fun setSkipPoor(v: Boolean) = edit { it[Keys.skipPoor] = v }
    suspend fun setWeatherCorner(v: WeatherCorner) = edit { it[Keys.weatherCorner] = v.name }
    suspend fun setWeatherShowSec(v: Int) = edit { it[Keys.weatherShowSec] = v.coerceIn(0, 120) }
    suspend fun setWeatherEveryMin(v: Int) = edit { it[Keys.weatherEveryMin] = v.coerceIn(1, 30) }
    suspend fun setWeatherCondition(v: Boolean) = edit { it[Keys.weatherCondition] = v }
    suspend fun setWeatherOneLine(v: Boolean) = edit { it[Keys.weatherOneLine] = v }
    suspend fun setYandexOriginals(v: Boolean) = edit { it[Keys.yandexOriginals] = v }
    suspend fun setShowForecast(v: Boolean) = edit { it[Keys.showForecast] = v }
    suspend fun setForecastDays(v: Int) = edit { it[Keys.forecastDays] = v.coerceIn(1, FORECAST_DAYS_MAX) }
    suspend fun setTextTint(v: TextTint) = edit { it[Keys.textTint] = v.name }
    suspend fun setIndexEveryHours(v: Int) = edit { it[Keys.indexEveryHours] = v.coerceIn(0, 24) }
    suspend fun setWeatherScale(v: Float) = edit { it[Keys.weatherSize] = v.coerceIn(TEXT_SCALE_MIN, TEXT_SCALE_MAX) }

    suspend fun setSmb(host: String, share: String, user: String, password: String, folder: String) =
        edit {
            it[Keys.smbHost] = host.trim()
            it[Keys.smbShare] = share.trim()
            it[Keys.smbUser] = user.trim()
            it[Keys.smbPassword] = password
            it[Keys.smbFolder] = folder.trim()
        }

    /** Когда индекс обновлялся в последний раз — чтобы не обходить источники при каждом запуске. */
    suspend fun lastIndexAt(): Long = context.dataStore.data.first()[Keys.lastIndexAt] ?: 0L
    suspend fun setLastIndexAt(at: Long) = edit { it[Keys.lastIndexAt] = at }

    /** 1.4: когда и с каким итогом список обновлялся последний раз — для строки в настройках. */
    val lastIndex: Flow<Pair<Long, String?>> = context.dataStore.data.map { (it[Keys.lastIndexAt] ?: 0L) to it[Keys.lastIndexNote] }
    suspend fun setLastIndex(at: Long, note: String) = edit { it[Keys.lastIndexAt] = at; it[Keys.lastIndexNote] = note }

    /**
     * Корень, по которому источник обходился в последний раз целиком.
     * Когда пользователь выбирает другую папку, старые записи исчезают
     * из обхода тысячами — и защита от массового удаления в Indexer
     * приняла бы это за сбой. Сравнение с сохранённым корнем позволяет
     * отличить смену папки от отвалившегося хранилища.
     */
    suspend fun indexedRoot(sourceId: String): String? =
        context.dataStore.data.first()[stringPreferencesKey("indexed_root_$sourceId")]

    suspend fun setIndexedRoot(sourceId: String, root: String) =
        edit { it[stringPreferencesKey("indexed_root_$sourceId")] = root }

    // ---------- Перенос настроек ----------

    suspend fun exportJson(): String {
        val p = context.dataStore.data.first()
        val arr = kotlinx.serialization.json.buildJsonArray {
            for ((key, value) in p.asMap()) {
                val type = when (value) {
                    is Boolean -> "bool"
                    is Int -> "int"
                    is Long -> "long"
                    is Float -> "float"
                    is Double -> "double"
                    is String -> "string"
                    else -> continue
                }
                if (!PortableSettings.accepts(key.name, type)) continue
                add(kotlinx.serialization.json.buildJsonObject {
                    put("k", kotlinx.serialization.json.JsonPrimitive(key.name))
                    put("t", kotlinx.serialization.json.JsonPrimitive(type))
                    put("v", kotlinx.serialization.json.JsonPrimitive(value.toString()))
                })
            }
        }
        val root = kotlinx.serialization.json.buildJsonObject {
            put("app", kotlinx.serialization.json.JsonPrimitive("FotoFrame"))
            put("format", kotlinx.serialization.json.JsonPrimitive(1))
            put("savedAt", kotlinx.serialization.json.JsonPrimitive(System.currentTimeMillis()))
            put("settings", arr)
        }
        return root.toString()
    }

    /**
     * Настройки из JSON от [exportJson]. Служебные отметки обходов не
     * переносятся: у каждого устройства свой индекс. Возвращает число
     * применённых настроек; бросает исключение, если это не наш файл.
     */
    suspend fun importJson(json: String): Int {
        val root = kotlinx.serialization.json.Json.parseToJsonElement(json)
            as? kotlinx.serialization.json.JsonObject ?: throw IllegalArgumentException("не JSON-объект")
        if ((root["app"] as? kotlinx.serialization.json.JsonPrimitive)?.content != "FotoFrame") {
            throw IllegalArgumentException("это не файл настроек FotoFrame")
        }
        val arr = root["settings"] as? kotlinx.serialization.json.JsonArray
            ?: throw IllegalArgumentException("в файле нет настроек")

        val names = arr.mapNotNull { ((it as? kotlinx.serialization.json.JsonObject)?.get("k") as? kotlinx.serialization.json.JsonPrimitive)?.content }
        var applied = 0
        context.dataStore.edit { prefs ->
            // 2.1: размеры надписей берутся из файла целиком. Иначе файл прежней версии (один размер на всё)
            // ничего бы не менял там, где размеры уже заданы по отдельности.
            val sizes = listOf(Keys.textScale, Keys.weatherScale, Keys.clockScale, Keys.dateScale, Keys.captionScale, Keys.weatherSize)
            if (sizes.any { it.name in names }) sizes.forEach { prefs.remove(it) }
            // 2.2: расписание — тоже целиком: в файле прежней версии только часы сна
            val times = listOf(Keys.showWeekday, Keys.showWeekend, Keys.weekendApart)
            if ((times + Keys.sleepFrom + Keys.sleepTo).any { it.name in names }) times.forEach { prefs.remove(it) }
            for (el in arr) {
                val o = el as? kotlinx.serialization.json.JsonObject ?: continue
                fun s(k: String) = (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.content
                val name = s("k") ?: continue
                val v = s("v") ?: continue
                if (!PortableSettings.accepts(name, s("t"))) continue
                when (s("t")) {
                    "bool" -> prefs[booleanPreferencesKey(name)] = v.toBoolean()
                    "int" -> prefs[intPreferencesKey(name)] = v.toIntOrNull() ?: continue
                    "long" -> prefs[androidx.datastore.preferences.core.longPreferencesKey(name)] = v.toLongOrNull() ?: continue
                    "float" -> prefs[floatPreferencesKey(name)] = v.toFloatOrNull()?.takeIf { it.isFinite() } ?: continue
                    "double" -> prefs[androidx.datastore.preferences.core.doublePreferencesKey(name)] = v.toDoubleOrNull() ?: continue
                    "string" -> prefs[stringPreferencesKey(name)] = v
                    else -> continue
                }
                applied++
            }
        }
        return applied
    }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.dataStore.edit(block)
    }
}

/** Границы интервала опроса Яндекс Погоды, минуты. */
const val YANDEX_REFRESH_MIN = 30
const val YANDEX_REFRESH_MAX = 360
const val YANDEX_REFRESH_STEP = 30

/** Границы размера надписей. Часы можно сделать намного крупнее остального. */
const val TEXT_SCALE_MIN = 0.5f
const val TEXT_SCALE_MAX = 2f
const val CLOCK_SCALE_MAX = 4f

/**
 * 2.1: размер надписи. Свой ещё не задан — действует тот, что стоял до обновления: общий, а у погоды
 * общий, умноженный на её собственный ([oldOwn]).
 */
internal fun scaleOf(own: Float?, oldCommon: Float?, oldOwn: Float? = null): Float =
    own ?: ((oldCommon ?: 1f) * (oldOwn ?: 1f))

private inline fun <reified T : Enum<T>> enumOr(name: String?, default: T): T =
    enumValues<T>().firstOrNull { it.name == name } ?: default

/** 2.1: угол, в котором погода стоит на самом деле: «вместе с часами» — там же, где они. */
fun SlideshowSettings.weatherAt(): ScreenCorner = when (weatherCorner) {
    WeatherCorner.WITH_CLOCK -> clockCorner
    WeatherCorner.TOP_LEFT -> ScreenCorner.TOP_LEFT
    WeatherCorner.TOP_RIGHT -> ScreenCorner.TOP_RIGHT
    WeatherCorner.BOTTOM_LEFT -> ScreenCorner.BOTTOM_LEFT
    WeatherCorner.BOTTOM_RIGHT -> ScreenCorner.BOTTOM_RIGHT
}

/** Прогноз дальше пяти дней на рамке не нужен, да и точность падает. */
const val FORECAST_DAYS_MAX = 5

/**
 * Громкость музыки сейчас, с учётом ночного режима. Окно может переходить
 * через полночь: с 23 до 7 — это и 23:30, и 03:00.
 */
fun SlideshowSettings.musicVolumeAt(hour: Int): Int {
    if (!musicNight || musicNightFrom == musicNightTo) return musicVolume
    val night = if (musicNightFrom < musicNightTo) hour in musicNightFrom until musicNightTo
    else hour >= musicNightFrom || hour < musicNightTo
    return if (night) musicNightVolume else musicVolume
}

/** Включённые в режиме картин музеи — по идентификаторам источников. */
fun SlideshowSettings.enabledMuseums(): Set<String> = buildSet {
    if (artRusMuseum) add("rusmuseum")
    if (artTretyakov) add("tretyakov")
    if (artHermitage) add("hermitage")
    if (artMet) add("met")
    if (artCleveland) add("cleveland")
}

/** 1.5: Диск на Nextcloud настроен — есть адрес, имя и пароль приложения. */
fun SlideshowSettings.ncConfigured(): Boolean =
    ncUrl.isNotBlank() && ncUser.isNotBlank() && ncPassword.isNotBlank()
