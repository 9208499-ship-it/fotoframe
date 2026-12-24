package com.fotoframe.ui

import androidx.compose.foundation.background
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fotoframe.data.db.Photo
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.fotoframe.engine.City
import com.fotoframe.data.prefs.FitMode
import com.fotoframe.data.prefs.label
import com.fotoframe.data.prefs.YANDEX_REFRESH_STEP
import com.fotoframe.data.prefs.YANDEX_REFRESH_MAX
import com.fotoframe.data.prefs.YANDEX_REFRESH_MIN
import com.fotoframe.data.prefs.PhotoOrder
import com.fotoframe.data.prefs.SettingsStore
import com.fotoframe.data.prefs.SlideshowSettings
import com.fotoframe.data.prefs.Transition
import com.fotoframe.engine.PhotoPicker
import kotlin.math.roundToInt

private enum class Tab(val title: String) {
    SOURCES("Источники"), SHOW("Показ"), FILTER("Отбор"), STYLE("Оформление"),
    AUDIO("Музыка"), SCREEN("Экран и погода"), SERVICE("Сервис")
}

@Composable
fun SettingsScreen(
    settings: SlideshowSettings,
    totalPhotos: Int,
    statusMessage: String?,
    onIntervalChange: (Int) -> Unit,
    onOrderChange: (PhotoOrder) -> Unit,
    onTransitionChange: (Transition) -> Unit,
    onTransitionMillisChange: (Int) -> Unit,
    onFitModeChange: (FitMode) -> Unit,
    onFaceFocusChange: (Boolean) -> Unit,
    onFitFaceZoomChange: (Boolean) -> Unit,
    onZoomStrengthChange: (Float) -> Unit,
    onZoomPaceChange: (Float) -> Unit,
    onZoomWithoutFaceChange: (Boolean) -> Unit,
    onSkipSimilarChange: (Boolean) -> Unit,
    onPairByContentChange: (Boolean) -> Unit,
    onShowWeatherChange: (Boolean) -> Unit,
    cities: List<City> = emptyList(),
    onCitySearch: (String) -> Unit = {},
    onCityPick: (City) -> Unit = {},
    onDetectCity: () -> Unit = {},
    onYandexWeatherKeyChange: (String) -> Unit = {},
    onYandexRefreshChange: (Int) -> Unit = {},
    onShowWeatherCityChange: (Boolean) -> Unit = {},
    onShowWindChange: (Boolean) -> Unit = {},
    onShowPrecipHintChange: (Boolean) -> Unit = {},
    onBackdropSaturationChange: (Float) -> Unit = {},
    onShowModeChange: (String) -> Unit = {},
    onArtMetChange: (Boolean) -> Unit = {},
    onArtMuseumChange: (String, Boolean) -> Unit = { _, _ -> },
    onArtClevelandChange: (Boolean) -> Unit = {},
    onShowArtCaptionChange: (Boolean) -> Unit = {},
    onArtRussianChange: (Boolean) -> Unit = {},
    onMinVideoSecondsChange: (Int) -> Unit = {},
    onExportSettings: (toStorage: Boolean) -> Unit = {},
    onImportSettings: (fromStorage: Boolean) -> Unit = {},
    onMusicModeChange: (String) -> Unit = {},
    onMusicBrowse: () -> Unit = {},
    onMusicStreamUrlChange: (String) -> Unit = {},
    onMusicVolumeChange: (Int) -> Unit = {},
    nowPlaying: String? = null,
    musicFolders: List<String> = emptyList(),
    onMusicFoldersLoad: () -> Unit = {},
    onMusicDeviceFolderChange: (String) -> Unit = {},
    /** Кто сейчас отдаёт погоду — для проверки ключа. */
    weatherSource: String? = null,
    onPortraitFitWholeChange: (Boolean) -> Unit,
    onPairPortraitsChange: (Boolean) -> Unit,
    onRecencyBiasChange: (Float) -> Unit,
    onFreshBoostChange: (Float) -> Unit,
    onFreshWindowChange: (Int) -> Unit,
    onRepeatCooldownChange: (Int) -> Unit,
    onMinMegapixelsChange: (Float) -> Unit,
    onMinFileSizeChange: (Int) -> Unit,
    onSkipJunkFoldersChange: (Boolean) -> Unit,
    onSkipPngChange: (Boolean) -> Unit,
    onMaxAspectChange: (Float) -> Unit,
    onShowClockChange: (Boolean) -> Unit,
    onShowDateChange: (Boolean) -> Unit,
    onShowPhotoDateChange: (Boolean) -> Unit,
    onShowLocationChange: (Boolean) -> Unit,
    onShowFileNameChange: (Boolean) -> Unit = {},
    onKeepScreenOnChange: (Boolean) -> Unit,
    onYandexTokenChange: (String) -> Unit,
    /** Сохранить токен и, дождавшись записи, открыть обзор папок. */
    onYandexConnect: (String) -> Unit,
    onSmbChange: (host: String, share: String, user: String, password: String, folder: String) -> Unit,
    /** Сохранить доступ и, дождавшись записи, открыть обзор папок. */
    onSmbConnect: (host: String, share: String, user: String, password: String) -> Unit,
    /** 1.5: Диск (Nextcloud) — сохранить вход; с [browse] = true — затем открыть обзор папок. */
    onNcSave: (url: String, user: String, password: String, browse: Boolean) -> Unit = { _, _, _, _ -> },
    onReindex: () -> Unit,
    onReindexForce: () -> Unit,
    hiddenPhotos: List<Photo> = emptyList(),
    onUnhide: (Long) -> Unit = {},
    onUnhideAll: () -> Unit = {},
    onDeleteHidden: () -> Unit = {},
    /** Сколько записей от каждого источника в индексе. */
    sourceCounts: Map<String, Int> = emptyMap(),
    onRemoveSource: (String) -> Unit = {},
    onDiagnostics: () -> Unit,
    onClose: () -> Unit,
    /** Записать настройку. Для новых настроек — вместо отдельного обработчика на каждую. */
    onEdit: (suspend SettingsStore.() -> Unit) -> Unit = {},
    /** Открыть выбор папки на устройстве или флешке. */
    onBrowseLocal: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var tab by remember { mutableStateOf(if (totalPhotos == 0) Tab.SOURCES else Tab.SHOW) }
    var source by remember { mutableStateOf("local") }
    var firstFocusPending by remember { mutableStateOf(totalPhotos == 0) }
    val compact = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 600
    val initialFocus = remember { FocusRequester() }

    Column(
        modifier.fillMaxSize().background(Color(0xFF101214))
            .padding(horizontal = if (compact) 12.dp else 32.dp, vertical = if (compact) 8.dp else 18.dp)
    ) {
        StatusPanel(statusMessage)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(key = "header") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (totalPhotos == 0) "С чего начать" else "Фоторамка", fontSize = 26.sp, color = Color.White)
                        Text("Доступно кадров · $totalPhotos", fontSize = 16.sp, color = Color(0xFFB8C5D7))
                    }
                    FrameButton(onClick = onClose) { Text("К показу") }
                }
            }
            item(key = "tabs") {
                FlowButtons {
                    Tab.entries.forEach { page ->
                        ModeTab(page.title, tab == page, if (page == Tab.SOURCES) Modifier.focusRequester(initialFocus) else Modifier) {
                            tab = page
                        }
                    }
                }
                LaunchedEffect(Unit) {
                    if (firstFocusPending) {
                        initialFocus.requestFocus()
                        firstFocusPending = false
                    }
                }
            }
            when (tab) {
                Tab.SOURCES -> {
                    item(key = "sources") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Где ваши снимки?", fontSize = 22.sp, color = Color.White)
                            FlowButtons {
                                listOf("local" to "Устройство и флешка", "yandex" to "Яндекс.Диск",
                                    "smb" to "Сетевая папка", "nc" to "Nextcloud").forEach { (id, label) ->
                                    ModeTab(label, source == id) { source = id }
                                }
                            }
                            if (totalPhotos == 0) {
                                FrameButton(onClick = { onShowModeChange("art"); onClose() }) {
                                    Text("Показать картины музеев через интернет")
                                }
                            }
                        }
                    }
                    when (source) {
                        "local" ->
                            item(key = "local") {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    SectionTitle("Устройство и флешка")

                                    RowCard {
                                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Text(
                                                "Папка: " + settings.localFolderName.ifBlank { "все снимки устройства и флешки" },
                                                color = Color.White, fontSize = 20.sp
                                            )
                                            Text(
                                                "Папки — как их видит галерея Android: по имени папки со снимками. " +
                                                    "После выбора список обновится сам.",
                                                color = Color.White.copy(alpha = 0.55f), fontSize = 15.sp
                                            )
                                            FlowButtons {
                                                FrameButton(onClick = onBrowseLocal) { Text("Открыть галерею и выбрать папку") }
                                                if (settings.localFolder.isNotBlank()) {
                                                    FrameButton(onClick = { onEdit { setLocalFolder("", ""); onReindex() } }) { Text("Все папки") }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        "yandex" ->
                            item(key = "yandex") {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    SectionTitle("Яндекс.Диск")

                                    var token by remember { mutableStateOf(settings.yandexToken.orEmpty()) }
                                    RowCard {
                                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Text("Токен доступа", color = Color.White, fontSize = 20.sp)
                                            Text(
                                                "Получите токен на телефоне через oauth.yandex.ru и введите здесь. " +
                                                    "Рамка запросит только чтение файлов.",
                                                color = Color.White.copy(alpha = 0.55f), fontSize = 15.sp
                                            )
                                            LabeledField("Токен", "y0_...", token, isPassword = true) { token = it }
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                                            ) {
                                                Text(
                                                    if (token.isBlank()) "Токен не введён" else "Введено символов: ${token.length}",
                                                    color = Color.White.copy(alpha = 0.5f), fontSize = 14.sp
                                                )
                                                // Ввод через adb дописывает к уже введённому — от склейки
                                                // двух токенов спасает только очистка.
                                                if (token.isNotBlank()) {
                                                    FrameButton(onClick = { token = "" }) { Text("Очистить") }
                                                }
                                            }
                                            ToggleLine(
                                                "Исходные файлы вместо превью",
                                                "Превью Диска не крупнее 1920 точек и пережато — на большом экране " +
                                                    "это видно. Исходники чётче, но тяжелее для сети",
                                                settings.yandexOriginals,
                                                titleSize = 18
                                            ) { v -> onEdit { setYandexOriginals(v) } }
                                            Text(
                                                "Папка: " + settings.yandexFolder.ifBlank { "весь Диск" },
                                                color = Color.White.copy(alpha = 0.7f),
                                                fontSize = 16.sp
                                            )

                                            FlowButtons {
                                                FrameButton(onClick = { onYandexTokenChange(token) }) {
                                                    Text("Сохранить токен")
                                                }
                                                FrameButton(onClick = { onYandexConnect(token) }) {
                                                    Text("Подключиться и выбрать папку")
                                                }
                                            }

                                            SourceLeftovers(
                                                configured = !settings.yandexToken.isNullOrBlank(),
                                                count = sourceCounts["yandex"] ?: 0,
                                                title = "Диска",
                                                onRemove = { onRemoveSource("yandex") }
                                            )
                                        }
                                    }
                                }
                            }
                        "smb" ->
                            item(key = "smb") {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    SectionTitle("Сетевая папка")

                                    var host by remember { mutableStateOf(settings.smbHost) }
                                    var user by remember { mutableStateOf(settings.smbUser) }
                                    var password by remember { mutableStateOf(settings.smbPassword) }

                                    RowCard {
                                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Text("Папка на сетевом хранилище", color = Color.White, fontSize = 20.sp)
                                            Text(
                                                "Работает по SMB2 и SMB3. Адрес — только имя или IP, " +
                                                    "без smb:// в начале. Логин оставьте пустым для гостевого доступа. " +
                                                    "Общую папку и папку внутри неё выбирают в обзоре.",
                                                color = Color.White.copy(alpha = 0.55f), fontSize = 15.sp
                                            )
                                            LabeledField("Адрес хранилища", "192.168.100.10", host) { host = it }
                                            LabeledField("Пользователь", "", user) { user = it }
                                            LabeledField("Пароль", "", password, isPassword = true) { password = it }

                                            Text(
                                                "Общая папка: " + settings.smbShare.ifBlank { "не выбрана" } +
                                                    "   ·   Папка: " + settings.smbFolder.ifBlank { "вся общая папка" },
                                                color = Color.White.copy(alpha = 0.7f),
                                                fontSize = 16.sp
                                            )

                                            SourceLeftovers(
                                                configured = settings.smbHost.isNotBlank() && settings.smbShare.isNotBlank(),
                                                count = sourceCounts["smb"] ?: 0,
                                                title = "сетевой папки",
                                                onRemove = { onRemoveSource("smb") }
                                            )

                                            FlowButtons {
                                                FrameButton(onClick = {
                                                    // Сохранение и обзор — одной цепочкой в Activity:
                                                    // раньше обзор стартовал сразу и на чистой
                                                    // установке читал ещё пустые настройки.
                                                    onSmbConnect(host, settings.smbShare, user, password)
                                                }) {
                                                    Text("Подключиться и выбрать папку")
                                                }
                                                FrameButton(onClick = {
                                                    onSmbChange(host, settings.smbShare, user, password, settings.smbFolder)
                                                }) {
                                                    Text("Только сохранить")
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        "nc" ->
                            item(key = "nc") {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    SectionTitle("Диск (Nextcloud)")

                                    var ncUrl by remember { mutableStateOf(settings.ncUrl) }
                                    var ncUser by remember { mutableStateOf(settings.ncUser) }
                                    var ncPassword by remember { mutableStateOf(settings.ncPassword) }

                                    RowCard {
                                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Text("Фото с Диска — откуда угодно", color = Color.White, fontSize = 20.sp)
                                            Text(
                                                "Рамка читает фото через интернет, не только дома. Адрес — как в браузере, " +
                                                    "например disk.example.ru. Пароль — не основной, а пароль приложения: " +
                                                    "на Диске «Настройки → Безопасность → Создать пароль приложения». " +
                                                    "Берутся фото из выбранной папки и из всех папок внутри неё.",
                                                color = Color.White.copy(alpha = 0.55f), fontSize = 15.sp
                                            )
                                            LabeledField("Адрес Диска", "disk.example.ru", ncUrl) { ncUrl = it }
                                            LabeledField("Имя пользователя", "", ncUser) { ncUser = it }
                                            LabeledField("Пароль приложения", "", ncPassword, isPassword = true) { ncPassword = it }
                                            ToggleLine(
                                                "Исходные файлы вместо превью",
                                                "Превью Диска до 2560 точек — лёгкое для сети. Исходники чётче, но тяжелее",
                                                settings.ncOriginals,
                                                titleSize = 18
                                            ) { v -> onEdit { setNcOriginals(v) } }
                                            Text(
                                                "Папка: " + settings.ncFolder.ifBlank { "весь Диск" },
                                                color = Color.White.copy(alpha = 0.7f),
                                                fontSize = 16.sp
                                            )
                                            SourceLeftovers(
                                                configured = settings.ncUrl.isNotBlank() && settings.ncUser.isNotBlank() &&
                                                    settings.ncPassword.isNotBlank(),
                                                count = sourceCounts["nc"] ?: 0,
                                                title = "Диска",
                                                onRemove = { onRemoveSource("nc") }
                                            )
                                            FlowButtons {
                                                FrameButton(onClick = { onNcSave(ncUrl, ncUser, ncPassword, true) }) {
                                                    Text("Подключиться и выбрать папку")
                                                }
                                                FrameButton(onClick = { onNcSave(ncUrl, ncUser, ncPassword, false) }) {
                                                    Text("Только сохранить")
                                                }
                                                if (settings.ncPassword.isNotBlank()) {
                                                    FrameButton(onClick = {
                                                        ncPassword = ""
                                                        onNcSave(ncUrl, ncUser, "", false)
                                                    }) { Text("Отключить") }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                    }
                    item {
                        FlowButtons {
                            FrameButton(onClick = onReindex) { Text("Обновить список") }
                            FrameButton(onClick = onClose) { Text("К показу") }
                        }
                    }
                }
                Tab.SHOW -> {
                    item {
                        ShowModeCard(
                            settings = settings,
                            counts = sourceCounts,
                            onMode = onShowModeChange,
                            onMet = onArtMetChange,
                            onMuseum = onArtMuseumChange,
                            onCleveland = onArtClevelandChange,
                            onCaption = onShowArtCaptionChange,
                            onRussian = onArtRussianChange,
                            onMinVideo = onMinVideoSecondsChange
                        )
                    }

                    item { SectionTitle("Показ") }

                    item {
                        StepperRow(
                            title = "Держать кадр",
                            value = "${settings.intervalSeconds} с",
                            onPrev = { onIntervalChange((settings.intervalSeconds - 5).coerceAtLeast(5)) },
                            onNext = { onIntervalChange((settings.intervalSeconds + 5).coerceAtMost(600)) }
                        )
                    }

                    item {
                        ChoiceRow(
                            title = "Порядок",
                            options = PhotoOrder.values().toList(),
                            selected = settings.order,
                            labelOf = ::orderLabel,
                            onSelect = onOrderChange
                        )
                    }

                    item {
                        ChoiceRow(
                            title = "Кадр в экране",
                            options = FitMode.values().toList(),
                            selected = settings.fitMode,
                            labelOf = ::fitLabel,
                            onSelect = onFitModeChange
                        )
                    }
                    item {
                        ChoiceRow(
                            title = "Эффект смены",
                            options = Transition.values().toList(),
                            selected = settings.transition,
                            labelOf = Transitions::label,
                            onSelect = onTransitionChange
                        )
                    }
                    item(key = "transition") {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SectionTitle("Переход")

                            StepperRow(
                                title = "Длительность перехода",
                                value = "${settings.transitionMillis} мс",
                                onPrev = { onTransitionMillisChange((settings.transitionMillis - 200).coerceAtLeast(200)) },
                                onNext = { onTransitionMillisChange((settings.transitionMillis + 200).coerceAtMost(4000)) }
                            )
                        }
                    }
                    item {
                        SwitchRow(
                            title = "Вертикальные снимки парами",
                            subtitle = "Два вертикальных кадра рядом заполняют экран без обрезки " +
                                "и без полей. Если пары не нашлось, снимок показывается один",
                            checked = settings.pairPortraits,
                            onChange = onPairPortraitsChange
                        )
                    }

                    if (settings.pairPortraits) {
                        item {
                            SwitchRow(
                                title = "Подбирать пару по содержимому",
                                subtitle = "Снимок с людьми встаёт рядом со снимком с людьми, а пейзаж " +
                                    "рядом с пейзажем — вместо портрета рядом с тарелкой. Если подходящей " +
                                    "пары нет, берётся любая. Выключено — пара случайная, как раньше",
                                checked = settings.pairByContent,
                                onChange = onPairByContentChange
                            )
                        }
                    }

                    item {
                        SwitchRow(
                            title = "Вертикальные снимки целиком",
                            subtitle = "Когда пары нет: показывать полностью, с размытым фоном по бокам",
                            checked = settings.portraitFitWhole,
                            onChange = onPortraitFitWholeChange
                        )
                    }

                    item {
                        SwitchRow(
                            title = "Наезд на лицо",
                            subtitle = "В режиме «во весь экран с наездом» камера ведёт к лицу, " +
                                "если оно есть на снимке",
                            checked = settings.faceFocus,
                            onChange = onFaceFocusChange
                        )
                    }
                }
                Tab.FILTER -> {
                    item {
                        SwitchRow(
                            title = "Пропускать похожие снимки серии",
                            subtitle = "Из десяти кадров, снятых подряд с одной точки, за цикл показывается один. " +
                                "Похожесть считается по отпечатку картинки, серия — та же папка и полторы " +
                                "минуты по времени съёмки. Отпечатки досчитываются постепенно",
                            checked = settings.skipSimilar,
                            onChange = onSkipSimilarChange
                        )
                    }
                    item(key = "quality") {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SectionTitle("Качество")
                            SwitchRow(
                                "Не показывать неудачные кадры",
                                "Смазанные, слишком тёмные и пересвеченные пропускаются. Пороги осторожные: портрет с размытым " +
                                    "фоном остаётся",
                                settings.skipPoor
                            ) { v -> onEdit { setSkipPoor(v) } }
                        }
                    }
                    item(key = "filter") {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SectionTitle("Что не пускать на экран")

                            SwitchRow(
                                "Скриншоты, загрузки, мессенджеры", null,
                                settings.skipJunkFolders, onSkipJunkFoldersChange
                            )
                            SwitchRow(
                                "Картинки PNG и WebP", null,
                                settings.skipPng, onSkipPngChange
                            )
                            StepperRow(
                                title = "Минимальное разрешение",
                                caption = if (settings.minMegapixels < 0.1f) "Без ограничения"
                                else "Меньше ${"%.1f".format(settings.minMegapixels)} Мп не показывать",
                                value = if (settings.minMegapixels < 0.1f) "выкл"
                                else "${"%.1f".format(settings.minMegapixels)} Мп",
                                onPrev = { onMinMegapixelsChange((settings.minMegapixels - 0.5f).coerceAtLeast(0f)) },
                                onNext = { onMinMegapixelsChange((settings.minMegapixels + 0.5f).coerceAtMost(12f)) }
                            )
                            StepperRow(
                                title = "Минимальный вес файла",
                                value = if (settings.minFileSizeKb == 0) "выкл" else "${settings.minFileSizeKb} КБ",
                                onPrev = { onMinFileSizeChange((settings.minFileSizeKb - 100).coerceAtLeast(0)) },
                                onNext = { onMinFileSizeChange((settings.minFileSizeKb + 100).coerceAtMost(5000)) }
                            )
                            StepperRow(
                                title = "Предельная вытянутость кадра",
                                caption = if (settings.maxAspectRatio <= 1f) "Без ограничения"
                                else "Отсекает штрихкоды и длинные скриншоты",
                                value = if (settings.maxAspectRatio <= 1f) "выкл"
                                else "${"%.2f".format(settings.maxAspectRatio)}:1",
                                onPrev = {
                                    onMaxAspectChange(
                                        if (settings.maxAspectRatio <= 1.25f) 0f
                                        else settings.maxAspectRatio - 0.25f
                                    )
                                },
                                onNext = {
                                    onMaxAspectChange(
                                        if (settings.maxAspectRatio < 1.25f) 1.25f
                                        else (settings.maxAspectRatio + 0.25f).coerceAtMost(5f)
                                    )
                                }
                            )
                        }
                    }
                    item(key = "recent") {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SectionTitle("Приоритет новых снимков")

                            val share = PhotoPicker.medianShare(settings.recencyBias)
                            StepperRow(
                                title = "Насколько новые важнее старых",
                                caption = if (settings.recencyBias <= 1.05f)
                                    "Отключено: все снимки одинаково часто"
                                else
                                    "Половина показов — самые свежие ${(share * 100).roundToInt()}% коллекции",
                                value = if (settings.recencyBias <= 1.05f) "выкл"
                                else "%.1f".format(settings.recencyBias),
                                onPrev = { onRecencyBiasChange((settings.recencyBias - 0.5f).coerceAtLeast(1f)) },
                                onNext = { onRecencyBiasChange((settings.recencyBias + 0.5f).coerceAtMost(6f)) }
                            )

                            StepperRow(
                                title = "Доля показов для новинок",
                                caption = if (settings.freshBoost < 0.01f) "Отключено"
                                else "Каждый ${(1f / settings.freshBoost).roundToInt()}-й кадр — снимок, " +
                                    "который рамка ещё не показывала",
                                value = "${(settings.freshBoost * 100).roundToInt()}%",
                                onPrev = { onFreshBoostChange((settings.freshBoost - 0.05f).coerceAtLeast(0f)) },
                                onNext = { onFreshBoostChange((settings.freshBoost + 0.05f).coerceAtMost(0.6f)) }
                            )

                            StepperRow(
                                title = "Снимок считается новым",
                                value = "${settings.freshWindowDays} дн.",
                                onPrev = { onFreshWindowChange((settings.freshWindowDays - 7).coerceAtLeast(1)) },
                                onNext = { onFreshWindowChange((settings.freshWindowDays + 7).coerceAtMost(180)) }
                            )

                            StepperRow(
                                title = "Не повторять снимок",
                                value = if (settings.repeatCooldownDays == 0) "выкл"
                                else "${settings.repeatCooldownDays} дн.",
                                onPrev = { onRepeatCooldownChange((settings.repeatCooldownDays - 7).coerceAtLeast(0)) },
                                onNext = { onRepeatCooldownChange((settings.repeatCooldownDays + 7).coerceAtMost(365)) }
                            )
                        }
                    }
                    item(key = "memories") {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SectionTitle("В этот день")
                            StepperRow(
                                title = "Снимки этого дня прошлых лет",
                                caption = if (settings.memoriesShare == 0) "Выключено"
                                else "Примерно каждый ${maxOf(1, 100 / settings.memoriesShare)}-й кадр — снятый в этот же день " +
                                    "в прошлые годы, с подписью «3 года назад» у даты",
                                value = if (settings.memoriesShare == 0) "выкл" else "${settings.memoriesShare}%",
                                onPrev = { onEdit { setMemoriesShare(settings.memoriesShare - 5) } },
                                onNext = { onEdit { setMemoriesShare(settings.memoriesShare + 5) } }
                            )
                            if (settings.memoriesShare > 0) {
                                StepperRow(
                                    title = "«Этот день» — плюс-минус",
                                    value = "${settings.memoriesWindowDays} дн.",
                                    onPrev = { onEdit { setMemoriesWindowDays(settings.memoriesWindowDays - 1) } },
                                    onNext = { onEdit { setMemoriesWindowDays(settings.memoriesWindowDays + 1) } }
                                )
                            }
                        }
                    }
                }
                Tab.STYLE -> {
                    item(key = "frame") {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SectionTitle("Рама и паспарту")
                            ChoiceRow("Рама для своих снимков", com.fotoframe.data.prefs.FrameStyle.entries.toList(),
                                settings.framePhotos, ::frameLabel) { v -> onEdit { setFramePhotos(v) } }
                            SwitchRow("Паспарту для своих снимков", "Светлое поле со скосом вокруг снимка, как у оформленной фотографии",
                                settings.matPhotos) { v -> onEdit { setMatPhotos(v) } }
                            ChoiceRow("Рама для картин музеев", com.fotoframe.data.prefs.FrameStyle.entries.toList(),
                                settings.frameArt, ::frameLabel) { v -> onEdit { setFrameArt(v) } }
                            SwitchRow("Паспарту для картин", null, settings.matArt) { v -> onEdit { setMatArt(v) } }
                            val anyFrame = settings.framePhotos != com.fotoframe.data.prefs.FrameStyle.NONE ||
                                settings.frameArt != com.fotoframe.data.prefs.FrameStyle.NONE
                            val anyMat = settings.matPhotos || settings.matArt
                            if (anyFrame) ChoiceRow("Ширина рамы", com.fotoframe.data.prefs.FrameWidth.entries.toList(),
                                settings.frameWidth, { widthLabel(it, "ая") }) { v -> onEdit { setFrameWidth(v) } }
                            if (anyMat) ChoiceRow("Ширина паспарту", com.fotoframe.data.prefs.FrameWidth.entries.toList(),
                                settings.matWidth, { widthLabel(it, "ое") }) { v -> onEdit { setMatWidth(v) } }
                            if (anyFrame || anyMat) {
                                ChoiceRow("Отступ от краёв экрана", com.fotoframe.data.prefs.WallMargin.entries.toList(),
                                    settings.wallMargin, { when (it) {
                                        com.fotoframe.data.prefs.WallMargin.NONE -> "Нет"
                                        com.fotoframe.data.prefs.WallMargin.SMALL -> "Небольшой"
                                        com.fotoframe.data.prefs.WallMargin.NORMAL -> "Обычный"
                                    } }) { v -> onEdit { setWallMargin(v) } }
                                ChoiceRow("Стена вокруг рамы", com.fotoframe.data.prefs.WallColor.entries
                                    .filter { it != com.fotoframe.data.prefs.WallColor.PHOTO || settings.wallPhoto.isNotBlank() },
                                    settings.wallColor, { when (it) {
                                        com.fotoframe.data.prefs.WallColor.DARK -> "Тёмная"
                                        com.fotoframe.data.prefs.WallColor.BLACK -> "Чёрная"
                                        com.fotoframe.data.prefs.WallColor.GRAY -> "Серая"
                                        com.fotoframe.data.prefs.WallColor.BEIGE -> "Бежевая"
                                        com.fotoframe.data.prefs.WallColor.GREEN -> "Зелёная"
                                        com.fotoframe.data.prefs.WallColor.BLUE -> "Синяя"
                                        com.fotoframe.data.prefs.WallColor.LIGHT -> "Светлая"
                                        com.fotoframe.data.prefs.WallColor.PHOTO -> "Своё фото"
                                    } }) { v -> onEdit { setWallColor(v) } }
                                Text(
                                    if (settings.wallColor == com.fotoframe.data.prefs.WallColor.PHOTO)
                                        "Фото стены не двигается. На экранах OLED и AMOLED неподвижная картинка со временем может оставить след."
                                    else "Своё фото стены: откройте его в показе, удерживайте OK (или палец) и выберите «Сделать стеной за рамой».",
                                    color = Color(0xFFB8C5D7), fontSize = 16.sp
                                )
                                ChoiceRow("Два вертикальных снимка рядом", com.fotoframe.data.prefs.PairFrame.entries.toList(),
                                    settings.pairFrame, { when (it) {
                                        com.fotoframe.data.prefs.PairFrame.NONE -> "Без рамы"
                                        com.fotoframe.data.prefs.PairFrame.COMMON -> "Одна рама на двоих"
                                        com.fotoframe.data.prefs.PairFrame.SEPARATE -> "Две рамы рядом"
                                    } }) { v -> onEdit { setPairFrame(v) } }
                            }
                        }
                    }
                    item(key = "caption") {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SectionTitle("Поверх снимка")

                            SwitchRow("Часы", null, settings.showClock, onShowClockChange)
                            SwitchRow("Сегодняшняя дата", null, settings.showDate, onShowDateChange)
                            SwitchRow(
                                "Дата съёмки",
                                "Только настоящая, из самого снимка. Дата копирования на хранилище не показывается",
                                settings.showPhotoDate, onShowPhotoDateChange
                            )
                            SwitchRow(
                                "Где снято",
                                "Город определяется по координатам из снимка, если они есть",
                                settings.showLocation, onShowLocationChange
                            )
                            SwitchRow(
                                "Имя файла",
                                "Для коллекций картин это обычно название работы. Без расширения, " +
                                    "подчёркивания заменены пробелами",
                                settings.showFileName, onShowFileNameChange
                            )
                            StepperRow(
                                title = "Имя файла и подпись картины — с задержкой",
                                caption = if (settings.captionDelaySeconds == 0) "Появляются сразу со сменой кадра"
                                else "Появляются через ${settings.captionDelaySeconds} с — можно успеть угадать автора",
                                value = if (settings.captionDelaySeconds == 0) "сразу" else "${settings.captionDelaySeconds} с",
                                onPrev = { onEdit { setCaptionDelaySeconds(prevDelay(settings.captionDelaySeconds)) } },
                                onNext = { onEdit { setCaptionDelaySeconds(nextDelay(settings.captionDelaySeconds)) } }
                            )
                            // 2.1: у каждой надписи свой размер и угол
                            if (settings.showClock) SizeRow("Размер часов", settings.clockScale,
                                "До 400%. На узком экране часы не станут шире самого экрана") { v -> onEdit { setClockScale(v) } }
                            if (settings.showDate) SizeRow("Размер сегодняшней даты", settings.dateScale) { v -> onEdit { setDateScale(v) } }
                            SizeRow("Размер сведений о снимке", settings.captionScale,
                                "Дата съёмки, место, имя файла, подпись картины") { v -> onEdit { setCaptionScale(v) } }
                            if (settings.showClock || settings.showDate) ChoiceRow("Где часы и дата",
                                com.fotoframe.data.prefs.ScreenCorner.entries.toList(), settings.clockCorner, ::cornerLabel
                            ) { v -> onEdit { setClockCorner(v) } }
                            ChoiceRow("Где сведения о снимке",
                                com.fotoframe.data.prefs.ScreenCorner.entries.toList(), settings.captionCorner, ::cornerLabel
                            ) { v -> onEdit { setCaptionCorner(v) } }
                            // 1.4: цвет надписей — яркий жёлтый читается и на светлом, и на пёстром кадре
                            ChoiceRow(
                                "Цвет надписей (часы, дата, погода, подписи)",
                                com.fotoframe.data.prefs.TextTint.entries.toList(),
                                settings.textTint,
                                { it.label }
                            ) { v -> onEdit { setTextTint(v) } }
                        }
                    }
                    item {
                        val b = settings.backdropSaturation
                        StepperRow(
                            title = "Насыщенность размытого фона",
                            caption = when {
                                b <= 0.01f -> "Чёрно-белый фон"
                                b < 0.5f -> "Приглушённый, почти серый"
                                b < 0.9f -> "Приглушённый — не спорит со снимком"
                                b < 1.2f -> "Как на снимке"
                                else -> "Сочнее снимка, как в Fotoo"
                            } + ". Затемнение подстраивается само: чем насыщеннее, тем светлее. " +
                                "Действует в режиме «целиком, размытый фон» и у пар",
                            value = "${(b * 100).toInt()}%",
                            onPrev = { onBackdropSaturationChange((b - 0.25f).coerceAtLeast(0f)) },
                            onNext = { onBackdropSaturationChange((b + 0.25f).coerceAtMost(1.5f)) }
                        )
                    }
                    item {
                        val z = settings.zoomStrength
                        StepperRow(
                            title = "Сила наезда",
                            caption = when {
                                z <= 1.001f -> "Наезда нет, кадр стоит неподвижно"
                                z <= 1.10f -> "Едва заметное движение"
                                z <= 1.20f -> "Спокойное движение"
                                else -> "Заметный наезд"
                            } + ". Темп задаётся интервалом смены: чем он больше, тем медленнее",
                            value = if (z <= 1.001f) "выкл" else "+${((z - 1f) * 100).toInt()}%",
                            onPrev = { onZoomStrengthChange((z - 0.04f).coerceAtLeast(1f)) },
                            onNext = { onZoomStrengthChange((z + 0.04f).coerceAtMost(1.40f)) }
                        )
                    }
                    item {
                        val p = settings.zoomPace
                        StepperRow(
                            title = "Скорость наезда",
                            caption = when {
                                p >= 0.95f -> "Движение растянуто на весь показ — самое спокойное"
                                p >= 0.65f -> "Наезд заканчивается раньше смены кадра"
                                p >= 0.35f -> "Быстрый наезд, дальше кадр стоит крупным планом"
                                else -> "Очень быстрый наезд в начале показа"
                            } + ". При коротком интервале только этим и получается ускорить движение",
                            value = "${(p * 100).toInt()}% показа",
                            onPrev = { onZoomPaceChange((p - 0.15f).coerceAtLeast(0.15f)) },
                            onNext = { onZoomPaceChange((p + 0.15f).coerceAtMost(1f)) }
                        )
                    }

                    item {
                        SwitchRow(
                            title = "Наезд и на кадрах без лица",
                            subtitle = "Если лица в кадре нет, камера наезжает к самому заметному месту " +
                                "снимка — горизонту, зданию, цветку; на ровном кадре — от центра. " +
                                "Выключено — такие снимки стоят неподвижно",
                            checked = settings.zoomWithoutFace,
                            onChange = onZoomWithoutFaceChange
                        )
                    }

                    item {
                        SwitchRow(
                            title = "Наезд на лицо в режиме «целиком»",
                            subtitle = "Горизонтальный снимок появляется весь, с полями, и медленно " +
                                "увеличивается к лицу, пока поля не уйдут. Без лица кадр стоит на месте",
                            checked = settings.fitFaceZoom,
                            onChange = onFitFaceZoomChange
                        )
                    }
                }
                Tab.AUDIO -> {
                    item {
                        MusicCard(
                            settings = settings,
                            nowPlaying = nowPlaying,
                            onMode = onMusicModeChange,
                            onBrowse = onMusicBrowse,
                            onUrl = onMusicStreamUrlChange,
                            onVolume = onMusicVolumeChange,
                            folders = musicFolders,
                            onLoadFolders = onMusicFoldersLoad,
                            onDeviceFolder = onMusicDeviceFolderChange
                        )
                    }

                    if (settings.musicMode != "off") {
                        item {
                            SwitchRow(
                                "Музыка в экранной заставке",
                                "Заставка включается сама, в том числе ночью, поэтому по умолчанию она без звука",
                                settings.musicInScreensaver
                            ) { v -> onEdit { setMusicInScreensaver(v) } }
                        }
                        item {
                            SwitchRow(
                                "Ночной режим музыки",
                                if (settings.musicNight) {
                                    "С %02d:00 до %02d:00 — %s".format(
                                        settings.musicNightFrom, settings.musicNightTo,
                                        if (settings.musicNightVolume == 0) "музыка выключена"
                                        else "громкость ${settings.musicNightVolume}%"
                                    )
                                } else "Тише или совсем без музыки в заданные часы",
                                settings.musicNight
                            ) { v -> onEdit { setMusicNight(v) } }
                        }
                        if (settings.musicNight) {
                            item {
                                StepperRow(
                                    title = "Ночь начинается",
                                    value = "%02d:00".format(settings.musicNightFrom),
                                    onPrev = { onEdit { setMusicNightFrom(settings.musicNightFrom - 1) } },
                                    onNext = { onEdit { setMusicNightFrom(settings.musicNightFrom + 1) } }
                                )
                            }
                            item {
                                StepperRow(
                                    title = "Ночь заканчивается",
                                    value = "%02d:00".format(settings.musicNightTo),
                                    onPrev = { onEdit { setMusicNightTo(settings.musicNightTo - 1) } },
                                    onNext = { onEdit { setMusicNightTo(settings.musicNightTo + 1) } }
                                )
                            }
                            item {
                                StepperRow(
                                    title = "Громкость ночью",
                                    caption = "0 — музыка ночью выключается и сама включается утром",
                                    value = if (settings.musicNightVolume == 0) "выкл" else "${settings.musicNightVolume}%",
                                    onPrev = { onEdit { setMusicNightVolume(settings.musicNightVolume - 5) } },
                                    onNext = { onEdit { setMusicNightVolume(settings.musicNightVolume + 5) } }
                                )
                            }
                        }
                    }
                }
                Tab.SCREEN -> {
                    item(key = "night") {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SectionTitle("Расписание")
                            SwitchRow(
                                "Расписание экрана",
                                if (settings.screenSleep) (if (settings.weekendApart) "Показ в будни: ${settings.showWeekday.label()}, " +
                                    "в выходные: ${settings.showWeekend.label()}" else "Показ: ${settings.showWeekday.label()}") +
                                    ". В остальное время рамка спит, NAS и Диск не трогаются"
                                else "Ночью — тёмный экран, показ и загрузки стоят, утром продолжается сам",
                                settings.screenSleep
                            ) { v -> onEdit { setScreenSleep(v) } }
                            if (settings.screenSleep) {
                                SwitchRow("Выходные отдельно", "Для субботы и воскресенья — своё время показа",
                                    settings.weekendApart) { v -> onEdit { setWeekendApart(v) } }
                                ShowTimes(if (settings.weekendApart) "Будни" else "Каждый день", settings.showWeekday) { v ->
                                    onEdit { setShowWeekday(v) } }
                                if (settings.weekendApart) ShowTimes("Выходные", settings.showWeekend) { v ->
                                    onEdit { setShowWeekend(v) } }
                                SwitchRow("Пока рамка спит — тусклые часы", "Выключено — совсем чёрный экран", settings.sleepClock) { v -> onEdit { setSleepClock(v) } }
                            }
                        }
                    }
                    item(key = "screen") {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SectionTitle("Экран")
                            SwitchRow(
                                "Защита от выгорания",
                                "Часы, погода и подписи раз в 3 минуты чуть сдвигаются — для OLED-экранов",
                                settings.burnInShift
                            ) { v -> onEdit { setBurnInShift(v) } }

                            SwitchRow(
                                "Не гасить экран",
                                "Иначе приставка уснёт по своему таймеру",
                                settings.keepScreenOn, onKeepScreenOnChange
                            )
                            AutostartCard(settings.autostart) { v -> onEdit { setAutostart(v) } }
                            PinCard(settings.settingsPin) { pin -> onEdit { setSettingsPin(pin) } }
                            SwitchRow(
                                "Блокировка (планшет на подоконнике)",
                                if (settings.settingsPin.isBlank()) "Сначала задайте ПИН-код выше"
                                else "Приложение закрепляется на экране: «Домой» и «Недавние» не работают, выход и настройки — " +
                                    "только по ПИН-коду. В Android должно быть включено «Закрепление приложений»",
                                settings.kioskLock
                            ) { v -> onEdit { setKioskLock(v) } }
                        }
                    }
                    item {
                        WeatherCard(
                            settings = settings,
                            cities = cities,
                            onShowWeatherChange = onShowWeatherChange,
                            onSearch = onCitySearch,
                            onPick = onCityPick,
                            onDetect = onDetectCity,
                            onYandexKey = onYandexWeatherKeyChange,
                            onYandexRefresh = onYandexRefreshChange,
                            onShowCity = onShowWeatherCityChange,
                            onShowWind = onShowWindChange,
                            onShowPrecipHint = onShowPrecipHintChange,
                            onEdit = onEdit,
                            source = weatherSource
                        )
                    }
                }
                Tab.SERVICE -> {
                    item { SectionTitle("Обслуживание") }

                    // 1.3: обновления с GitHub
                    item { UpdatesCard() }

                    // 1.4: как часто список снимков обновляется сам и когда обновлялся
                    item { AutoIndexCard(settings, onEdit) }

                    item {
                        FlowButtons {
                            FrameButton(onClick = onReindex) { Text("Обновить список фотографий") }
                            FrameButton(onClick = onDiagnostics) { Text("Диагностика") }
                            FrameButton(onClick = onClose) { Text("Вернуться к показу") }
                        }
                    }

                    item {
                        RowCard {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Перенос настроек", color = Color.White, fontSize = 20.sp)
                                Text(
                                    "Переносятся настройки показа, звука и оформления. Подключения, ПИН и личные данные остаются на устройстве. " +
                                        "На сетевом диске файл лежит в папке «_Фоторамка».",
                                    color = Color.White.copy(alpha = 0.55f), fontSize = 14.sp
                                )
                                FlowButtons {
                                    FrameButton(onClick = { onExportSettings(true) }) { Text("Сохранить на хранилище") }
                                    FrameButton(onClick = { onImportSettings(true) }) { Text("Загрузить с хранилища") }
                                }
                                FlowButtons {
                                    FrameButton(onClick = { onExportSettings(false) }) { Text("Сохранить в файл") }
                                    FrameButton(onClick = { onImportSettings(false) }) { Text("Загрузить из файла") }
                                }
                                Text(
                                    "Файл — в папке приложения Android/data/com.fotoframe/files, переносится " +
                                        "командами adb pull и adb push.",
                                    color = Color.White.copy(alpha = 0.45f), fontSize = 13.sp
                                )
                            }
                        }
                    }
                    item {
                        RowCard {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Удалить пропавшие снимки", color = Color.White, fontSize = 20.sp)
                                Text(
                                    "Обычное обновление не удаляет записи, если из источника исчезло " +
                                        "подозрительно много файлов — так рамка переживает выключенное " +
                                        "хранилище. Если вы сами переложили или удалили архив, " +
                                        "нажмите здесь: пропавшие записи уйдут вместе с историей показов.",
                                    color = Color.White.copy(alpha = 0.55f), fontSize = 15.sp
                                )
                                FrameButton(onClick = onReindexForce) { Text("Обновить и удалить пропавшие") }
                            }
                        }
                    }

                    item {
                        HiddenPhotosCard(hiddenPhotos, onUnhide, onUnhideAll, onDeleteHidden)
                    }
                }
            }
        }
    }
}

/**
 * Панель состояния наверху экрана: отчёт об обновлении и диагностика.
 *
 * Свёрнута до одной строки. Отчёт об обновлении бывает на десяток строк,
 * и раскрытой панель занимала половину экрана планшета — а нужна она
 * обычно один раз, сразу после нажатия. Поэтому новое сообщение
 * показывается целиком [AUTO_COLLAPSE_MS], потом сворачивается само;
 * открыть и закрыть можно нажатием в любой момент.
 */
@Composable
private fun StatusPanel(message: String?) {
    if (message.isNullOrBlank()) return

    var expanded by remember(message) { mutableStateOf(true) }
    val multiline = message.contains('\n')

    // Сворачиваем сами, но только длинные: короткое «Готово» мельтешить
    // не будет, а прятать его незачем.
    LaunchedEffect(message) {
        if (multiline) {
            delay(AUTO_COLLAPSE_MS)
            expanded = false
        }
    }

    val firstLine = message.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1B2A17)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 14.dp)
            .focusHighlight(RoundedCornerShape(14.dp))
            .clickable(enabled = multiline) { expanded = !expanded }
    ) {
        if (expanded) {
            Text(
                message,
                color = Color(0xFF9CCC65),
                fontSize = 16.sp,
                modifier = Modifier
                    .heightIn(max = 124.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            )
        } else {
            Text(
                firstLine + "   ·   нажмите, чтобы раскрыть",
                color = Color(0xFF9CCC65),
                fontSize = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }
    }
}

/** Через сколько длинный отчёт сворачивается сам. */
private const val AUTO_COLLAPSE_MS = 8_000L

/**
 * Поле ввода, пригодное для пульта.
 *
 * На телевизоре фокус ходит по D-pad, и обычного тапа нет. Поэтому по всей
 * строке висит обработчик нажатия, который сам запрашивает фокус и поднимает
 * экранную клавиатуру — иначе на части прошивок она не появляется.
 */
@Composable
private fun LabeledField(
    label: String,
    placeholder: String,
    value: String,
    isPassword: Boolean = false,
    onChange: (String) -> Unit
) {
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    // Пароль можно показать: с экранной клавиатуры на ТВ опечатка —
    // обычное дело, а звёздочки её не выдают. Кнопка текстовая, а не
    // значок: до неё надо доходить пультом, и подпись понятнее глаза.
    var reveal by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = Color.White.copy(alpha = 0.7f), fontSize = 15.sp)
        TextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            placeholder = { Text(placeholder, color = Color.White.copy(alpha = 0.3f)) },
            visualTransformation = if (isPassword && !reveal) {
                androidx.compose.ui.text.input.PasswordVisualTransformation()
            } else {
                androidx.compose.ui.text.input.VisualTransformation.None
            },
            trailingIcon = if (isPassword) {
                {
                    androidx.compose.material3.TextButton(onClick = { reveal = !reveal }) {
                        Text(if (reveal) "Скрыть" else "Показать")
                    }
                }
            } else {
                null
            },
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                keyboardType = if (isPassword) KeyboardType.Password else KeyboardType.Text,
                imeAction = ImeAction.Done
            ),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                onDone = { keyboard?.hide() }
            ),
            // Раньше здесь была «нажимаемая» оболочка — чтобы по OK на пульте
            // вызывать клавиатуру. Но при навигации пультом фокус доставался
            // ей, а не полю ввода, и клавиатуре не к чему было подключиться:
            // на старом Android (телевизор на 7.0) поле не отвечало вовсе.
            // Теперь фокус — у самого поля, а OK на пульте только просит
            // показать клавиатуру.
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester)
                .onPreviewKeyEvent { e ->
                    val ok = e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
                        e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_ENTER ||
                        e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER
                    if (ok && e.nativeKeyEvent.action == android.view.KeyEvent.ACTION_UP) {
                        focusRequester.requestFocus()
                        keyboard?.show()
                        true
                    } else {
                        false
                    }
                }
        )
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun FlowButtons(content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) { content() }
}

@Composable
private fun ModeTab(text: String, active: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.heightIn(min = 52.dp)
            .focusHighlight(RoundedCornerShape(10.dp))
            .background(
                if (active) Color(0xFF3D6FE0) else Color(0xFF262A2F),
                RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Text(
            text,
            color = if (active) Color.White else Color.White.copy(alpha = 0.7f),
            fontSize = 17.sp
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        color = Color.White.copy(alpha = 0.45f),
        fontSize = 14.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(top = 20.dp, bottom = 4.dp)
    )
}

/**
 * Погода поверх кадра. Город ищется по названию: вводить координаты с
 * пульта никто не станет, а определять их по снимкам ненадёжно — архив
 * может быть весь из отпусков.
 */
@Composable
private fun WeatherCard(
    settings: SlideshowSettings,
    cities: List<City>,
    onShowWeatherChange: (Boolean) -> Unit,
    onSearch: (String) -> Unit,
    onPick: (City) -> Unit,
    onDetect: () -> Unit = {},
    onYandexKey: (String) -> Unit = {},
    onYandexRefresh: (Int) -> Unit = {},
    onShowCity: (Boolean) -> Unit = {},
    onShowWind: (Boolean) -> Unit = {},
    onShowPrecipHint: (Boolean) -> Unit = {},
    onEdit: (suspend SettingsStore.() -> Unit) -> Unit = {},
    source: String? = null
) {
    var query by remember { mutableStateOf("") }
    var yKey by remember(settings.yandexWeatherKey) { mutableStateOf(settings.yandexWeatherKey) }

    RowCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ToggleLine(
                "Погода",
                if (settings.weatherPlace.isBlank()) {
                    "Температура рядом с часами. Выберите город"
                } else {
                    // Координаты рядом с названием: одноимённых городов
                    // много (Санкт-Петербург есть и во Флориде), и по
                    // одному названию ошибку выбора не заметить.
                    "Город: ${settings.weatherPlace} · ${coordText(settings.weatherLat, settings.weatherLon)}"
                },
                settings.showWeather,
                onChange = onShowWeatherChange
            )

            if (settings.showWeather) {
                LabeledField("Город", "Санкт-Петербург", query) { query = it }
                FlowButtons {
                    FrameButton(onClick = { onSearch(query) }) { Text("Найти") }
                    FrameButton(onClick = onDetect) { Text("Определить по сети") }
                }

                cities.forEach { city ->
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .focusHighlight(RoundedCornerShape(10.dp))
                            .background(Color(0xFF1B1E22), RoundedCornerShape(10.dp))
                            .clickable { onPick(city); query = "" }
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Column {
                            Text(city.name, color = Color.White, fontSize = 18.sp)
                            Text(
                                listOf(city.region, coordText(city.lat, city.lon))
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · "),
                                color = Color.White.copy(alpha = 0.5f),
                                fontSize = 14.sp
                            )
                        }
                    }
                }

                SwitchRow(
                    "Ветер",
                    "«☁ +10°, пасмурно · ветер 7 м/с»",
                    settings.showWind, onShowWind
                )
                SwitchRow(
                    "Осадки в ближайшие часы",
                    "Второй строкой: «дождь с 15:00», «снег до 17:00». Появляется, только если " +
                        "в ближайшие 12 часов что-то начнётся или закончится",
                    settings.showPrecipHint, onShowPrecipHint
                )
                SwitchRow(
                    "Прогноз на несколько дней",
                    if (settings.showForecast) "Строкой под погодой: «сб ☀ +9°/+3°   вс 🌧 +7°/+2°»"
                    else "Значок и температура днём и ночью на ближайшие дни",
                    settings.showForecast
                ) { v -> onEdit { setShowForecast(v) } }
                if (settings.showForecast) {
                    StepperRow(
                        title = "Дней в прогнозе",
                        caption = "Начиная с завтра",
                        value = "${settings.forecastDays}",
                        onPrev = { onEdit { setForecastDays(settings.forecastDays - 1) } },
                        onNext = { onEdit { setForecastDays(settings.forecastDays + 1) } }
                    )
                }
                SizeRow("Размер погоды", settings.weatherScale) { v -> onEdit { setWeatherScale(v) } }
                // 1.3: как показывать погоду
                ChoiceRow(
                    "Где погода",
                    com.fotoframe.data.prefs.WeatherCorner.entries.toList(),
                    settings.weatherCorner,
                    { when (it) {
                        com.fotoframe.data.prefs.WeatherCorner.WITH_CLOCK -> "Вместе с часами"
                        com.fotoframe.data.prefs.WeatherCorner.TOP_LEFT -> "Вверху слева"
                        com.fotoframe.data.prefs.WeatherCorner.TOP_RIGHT -> "Вверху справа"
                        com.fotoframe.data.prefs.WeatherCorner.BOTTOM_LEFT -> "Внизу слева"
                        com.fotoframe.data.prefs.WeatherCorner.BOTTOM_RIGHT -> "Внизу справа"
                    } }
                ) { v -> onEdit { setWeatherCorner(v) } }
                StepperRow(
                    title = "Погода видна",
                    caption = if (settings.weatherShowSec == 0) "Всё время"
                    else "${settings.weatherShowSec} с раз в ${settings.weatherEveryMin} мин, появляется и гаснет плавно",
                    value = if (settings.weatherShowSec == 0) "всегда" else "${settings.weatherShowSec} с",
                    onPrev = { onEdit { setWeatherShowSec(WEATHER_SHOW_STEPS.lastOrNull { it < settings.weatherShowSec } ?: 0) } },
                    onNext = { onEdit { setWeatherShowSec(WEATHER_SHOW_STEPS.firstOrNull { it > settings.weatherShowSec } ?: WEATHER_SHOW_STEPS.last()) } }
                )
                if (settings.weatherShowSec > 0) {
                    StepperRow(
                        title = "Как часто появляется",
                        value = "раз в ${settings.weatherEveryMin} мин",
                        onPrev = { onEdit { setWeatherEveryMin(settings.weatherEveryMin - 1) } },
                        onNext = { onEdit { setWeatherEveryMin(settings.weatherEveryMin + 1) } }
                    )
                }
                SwitchRow(
                    "Описание погоды словами",
                    "«переменная облачность»; выключено — только значок и температура",
                    settings.weatherCondition
                ) { v -> onEdit { setWeatherCondition(v) } }
                if (settings.showForecast) {
                    SwitchRow(
                        "Погода и прогноз одной строкой",
                        "Меньше места на экране: «☁ +5°    сб ☀ +9°/+3°  вс 🌧 +7°/+2°»",
                        settings.weatherOneLine
                    ) { v -> onEdit { setWeatherOneLine(v) } }
                }
                SwitchRow(
                    "Город в строке погоды",
                    "«☁ +12°, пасмурно · Санкт-Петербург». Удобно при настройке — сразу видно, " +
                        "для какого города погода",
                    settings.showWeatherCity, onShowCity
                )

                LabeledField(
                    "Ключ Яндекс Погоды (необязательно)",
                    "Личный ключ из кабинета «Погода для умного дома»",
                    yKey,
                    isPassword = true
                ) { yKey = it }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    FrameButton(onClick = { onYandexKey(yKey) }) { Text("Сохранить ключ") }
                    if (yKey.isNotBlank()) {
                        FrameButton(onClick = { yKey = ""; onYandexKey("") }) { Text("Убрать ключ") }
                    }
                }

                if (settings.yandexWeatherKey.isNotBlank()) {
                    val m = settings.yandexRefreshMinutes
                    val perDay = 24 * 60 / m
                    // Предупреждение вместо запрета: у платных тарифов лимит
                    // другой, и короткий интервал там уместен.
                    val overLimit = perDay > 30
                    StepperRow(
                        title = "Как часто спрашивать Яндекс",
                        caption = "Около $perDay запросов в сутки с этого устройства. " +
                            (if (overLimit) {
                                "Это больше 30 — лимита бесплатного тарифа: после него Яндекс " +
                                    "начнёт отказывать, и погода будет от бесплатных поставщиков. "
                            } else {
                                "У бесплатного тарифа 30 в сутки на ключ; если ключ стоит на " +
                                    "нескольких устройствах, их запросы складываются. "
                            }) +
                            "Между обновлениями показывается последний ответ Яндекса",
                        value = "раз в ${refreshText(m)}",
                        onPrev = {
                            onYandexRefresh((m - YANDEX_REFRESH_STEP).coerceAtLeast(YANDEX_REFRESH_MIN))
                        },
                        onNext = {
                            onYandexRefresh((m + YANDEX_REFRESH_STEP).coerceAtMost(YANDEX_REFRESH_MAX))
                        }
                    )
                }

                Text(
                    (if (source.isNullOrBlank()) "" else "Сейчас отвечает: $source. ") +
                        "Без ключа — бесплатные поставщики: Open-Meteo, met.no, wttr.in, " +
                        "по очереди. С ключом первым спрашивается Яндекс. Обновление раз в " +
                        "полчаса; без сети подпись не показывается.",
                    color = Color.White.copy(alpha = 0.45f), fontSize = 13.sp
                )
            }
        }
    }
}

/**
 * Что показывать: свои фотографии или картины музеев. Режимы не
 * смешиваются; картины выбранных музеев перемешиваются между собой.
 */
@Composable
private fun ShowModeCard(
    settings: SlideshowSettings,
    counts: Map<String, Int>,
    onMode: (String) -> Unit,
    onMet: (Boolean) -> Unit,
    onMuseum: (String, Boolean) -> Unit = { _, _ -> },
    onCleveland: (Boolean) -> Unit,
    onCaption: (Boolean) -> Unit,
    onRussian: (Boolean) -> Unit = {},
    onMinVideo: (Int) -> Unit = {}
) {
    RowCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Что показывать", color = Color.White, fontSize = 20.sp)
            FlowButtons {
                ModeTab("Все фото", settings.showMode == "photos") { onMode("photos") }
                ModeTab("Избранное", settings.showMode == "favorites") { onMode("favorites") }
                ModeTab("С устройства", settings.showMode == "local") { onMode("local") }
                ModeTab("Видео", settings.showMode == "video") { onMode("video") }
                ModeTab("Картины", settings.showMode == "art") { onMode("art") }
            }
            if (settings.showMode == "favorites") {
                Text("Отмечайте снимки в меню кадра. Удерживайте OK или палец на фото.",
                    color = Color.White, fontSize = 16.sp)
            }
            if (settings.showMode == "local") {
                Text("Только фото из памяти и с флешки. Подключения к облакам сохраняются.",
                    color = Color.White, fontSize = 16.sp)
            }

            if (settings.showMode == "video") {
                val n = counts["video"] ?: 0
                Text(
                    "Ваши видео с устройства, сетевой папки и Яндекс.Диска — целиком и со звуком, " +
                        "один ролик за другим. С сетевой папки ролик играет потоком, без " +
                        "скачивания целиком. Вправо — следующий, влево — предыдущий, OK — пауза. " +
                        "Фоновая музыка в этом режиме выключена. " +
                        (if (n > 0) "Роликов в списке: $n." else "Список роликов соберётся при первом включении — на большом хранилище это минуты."),
                    color = Color.White.copy(alpha = 0.55f), fontSize = 14.sp
                )
                val steps = listOf(0, 3, 5, 10, 15, 30)
                val m = settings.minVideoSeconds
                val i = steps.indexOf(m).takeIf { it >= 0 } ?: steps.indexOfFirst { it >= m }.coerceAtLeast(0)
                StepperRow(
                    title = "Не показывать ролики короче",
                    caption = "Случайные нажатия «видео» вместо «фото» на телефоне. Длительность " +
                        "узнаётся по заголовку файла, пока готовится предыдущий кадр",
                    value = if (m == 0) "показывать все" else "$m с",
                    onPrev = { onMinVideo(steps[(i - 1).coerceAtLeast(0)]) },
                    onNext = { onMinVideo(steps[(i + 1).coerceAtMost(steps.lastIndex)]) }
                )
            }

            if (settings.showMode == "art") {
                Text(
                    "Картины в общественном достоянии из открытых собраний музеев — свободны для " +
                        "показа. Картины выбранных музеев идут вперемешку; ваши фотографии в этом " +
                        "режиме не показываются. Картина скачивается перед показом, нужен интернет.",
                    color = Color.White.copy(alpha = 0.55f), fontSize = 14.sp
                )
                fun countText(id: String) = (counts[id] ?: 0).let { if (it > 0) " · в списке $it" else "" }
                SwitchRow(
                    "Русский музей",
                    "Около 800 картин. Названия и авторы по-русски — из Викиданных" + countText("rusmuseum"),
                    settings.artRusMuseum
                ) { onMuseum("rusmuseum", it) }
                SwitchRow(
                    "Третьяковская галерея",
                    "Около тысячи картин" + countText("tretyakov"),
                    settings.artTretyakov
                ) { onMuseum("tretyakov", it) }
                SwitchRow(
                    "Эрмитаж",
                    "Около 3,5 тысячи картин" + countText("hermitage"),
                    settings.artHermitage
                ) { onMuseum("hermitage", it) }
                SwitchRow(
                    "Метрополитен-музей, Нью-Йорк",
                    "Европейская живопись — около 2,7 тысячи картин" + countText("met"),
                    settings.artMet, onMet
                )
                SwitchRow(
                    "Кливлендский музей искусств",
                    "Живопись в открытом доступе" + countText("cleveland"),
                    settings.artCleveland, onCleveland
                )
                SwitchRow(
                    "Подпись картины",
                    "Автор, название, год и музей",
                    settings.showArtCaption, onCaption
                )
                if (settings.showArtCaption) {
                    SwitchRow(
                        "Подпись по-русски",
                        "Имена художников и названия — из Викиданных, где их там нет — машинный " +
                            "перевод. Переводится при первом показе картины. Выключено — на языке " +
                            "музея, обычно английском",
                        settings.artRussian, onRussian
                    )
                }
                if (!settings.artMet && !settings.artCleveland && !settings.artRusMuseum &&
                    !settings.artTretyakov && !settings.artHermitage
                ) {
                    Text(
                        "Не выбран ни один музей — показывать нечего.",
                        color = Color(0xFFFF8A80), fontSize = 14.sp
                    )
                }
            }
        }
    }
}

/**
 * Фоновая музыка: с устройства, из папки на хранилище или интернет-радио.
 * Громкость по умолчанию невысокая — это фон под фотографии, а не плеер.
 */
@Composable
private fun MusicCard(
    settings: SlideshowSettings,
    nowPlaying: String?,
    onMode: (String) -> Unit,
    onBrowse: () -> Unit,
    onUrl: (String) -> Unit,
    onVolume: (Int) -> Unit,
    folders: List<String> = emptyList(),
    onLoadFolders: () -> Unit = {},
    onDeviceFolder: (String) -> Unit = {}
) {
    var url by remember(settings.musicStreamUrl) { mutableStateOf(settings.musicStreamUrl) }
    var pickingFolder by remember { mutableStateOf(false) }
    val modes = listOf("off", "device", "smb", "stream")
    fun label(m: String) = when (m) {
        "device" -> "Музыка с устройства"
        "smb" -> "Папка на сетевом хранилище"
        "stream" -> "Интернет-радио"
        else -> "Выключена"
    }

    RowCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Фоновая музыка", color = Color.White, fontSize = 20.sp)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                modes.forEach { m ->
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .focusHighlight(RoundedCornerShape(10.dp))
                            .background(
                                if (m == settings.musicMode) Color(0xFF2E4A7A) else Color(0xFF1B1E22),
                                RoundedCornerShape(10.dp)
                            )
                            .clickable { onMode(m) }
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Text(label(m), color = Color.White, fontSize = 18.sp)
                    }
                }
            }

            when (settings.musicMode) {
                "smb" -> {
                    Text(
                        "Папка: " + settings.musicSmbFolder.ifBlank { "не выбрана" } +
                            " (внутри общей папки, выбранной для фотографий)",
                        color = Color.White.copy(alpha = 0.7f), fontSize = 16.sp
                    )
                    FrameButton(onClick = onBrowse) { Text("Выбрать папку с музыкой") }
                }
                "stream" -> {
                    Text("Готовые станции — спокойная музыка, без регистрации:",
                        color = Color.White.copy(alpha = 0.7f), fontSize = 15.sp)
                    com.fotoframe.engine.MusicPlayer.PRESETS.forEach { (name, note, presetUrl) ->
                        val active = presetUrl == settings.musicStreamUrl
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .focusHighlight(RoundedCornerShape(10.dp))
                                .background(
                                    if (active) Color(0xFF2E4A7A) else Color(0xFF1B1E22),
                                    RoundedCornerShape(10.dp)
                                )
                                .clickable { url = presetUrl; onUrl(presetUrl) }
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            Column {
                                Text(name, color = Color.White, fontSize = 17.sp)
                                Text(note, color = Color.White.copy(alpha = 0.5f), fontSize = 13.sp)
                            }
                        }
                    }
                    LabeledField("Или свой адрес потока", "https://…/stream.mp3", url) { url = it }
                    FrameButton(onClick = { onUrl(url) }) { Text("Сохранить адрес") }
                    Text(
                        "Прямая ссылка на поток (mp3 или aac), http или https. Страницы сайтов и " +
                            "плейлисты .m3u не подходят. Адреса станций иногда меняются — если " +
                            "станция молчит, проверьте её адрес на сайте.",
                        color = Color.White.copy(alpha = 0.45f), fontSize = 13.sp
                    )
                }
                "device" -> {
                    Text(
                        "Папка: " + settings.musicDeviceFolder.ifBlank { "вся музыка на устройстве" },
                        color = Color.White.copy(alpha = 0.7f), fontSize = 16.sp
                    )
                    FrameButton(onClick = { onLoadFolders(); pickingFolder = !pickingFolder }) {
                        Text(if (pickingFolder) "Свернуть список папок" else "Выбрать папку")
                    }
                    if (pickingFolder) {
                        val options = listOf("") + folders
                        if (folders.isEmpty()) {
                            Text(
                                "Папок не видно: либо музыки на устройстве нет, либо ещё нет " +
                                    "разрешения на аудио, либо Android старше 10 — тогда играет всё.",
                                color = Color.White.copy(alpha = 0.5f), fontSize = 14.sp
                            )
                        }
                        options.forEach { f ->
                            val active = f == settings.musicDeviceFolder
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .focusHighlight(RoundedCornerShape(10.dp))
                                    .background(
                                        if (active) Color(0xFF2E4A7A) else Color(0xFF1B1E22),
                                        RoundedCornerShape(10.dp)
                                    )
                                    .clickable { onDeviceFolder(f); pickingFolder = false }
                                    .padding(horizontal = 16.dp, vertical = 10.dp)
                            ) {
                                Text(f.ifBlank { "Вся музыка" }, color = Color.White, fontSize = 17.sp)
                            }
                        }
                    }
                    Text(
                        "Понадобится разрешение на доступ к аудио.",
                        color = Color.White.copy(alpha = 0.45f), fontSize = 13.sp
                    )
                }
            }

            if (settings.musicMode != "off") {
                val v = settings.musicVolume
                StepperRow(
                    title = "Громкость",
                    caption = "Музыка — фон под фотографии, не плеер: обычно хватает 30–50%",
                    value = "$v%",
                    onPrev = { onVolume((v - 10).coerceAtLeast(0)) },
                    onNext = { onVolume((v + 10).coerceAtMost(100)) }
                )
                Text(
                    if (nowPlaying.isNullOrBlank()) "Сейчас ничего не играет" else "Сейчас: $nowPlaying",
                    color = Color.White.copy(alpha = 0.55f), fontSize = 14.sp
                )
            }
        }
    }
}

/** «30 мин», «1 ч», «1 ч 30 мин», «2 ч». */
private fun refreshText(minutes: Int): String {
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h == 0 -> "$m мин"
        m == 0 -> "$h ч"
        else -> "$h ч $m мин"
    }
}

/** «59.94° с. ш., 30.31° в. д.» — со знаками сторон света, как привычно. */
private fun coordText(lat: Float, lon: Float): String {
    val ns = if (lat >= 0) "с. ш." else "ю. ш."
    val ew = if (lon >= 0) "в. д." else "з. д."
    return "%.2f° %s, %.2f° %s".format(java.util.Locale.US, kotlin.math.abs(lat), ns, kotlin.math.abs(lon), ew)
}

/**
 * Записи отключённого источника, оставшиеся в индексе. В показ они не
 * идут, но раздувают счётчики; удаляются в два нажатия.
 */
@Composable
private fun SourceLeftovers(
    configured: Boolean,
    count: Int,
    title: String,
    onRemove: () -> Unit
) {
    if (configured || count == 0) return
    var armed by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Источник отключён, но в индексе осталось $count снимков $title. В показ они " +
                "не идут; удалите их, если не собираетесь подключать источник снова.",
            color = Color.White.copy(alpha = 0.55f), fontSize = 15.sp
        )
        if (armed) {
            FlowButtons {
                FrameButton(onClick = { armed = false }) { Text("Нет, оставить") }
                FrameButton(onClick = { armed = false; onRemove() }) { Text("Да, удалить из индекса") }
            }
        } else {
            FrameButton(onClick = { armed = true }) { Text("Удалить снимки $title из индекса") }
        }
    }
}

/**
 * Скрытые с пульта снимки. Файлы на месте; «Вернуть» снимает пометку.
 */
@Composable
private fun HiddenPhotosCard(
    hidden: List<Photo>,
    onUnhide: (Long) -> Unit,
    onUnhideAll: () -> Unit,
    onDeleteHidden: () -> Unit
) {
    // Удаление файлов — в два нажатия: кнопка сперва превращается в
    // подтверждение. Одного случайного нажатия на пульте мало.
    var armed by remember { mutableStateOf(false) }

    RowCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    "Скрытые снимки" + if (hidden.isNotEmpty()) " (${hidden.size})" else "",
                    color = Color.White, fontSize = 20.sp
                )
                if (hidden.isNotEmpty()) {
                    FrameButton(onClick = onUnhideAll) { Text("Вернуть все") }
                }
            }
            Text(
                "Кнопка «Меню» на пульте открывает меню над кадром, где снимок можно скрыть " +
                    "или сразу удалить. Скрытие файл не трогает.",
                color = Color.White.copy(alpha = 0.55f), fontSize = 15.sp
            )

            if (hidden.isNotEmpty()) {
                if (armed) {
                    Text(
                        "Убрать ${hidden.size} файлов из хранилища? С сетевой папки они " +
                            "переедут в «${com.fotoframe.source.SmbSource.TRASH_DIR}», с Яндекс.Диска и Диска — " +
                            "в их Корзины. Снимки с самого устройства пропускаются: " +
                            "система требует подтверждать каждый отдельно, их удаляйте с кадра.",
                        color = Color(0xFFFF8A80), fontSize = 15.sp
                    )
                    FlowButtons {
                        FrameButton(onClick = { armed = false }) { Text("Нет, оставить") }
                        FrameButton(onClick = { armed = false; onDeleteHidden() }) {
                            Text("Да, убрать из хранилища")
                        }
                    }
                } else {
                    FrameButton(onClick = { armed = true }) { Text("Удалить скрытые с хранилища") }
                }
            }
            if (hidden.isEmpty()) {
                Text("Пока ничего не скрыто", color = Color.White.copy(alpha = 0.4f), fontSize = 15.sp)
            }
            hidden.forEach { photo ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(photo.displayName, color = Color.White, fontSize = 16.sp)
                        Text(
                            listOfNotNull(photo.albumName, sourceTitle(photo.sourceId))
                                .joinToString(" · "),
                            color = Color.White.copy(alpha = 0.5f), fontSize = 13.sp
                        )
                    }
                    FrameButton(onClick = { onUnhide(photo.id) }) { Text("Вернуть") }
                }
            }
        }
    }
}

private fun sourceTitle(sourceId: String): String = when (sourceId) {
    "local" -> "Устройство"
    "yandex" -> "Яндекс.Диск"
    "smb" -> "Сетевая папка"
    "nc" -> "Диск"
    else -> sourceId
}

@Composable
private fun RowCard(content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1B1E22)),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(Modifier.padding(20.dp)) { content() }
    }
}

/**
 * Шаг «минус / плюс». Все числовые настройки сделаны так, а не ползунком:
 * ползунок Material 3 на пульте с D-pad ведёт себя ненадёжно, а две кнопки
 * работают везде.
 */
@Composable
private fun StepperRow(
    title: String,
    value: String,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    caption: String? = null
) {
    RowCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = Color.White, fontSize = 20.sp)
            if (caption != null) Text(caption, color = Color(0xFFB8C5D7), fontSize = 16.sp)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                FrameButton(onClick = onPrev) { Text("−", fontSize = 24.sp) }
                Text(value, color = Color.White, fontSize = 20.sp, modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                FrameButton(onClick = onNext) { Text("+", fontSize = 24.sp) }
            }
        }
    }
}

/** 2.2: время показа для одних дней: один или два промежутка, шаг — четверть часа. */
@Composable
private fun ShowTimes(days: String, spans: List<com.fotoframe.data.prefs.ShowSpan>, onChange: (List<com.fotoframe.data.prefs.ShowSpan>) -> Unit) {
    fun put(i: Int, span: com.fotoframe.data.prefs.ShowSpan) = onChange(spans.mapIndexed { n, old -> if (n == i) span else old })
    spans.forEachIndexed { i, span ->
        val which = if (spans.size > 1) "$days, ${i + 1}-й показ" else days
        TimeRow("$which: начало", span.from) { put(i, span.copy(from = it)) }
        TimeRow("$which: конец", span.to) { put(i, span.copy(to = it)) }
    }
    SwitchRow("$days: второй показ за день", "Например, утром 08:00–09:00 и вечером 19:00–23:45", spans.size > 1) { on ->
        onChange(if (on) spans + com.fotoframe.data.prefs.ShowSpan(19 * 60, 23 * 60) else spans.take(1))
    }
}

/** Время с пульта: час и четверть часа отдельными кнопками, иначе до нужного времени десятки нажатий. */
@Composable
private fun TimeRow(title: String, minutes: Int, onSet: (Int) -> Unit) {
    RowCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("$title — ${com.fotoframe.data.prefs.ShowSpan.clock(minutes)}", color = Color.White, fontSize = 20.sp)
            FlowButtons {
                for ((label, step) in listOf("− час" to -60, "− 15 мин" to -15, "+ 15 мин" to 15, "+ час" to 60)) {
                    FrameButton(onClick = { onSet((minutes + step).mod(com.fotoframe.data.prefs.ShowSpan.DAY)) }) { Text(label) }
                }
            }
        }
    }
}

@Composable
private fun <T> ChoiceRow(
    title: String,
    options: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit
) {
    RowCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, color = Color.White, fontSize = 20.sp)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.chunked(2).forEach { rowItems ->
                    FlowButtons {
                        rowItems.forEach { option ->
                            val active = option == selected
                            Box(
                                Modifier.heightIn(min = 50.dp)
                                    .focusHighlight(RoundedCornerShape(8.dp))
                                    .background(
                                        if (active) Color(0xFF3D6FE0) else Color(0xFF262A2F),
                                        RoundedCornerShape(8.dp)
                                    )
                                    .clickable { onSelect(option) }
                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                            ) {
                                Text(
                                    labelOf(option),
                                    color = if (active) Color.White else Color.White.copy(alpha = 0.7f),
                                    fontSize = 16.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    RowCard { ToggleLine(title, subtitle, checked, onChange = onChange) }
}

/**
 * Строка с переключателем. Фокус и нажатие — у всей строки, а не у
 * самого переключателя: пульт ищет следующий элемент по прямой вниз и
 * вверх, и переключатель у правого края, под которым ничего нет,
 * пропускался — включить его стрелками было нельзя. Так было с
 * «Исходными файлами» Яндекс.Диска под кнопкой «Очистить».
 */
@Composable
private fun ToggleLine(
    title: String,
    subtitle: String?,
    checked: Boolean,
    titleSize: Int = 20,
    onChange: (Boolean) -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .border(
                2.dp,
                if (focused) Color.White.copy(alpha = 0.8f) else Color.Transparent,
                RoundedCornerShape(8.dp)
            )
            .toggleable(
                value = checked,
                interactionSource = interaction,
                indication = null,
                role = Role.Switch,
                onValueChange = onChange
            )
            .heightIn(min = 52.dp)
            .padding(6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = Color.White, fontSize = titleSize.sp)
            if (subtitle != null) {
                Text(subtitle, color = Color.White.copy(alpha = 0.55f), fontSize = 14.sp)
            }
        }
        // Сам переключатель — только картинка: нажатие ловит строка.
        Switch(checked = checked, onCheckedChange = null)
    }
}

/**
 * Автозапуск. С Android 10 открыть окно после включения можно только с
 * правом «поверх других приложений» — проверяем и объясняем, как выдать.
 */
@Composable
private fun AutostartCard(enabled: Boolean, onChange: (Boolean) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val needsOverlay = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q &&
        !android.provider.Settings.canDrawOverlays(context)
    RowCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ToggleLine(
                "Запускать при включении",
                "Рамка открывается сама после включения или перезагрузки. Часть прошивок " +
                    "это запрещает — тогда выберите рамку экранной заставкой",
                enabled,
                onChange = onChange
            )
            if (enabled && needsOverlay) {
                Text(
                    "Нужно право «Поверх других приложений» — без него Android не даст рамке " +
                        "открыться после включения. Выдайте его кнопкой ниже, а если на приставке " +
                        "такого пункта нет — с компьютера:\n" +
                        "adb shell appops set com.fotoframe SYSTEM_ALERT_WINDOW allow",
                    color = Color(0xFFFFCC80), fontSize = 14.sp
                )
                FrameButton(onClick = {
                    val intent = android.content.Intent(
                        android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:" + context.packageName)
                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    try {
                        context.startActivity(intent)
                    } catch (e: Exception) {
                        android.widget.Toast.makeText(
                            context,
                            "На этой приставке такого экрана нет — выдайте право командой adb",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                }) { Text("Выдать право") }
            }
        }
    }
}

/** Шаги задержки подписи, секунды. */
private val DELAY_STEPS = listOf(0, 3, 5, 10, 15, 20, 30, 45, 60, 90, 120)

private fun nextDelay(v: Int): Int = DELAY_STEPS.firstOrNull { it > v } ?: DELAY_STEPS.last()
private fun prevDelay(v: Int): Int = DELAY_STEPS.lastOrNull { it < v } ?: 0

/**
 * ПИН-код на вход в настройки — для рамки на стене или планшета, до
 * которого дотягиваются дети. Цифры с пульта или экранной клавиатуры.
 */
@Composable
private fun PinCard(pin: String, onSave: (String) -> Unit) {
    var draft by remember(pin) { mutableStateOf("") }
    RowCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("ПИН-код на настройки", color = Color.White, fontSize = 20.sp)
            Text(
                if (pin.isBlank()) "Не задан: настройки открываются без кода"
                else "Задан. Без него настройки не откроются. Забыли — переустановите приложение " +
                    "или сбросьте его данные в настройках Android",
                color = Color.White.copy(alpha = 0.55f), fontSize = 15.sp
            )
            LabeledField("Новый код, от 4 до 8 цифр", "", draft, isPassword = true) { v ->
                draft = v.filter { it.isDigit() }.take(8)
            }
            FlowButtons {
                FrameButton(onClick = { onSave(draft) }, enabled = draft.length >= 4) {
                    Text(if (pin.isBlank()) "Задать код" else "Сменить код")
                }
                if (pin.isNotBlank()) {
                    FrameButton(onClick = { onSave("") }) { Text("Снять код") }
                }
            }
        }
    }
}

private fun orderLabel(order: PhotoOrder): String = when (order) {
    PhotoOrder.RANDOM -> "Случайно"
    PhotoOrder.RANDOM_RECENT_FIRST -> "Случайно, новые чаще"
    PhotoOrder.NEWEST_FIRST -> "От новых к старым"
    PhotoOrder.OLDEST_FIRST -> "От старых к новым"
}

private fun fitLabel(mode: FitMode): String = when (mode) {
    FitMode.FIT_BLUR -> "Целиком, размытый фон"
    FitMode.FIT_BLACK -> "Целиком, чёрные поля"
    FitMode.FILL -> "Во весь экран"
    FitMode.KEN_BURNS -> "Во весь экран с наездом"
}

/** 1.3: подписи рам. */
private fun frameLabel(f: com.fotoframe.data.prefs.FrameStyle): String = when (f) {
    com.fotoframe.data.prefs.FrameStyle.NONE -> "Без рамы"
    com.fotoframe.data.prefs.FrameStyle.GOLD -> "Золотой багет"
    com.fotoframe.data.prefs.FrameStyle.DARK_WOOD -> "Тёмное дерево"
    com.fotoframe.data.prefs.FrameStyle.LIGHT_WOOD -> "Светлое дерево"
    com.fotoframe.data.prefs.FrameStyle.BLACK -> "Узкая чёрная"
    com.fotoframe.data.prefs.FrameStyle.WHITE -> "Узкая белая"
}

private fun widthLabel(w: com.fotoframe.data.prefs.FrameWidth, end: String): String = when (w) {
    com.fotoframe.data.prefs.FrameWidth.NARROW -> "Узк$end"
    com.fotoframe.data.prefs.FrameWidth.MEDIUM -> if (end == "ая") "Средняя" else "Среднее"
    com.fotoframe.data.prefs.FrameWidth.WIDE -> "Широк$end"
}

private fun cornerLabel(c: com.fotoframe.data.prefs.ScreenCorner): String = when (c) {
    com.fotoframe.data.prefs.ScreenCorner.TOP_LEFT -> "Вверху слева"
    com.fotoframe.data.prefs.ScreenCorner.TOP_RIGHT -> "Вверху справа"
    com.fotoframe.data.prefs.ScreenCorner.BOTTOM_LEFT -> "Внизу слева"
    com.fotoframe.data.prefs.ScreenCorner.BOTTOM_RIGHT -> "Внизу справа"
}

/** 2.1: размер надписи, шаг 10 %; у крупных часов — 25 %, иначе до 400 % долго нажимать. */
@Composable
private fun SizeRow(title: String, scale: Float, caption: String? = null, onSet: (Float) -> Unit) {
    val percent = (scale * 100).roundToInt()
    StepperRow(
        title = title, caption = caption, value = "$percent%",
        onPrev = { onSet((if (percent > 200) percent - 25 else percent - 10) / 100f) },
        onNext = { onSet((if (percent >= 200) percent + 25 else percent + 10) / 100f) }
    )
}

/** 1.3: сколько секунд видна погода. */
private val WEATHER_SHOW_STEPS = listOf(0, 10, 15, 20, 30, 45, 60)

/** 1.3: обновления с GitHub — версия, «Проверить сейчас», автопроверка раз в день. */
/**
 * 1.4: автообновление списка снимков. Фоновый обход сам добавляет новые файлы и убирает пропавшие
 * (кроме случая, когда пропало подозрительно много — тогда нужна кнопка «удалить пропавшие»).
 */
@Composable
private fun AutoIndexCard(settings: SlideshowSettings, onEdit: (suspend SettingsStore.() -> Unit) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val store = (context.applicationContext as com.fotoframe.App).settingsStore
    val last by store.lastIndex.collectAsState(initial = 0L to null)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ChoiceRow(
            "Обновлять список фотографий сам",
            com.fotoframe.data.prefs.INDEX_EVERY_CHOICES,
            settings.indexEveryHours,
            { h -> when (h) { 0 -> "Только вручную"; 1 -> "Каждый час"; 24 -> "Раз в сутки"; else -> "Раз в $h часов" } }
        ) { h -> onEdit { setIndexEveryHours(h) } }
        val (at, note) = last
        Text(
            (if (at <= 0L) "Список ещё не обновлялся"
            else "Последнее обновление: " + lastIndexWhen(at) + (note?.let { " ($it)" } ?: "")) +
                ". Рамка сама находит новые снимки и убирает удалённые; ночью, в часы сна экрана, не обновляет",
            color = Color.White.copy(alpha = 0.6f), fontSize = 15.sp,
            modifier = Modifier.padding(horizontal = 8.dp)
        )
    }
}

/** «сегодня 14:05», «вчера 09:30», «28.11 18:00». */
private fun lastIndexWhen(at: Long): String {
    val day = java.util.Calendar.getInstance().apply { timeInMillis = at }
    val today = java.util.Calendar.getInstance()
    val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(at))
    val sameYear = day.get(java.util.Calendar.YEAR) == today.get(java.util.Calendar.YEAR)
    val dd = today.get(java.util.Calendar.DAY_OF_YEAR) - day.get(java.util.Calendar.DAY_OF_YEAR)
    return when {
        sameYear && dd == 0 -> "сегодня $time"
        sameYear && dd == 1 -> "вчера $time"
        else -> java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.getDefault()).format(java.util.Date(at))
    }
}

@Composable
private fun UpdatesCard() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var auto by remember { mutableStateOf(com.fotoframe.engine.Updater.auto(context)) }
    var result by remember { mutableStateOf<String?>(null) }
    RowCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Обновления — версия ${com.fotoframe.engine.Updater.current(context)}", color = Color.White, fontSize = 20.sp)
            Text("Новые версии приходят с GitHub: раз в день рамка проверяет и предлагает обновиться",
                color = Color.White.copy(alpha = 0.55f), fontSize = 15.sp)
            FrameButton(onClick = {
                result = "Проверяю…"
                scope.launch {
                    result = when (com.fotoframe.engine.Updater.checkNow(context)) {
                        true -> null
                        false -> "Установлена последняя версия"
                        null -> "Нет связи с GitHub"
                    }
                }
            }) { Text("Проверить обновления") }
            result?.let { Text(it, color = Color.White.copy(alpha = 0.75f), fontSize = 15.sp) }
            ToggleLine("Проверять раз в день", null, auto, onChange = { v -> auto = v; com.fotoframe.engine.Updater.setAuto(context, v) })
        }
    }
}
