package com.fotoframe.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import com.fotoframe.data.db.Photo
import com.fotoframe.data.prefs.ScreenCorner
import com.fotoframe.data.prefs.SlideshowSettings
import com.fotoframe.data.prefs.weatherAt
import com.fotoframe.data.prefs.Transition
import com.fotoframe.engine.ActionMenu
import com.fotoframe.engine.SlideshowState
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SlideshowScreen(
    state: SlideshowState,
    onLongPress: () -> Unit = {},
    onTap: () -> Unit = {},
    /** Выбран пункт меню действий пальцем. */
    onMenuPick: (Int) -> Unit = {},
    onMenuClose: () -> Unit = {},
    onSwipeNext: () -> Unit = {},
    onSwipePrev: () -> Unit = {},
    onPinchIn: () -> Unit = {},
    onPinchOut: () -> Unit = {},
    /** 1.8: сдвиг увеличенного кадра пальцем (доли хода, как у стрелок пульта). */
    onDragPan: (Float, Float) -> Unit = { _, _ -> },
    onLoadError: (photoId: Long) -> Unit = {},
    onLoadSuccess: (photoId: Long) -> Unit = {},
    /** Ролик доиграл. */
    onVideoEnded: (photoId: Long) -> Unit = {},
    /** Ролик не открылся или оборвался; unsupported — формат не играется вовсе. */
    onVideoError: (photoId: Long, unsupported: Boolean) -> Unit = { _, _ -> },
    /** Плеер узнал длительность ролика. */
    onVideoDuration: (photoId: Long, ms: Long) -> Unit = { _, _ -> },
    /** Ролики без звука — в заставке, которая включается сама, в том числе ночью. */
    videoMuted: Boolean = false,
    modifier: Modifier = Modifier
) {
    // pointerInput(Unit) живёт весь показ — текущий масштаб и обработчик берём через UpdatedState
    val tapNow = androidx.compose.runtime.rememberUpdatedState(onTap)
    val zoomNow = androidx.compose.runtime.rememberUpdatedState(state.zoom)
    val onDragPanNow = androidx.compose.runtime.rememberUpdatedState(onDragPan)
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(state.menu != null, state.sleeping) {
                if (state.menu != null || state.sleeping) return@pointerInput
                detectTapGestures(
                    onLongPress = { onLongPress() },
                    onTap = { tapNow.value() }
                )
            }
            // Приложение писалось под пульт, но его ставят и на планшеты.
            // Свайп листает как стрелки, щипок работает как каналы +/−.
            //
            // Оба жеста в одном обработчике намеренно. Готовый
            // распознаватель щипка реагирует и на движение одним пальцем
            // и забирает событие себе, поэтому рядом с ним свайп не
            // срабатывал вовсе. Здесь пальцы считаются вручную: один —
            // листание, два — масштаб.
            .pointerInput(state.menu != null, state.sleeping) {
                if (state.menu != null || state.sleeping) return@pointerInput
                val swipeThreshold = SWIPE_THRESHOLD_DP.dp.toPx()
                val slop = viewConfiguration.touchSlop

                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)

                    var pan = 0f
                    var travel = 0f
                    var zoomAcc = 1f
                    var maxPointers = 1
                    var pressed = true
                    var panned = false

                    while (pressed) {
                        val event = awaitPointerEvent()
                        val active = event.changes.count { it.pressed }
                        maxPointers = maxOf(maxPointers, active)

                        if (active >= 2) {
                            // Щипок отдаёт коэффициент около единицы на
                            // каждое движение; ступень меняем, когда
                            // накопится заметное изменение, иначе масштаб
                            // проскакивает все ступени за один жест.
                            zoomAcc *= event.calculateZoom()
                            when {
                                zoomAcc >= PINCH_STEP -> { onPinchIn(); zoomAcc = 1f }
                                zoomAcc <= 1f / PINCH_STEP -> { onPinchOut(); zoomAcc = 1f }
                            }
                            event.changes.forEach { it.consume() }
                        } else if (maxPointers == 1) {
                            val d = event.calculatePan()
                            pan += d.x
                            travel += kotlin.math.abs(d.x) + kotlin.math.abs(d.y)
                            // 1.8: увеличенный кадр палец двигает, а не листает. Перевод пикселей в доли хода —
                            // как в panOffset (SlideImage): от края до края кадра pan меняется на 2.
                            val z = zoomNow.value
                            if (z > 1.001f && (panned || travel > slop)) {
                                panned = true
                                onDragPanNow.value(
                                    -d.x / (size.width * (z - 1f) / 2f),
                                    -d.y / (size.height * (z - 1f) / 2f)
                                )
                            }
                            // 1.8: движение дальше «дрожания» — это жест, а не касание: помечаем, иначе
                            // соседний detectTapGestures считал свайп касанием и переключал паузу.
                            if (travel > slop) event.changes.forEach { it.consume() }
                        }

                        pressed = event.changes.any { it.pressed }
                    }

                    // Вторым пальцем это был масштаб, листать не надо; двигали увеличенный кадр — тоже.
                    if (maxPointers == 1 && !panned) {
                        when {
                            pan <= -swipeThreshold -> onSwipeNext()
                            pan >= swipeThreshold -> onSwipePrev()
                        }
                    }
                }
            }
    ) {
        if (!state.running) return@Box
        // 1.3: ночь по расписанию экрана — чёрный экран, по желанию тусклые часы (тоже сдвигаются от выгорания)
        if (state.sleeping) {
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onLongPress = { onLongPress() }) })
            val drift = burnInDrift(state.settings.burnInShift)
            if (state.settings.sleepClock) SleepClock(Modifier.align(Alignment.Center).offset(drift.first * 6, drift.second * 6))
            return@Box
        }

        val slide = state.current

        if (slide == null) {
            EmptyState(state.message)
            // 1.6: меню (с «Настройками») — и на пустом экране
            state.menu?.let {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.45f))
                        .pointerInput(state.menu) { detectTapGestures(onTap = { onMenuClose() }) }
                )
                ActionMenuOverlay(it, onMenuPick, Modifier.align(Alignment.Center))
            }
            return@Box
        }

        // Случайный эффект разыгрывается один раз на кадр: вход нового
        // и выход старого используют одну и ту же пару анимаций.
        val resolvedTransition = remember(slide.photo.id) {
            Transitions.concrete(state.settings.transition)
        }

        // 2.2: своё фото стены лежит под кадрами и не двигается: меняются только рамы, как на настоящей стене.
        val wallPhoto = state.settings.wallColor == com.fotoframe.data.prefs.WallColor.PHOTO
        // Кадрам без рамы стена не нужна: при растворении она просвечивала бы между ними.
        if (wallPhoto) {
            val shown = frameLook(state.settings, isArt(slide.photo)).frames(slide, 1f)
            val alpha by androidx.compose.animation.core.animateFloatAsState(if (shown) 1f else 0f,
                androidx.compose.animation.core.tween(state.settings.transitionMillis), label = "wall")
            Wall(state.settings.wallColor, state.settings.wallPhoto, Modifier.graphicsLayer { this.alpha = alpha })
        }

        AnimatedContent(
            targetState = slide,
            transitionSpec = {
                Transitions.enterFor(resolvedTransition, state.settings.transitionMillis)
                    .togetherWith(
                        Transitions.exitFor(resolvedTransition, state.settings.transitionMillis)
                    )
            },
            label = "slide"
        ) { target ->
            // Увеличение относится только к кадру на экране; уходящему
            // кадру в анимации перехода оно не передаётся.
            val isCurrent = target.photo.id == slide.photo.id
            val effect = transitionEffect(resolvedTransition, state.settings.transitionMillis)
            val flash = flashAlpha(resolvedTransition, state.settings.transitionMillis)

            val look = frameLook(state.settings, art = isArt(target.photo))
            val zoom = if (isCurrent) state.zoom else 1f
            // Кадр во весь экран стену закрывает: у снимка «целиком» поля остаются чёрными.
            val cover = if (wallPhoto && !look.frames(target, zoom)) Modifier.background(Color.Black) else Modifier

            Box(effect.then(cover)) {
            if (target.photo.isVideo) {
                // Уходящий ролик в анимации перехода стоит на паузе и без
                // звука — иначе на полсекунды звучали бы два ролика сразу.
                VideoSlide(
                    uri = target.displayUrl,
                    paused = !isCurrent || state.paused || state.menu != null,
                    muted = videoMuted || !isCurrent,
                    onEnded = { onVideoEnded(target.photo.id) },
                    onError = { unsupported -> onVideoError(target.photo.id, unsupported) },
                    title = target.photo.displayName,
                    onDuration = { ms -> if (isCurrent) onVideoDuration(target.photo.id, ms) }
                )
            } else SlideImage(
                slide = target,
                fitMode = state.settings.fitMode,
                faceFocus = state.settings.faceFocus,
                fitFaceZoom = state.settings.fitFaceZoom,
                portraitFitWhole = state.settings.portraitFitWhole,
                intervalMillis = state.settings.intervalSeconds * 1000,
                zoomStrength = state.settings.zoomStrength,
                backdropSaturation = state.settings.backdropSaturation,
                zoomPace = state.settings.zoomPace,
                zoomWithoutFace = state.settings.zoomWithoutFace,
                zoom = zoom,
                panX = if (isCurrent) state.panX else 0f,
                panY = if (isCurrent) state.panY else 0f,
                onLoadError = { onLoadError(target.photo.id) },
                onLoadSuccess = { onLoadSuccess(target.photo.id) },
                look = look,
                // Круг и шторка открывают новый кадр поверх старого — ему нужна своя стена, чтобы закрыть прежнюю раму.
                ownWall = !wallPhoto || resolvedTransition == Transition.CIRCLE || resolvedTransition == Transition.WIPE
            )
            if (flash > 0.01f) {
                Box(Modifier.matchParentSize().background(Color.White.copy(alpha = flash)))
            }
            }
        }

        // 1.3: защита OLED от выгорания — надписи раз в несколько минут чуть сдвигаются
        val drift = burnInDrift(state.settings.burnInShift)
        CompositionLocalProvider(LocalTint provides Color(state.settings.textTint.argb)) {
            Captions(state, Modifier.offset(drift.first, drift.second))
        }

        // Верхние углы могут быть заняты надписями — тогда значки и сообщения встают посередине.
        val busy = busyCorners(state)
        val badgeAt = if (ScreenCorner.TOP_RIGHT in busy) Alignment.TopCenter else Alignment.TopEnd
        // 2.2: у увеличенного кадра одна подсказка. Значок паузы стоял в том же углу поверх неё, и OK сейчас
        // возвращает обычный размер, а не продолжает показ.
        if (state.zoomed) ZoomBadge(state.zoom, Modifier.align(badgeAt))
        // Пауза без значка выглядит как зависшая рамка — так и было:
        // случайное нажатие OK останавливало показ, и понять это было
        // невозможно.
        else if (state.paused || state.inHistory) {
            PauseBadge(state.inHistory, Modifier.align(badgeAt))
        }

        // Сообщение поверх кадра — например, что снимки не загружаются.
        // Без кадра оно показывается в EmptyState.
        state.message?.let { Notice(it, Modifier.align(if (ScreenCorner.TOP_LEFT in busy) Alignment.Center else Alignment.TopStart)) }

        state.menu?.let {
            // Затемнение под меню: касание мимо пунктов закрывает его,
            // как «Назад» на пульте. Заодно перехватывает жесты, чтобы
            // под открытым меню не листались кадры.
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .pointerInput(state.menu) {
                        detectTapGestures(onTap = { onMenuClose() })
                    }
            )
            ActionMenuOverlay(it, onMenuPick, Modifier.align(Alignment.Center))
        }
    }
}

private fun frameLook(s: SlideshowSettings, art: Boolean) = FrameLook(
    frame = if (art) s.frameArt else s.framePhotos,
    mat = if (art) s.matArt else s.matPhotos,
    frameWidth = s.frameWidth, matWidth = s.matWidth, margin = s.wallMargin, wall = s.wallColor, wallPhoto = s.wallPhoto, pair = s.pairFrame
)

private fun isArt(photo: Photo) = photo.sourceId in com.fotoframe.source.MUSEUM_SOURCES

/** Есть ли что написать о снимке при таких настройках. */
private fun hasCaption(photo: Photo, s: SlideshowSettings): Boolean =
    if (isArt(photo)) s.showArtCaption
    else (s.showPhotoDate && photo.takenAtExact) || (s.showLocation && !photo.placeName.isNullOrBlank()) || s.showFileName

/** Снимки, сведения о которых стоят в углу [corner]. У пары подпись каждого — на его стороне экрана. */
private fun captionsAt(corner: ScreenCorner, state: SlideshowState): List<Photo> {
    val slide = state.current ?: return emptyList()
    val at = state.settings.captionCorner
    val here = if (!slide.isPair) { if (corner == at) slide.photo else null } else when (corner) {
        at.side(right = false) -> slide.photo
        at.side(right = true) -> slide.second
        else -> null
    }
    return listOfNotNull(here?.takeIf { hasCaption(it, state.settings) })
}

private fun clockAt(corner: ScreenCorner, s: SlideshowSettings) = (s.showClock || s.showDate) && s.clockCorner == corner

private fun busyCorners(state: SlideshowState): Set<ScreenCorner> = ScreenCorner.entries.filterTo(HashSet()) {
    clockAt(it, state.settings) || (state.weather != null && state.settings.weatherAt() == it) || captionsAt(it, state).isNotEmpty()
}

/**
 * 2.1: надписи поверх кадра по углам. У часов с датой, погоды и сведений о снимке свой угол; те, что попали в
 * один, стоят столбиком в этом порядке: сначала про «сейчас», потом про «тогда». Город погоды — в её же строке,
 * иначе место съёмки, стоящее следом, читалось как место погоды («+15°, облачно» и под ним «Южное»).
 */
@Composable
private fun BoxScope.Captions(state: SlideshowState, modifier: Modifier) {
    val s = state.settings
    val pair = state.current?.isPair == true
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        // Просыпаемся по границе минуты: часы переключаются точно,
        // а не с опозданием до десяти секунд.
        while (true) {
            val t = System.currentTimeMillis()
            now = t
            delay(60_000 - t % 60_000 + 50)
        }
    }
    BoxWithConstraints(Modifier.matchParentSize()) {
        val fullW = maxWidth
        for (corner in ScreenCorner.entries) {
            val clock = clockAt(corner, s)
            val weather = state.weather?.takeIf { s.weatherAt() == corner }
            val photos = captionsAt(corner, state)
            if (!clock && weather == null && photos.isEmpty()) continue
            val across = corner.side(!corner.right)
            val textAcross = captionsAt(across, state).isNotEmpty()
            val acrossBusy = textAcross || clockAt(across, s) || (state.weather != null && s.weatherAt() == across)

            Column(
                modifier = Modifier
                    .align(when (corner) {
                        ScreenCorner.TOP_LEFT -> Alignment.TopStart
                        ScreenCorner.TOP_RIGHT -> Alignment.TopEnd
                        ScreenCorner.BOTTOM_LEFT -> Alignment.BottomStart
                        ScreenCorner.BOTTOM_RIGHT -> Alignment.BottomEnd
                    })
                    .then(modifier)
                    .padding(40.dp),
                horizontalAlignment = if (corner.right) Alignment.End else Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (clock && s.showClock) {
                    // Очень крупные часы на узком экране не должны выйти за край: «00:00» — около 2,75 ширины буквы.
                    val fit = (fullW - 80.dp).value / (2.75f * CLOCK_SP * LocalDensity.current.fontScale)
                    Scaled(minOf(s.clockScale, fit)) {
                        Text(text = timeFormat.format(Date(now)), fontSize = CLOCK_SP.sp, weight = FontWeight.Light, oneLine = true)
                    }
                }
                if (clock && s.showDate) Scaled(s.dateScale) {
                    Text(text = dateFormat.format(Date(now)).replaceFirstChar { it.uppercase() }, fontSize = 22.sp)
                }
                // Вместе с часами погода держится своей половины экрана, если напротив что-то написано;
                // в отдельном углу — как раньше, во всю ширину: строка с прогнозом длинная.
                if (weather != null) Scaled(s.weatherScale) {
                    Box(Modifier.widthIn(max = if (!clock) fullW else fullW * (if (pair || textAcross) HALF else WIDE) - 80.dp)) {
                        WeatherBlock(weather, s, now, end = corner.right)
                    }
                }
                for (photo in photos) {
                    if (clock || weather != null) Spacer(Modifier.height(14.dp))
                    Scaled(s.captionScale) {
                        PhotoCaption(photo, s, corner.right,
                            Modifier.widthIn(max = fullW * (if (pair || acrossBusy) HALF else WIDE) - 80.dp))
                    }
                }
            }
        }
    }
}

private const val CLOCK_SP = 64f

/** Доля ширины экрана под надписи одного угла: когда напротив пусто и когда нет. */
private const val WIDE = 0.75f
private const val HALF = 0.46f

/** 2.1: свой размер надписи: меняется только шрифт, отступы остаются. */
@Composable
private fun Scaled(scale: Float, content: @Composable () -> Unit) {
    val base = LocalDensity.current
    val scaled = remember(base, scale) { Density(base.density, base.fontScale * scale) }
    CompositionLocalProvider(LocalDensity provides scaled, content = content)
}

/** Сведения о снимке: дата съёмки, место и имя файла; у картины — автор, название и музей. */
@Composable
private fun PhotoCaption(photo: Photo, s: SlideshowSettings, end: Boolean, modifier: Modifier) {
    val ready = rememberCaptionShown(photo.id, s.captionDelaySeconds)
    val fade = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(FADE_MS))
    val align = if (end) Alignment.End else Alignment.Start
    // 2.2: перенесённая строка у правого снимка тоже прижата вправо
    val style = androidx.compose.material3.LocalTextStyle.current.copy(textAlign =
        if (end) androidx.compose.ui.text.style.TextAlign.End else androidx.compose.ui.text.style.TextAlign.Start)
    CompositionLocalProvider(androidx.compose.material3.LocalTextStyle provides style) {
    Column(modifier, horizontalAlignment = align, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (isArt(photo)) {
            // Картина: «Автор — Название, год» и музей. Подписи фото
            // (дата съёмки, место, имя файла) к картинам не относятся.
            androidx.compose.animation.AnimatedVisibility(ready, enter = fade) {
                Column(horizontalAlignment = align, verticalArrangement = Arrangement.spacedBy(4.dp)) { ArtCaption(photo, s.artRussian) }
            }
            return@Column
        }
        // Только настоящая дата съёмки: у файлов с сетевой папки до разбора
        // EXIF в takenAt лежит дата копирования, и её показывать не надо.
        if (s.showPhotoDate && photo.takenAtExact) {
            // 1.3: «В этот день» — к дате «3 года назад»
            val memory = if (s.memoriesShare > 0) com.fotoframe.engine.PhotoPicker.memoryLabel(
                photo.takenAt, photo.takenAtExact, s.memoriesWindowDays) else null
            Text(text = photoDateFormat.format(Date(photo.takenAt)) + (memory?.let { " · $it" } ?: ""), fontSize = 18.sp, alpha = 0.75f)
        }
        if (s.showLocation && !photo.placeName.isNullOrBlank()) {
            Text(text = photo.placeName, fontSize = 18.sp, alpha = 0.75f)
        }
        if (s.showFileName) {
            androidx.compose.animation.AnimatedVisibility(ready, enter = fade) {
                Text(text = fileTitle(photo.displayName), fontSize = 18.sp, alpha = 0.75f)
            }
        }
    }
    }
}

/**
 * Подпись появляется через [delaySeconds] после смены кадра — чтобы успеть
 * угадать автора картины или вспомнить, где снято. 0 — сразу.
 */
@Composable
private fun rememberCaptionShown(photoId: Long, delaySeconds: Int): Boolean {
    var shown by remember(photoId) { mutableStateOf(delaySeconds <= 0) }
    LaunchedEffect(photoId, delaySeconds) {
        if (delaySeconds > 0 && !shown) delay(delaySeconds * 1000L)
        shown = true
    }
    return shown
}

/** Подпись картины: первая строка — автор, название и год, вторая — музей. */
@Composable
private fun ArtCaption(photo: com.fotoframe.data.db.Photo, russian: Boolean = true) {
    // Ссылка вместо автора («значение неизвестно» в Викиданных) в подпись не идёт.
    val line = (if (russian) photo.captionRu ?: photo.displayName else photo.displayName)
        .replace(Regex("https?://\\S+(\\s+—\\s+)?"), "")
        .trim()
    Text(text = line, fontSize = 20.sp, alpha = 0.85f)
    photo.albumName?.takeIf { it.isNotBlank() && it != photo.displayName }?.let {
        Text(text = it, fontSize = 16.sp, alpha = 0.65f)
    }
}

/**
 * Имя файла в виде подписи: без расширения, подчёркивания — пробелами,
 * повторы пробелов схлопнуты. «Айвазовский_Девятый_вал.jpg» →
 * «Айвазовский Девятый вал».
 */
internal fun fileTitle(name: String): String =
    name.substringBeforeLast('.', name)
        .replace('_', ' ')
        .replace(Regex("\\s+"), " ")
        .trim()

/**
 * Меню действий над кадром. Управляется только с пульта: вверх/вниз —
 * выбор, OK — выполнить, «назад» — закрыть.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ActionMenuOverlay(
    menu: ActionMenu,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier
            .background(Color(0xE6151719), RoundedCornerShape(16.dp))
            .padding(16.dp)
            .width(420.dp)
            .verticalScroll(rememberScrollState())
            // Касания по самому меню не должны доходить до затемнения
            // под ним, иначе любой промах между пунктами закрывал бы его.
            .pointerInput(Unit) { detectTapGestures { } },
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        androidx.compose.material3.Text(
            text = if (menu.confirm) "Удалить файл из хранилища?" else if (menu.subtitle != null) "Сведения о кадре" else "Меню кадра",
            color = if (menu.confirm) Color(0xFFFF8A80) else Color.White.copy(alpha = 0.6f),
            fontSize = 16.sp
        )
        menu.subtitle?.let {
            androidx.compose.material3.Text(
                text = it,
                color = Color.White.copy(alpha = 0.75f),
                fontSize = 15.sp,
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }
        menu.items.forEachIndexed { index, item ->
            val active = index == menu.selected
            val requester = remember { BringIntoViewRequester() }
            LaunchedEffect(active, menu.items) {
                if (active) requester.bringIntoView()
            }
            // Удаление подсвечивается красным, чтобы не перепутать со скрытием.
            val accent = if (item.deleteId != null && menu.confirm) {
                Color(0xFFB3261E)
            } else {
                Color(0xFF3D6FE0)
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .bringIntoViewRequester(requester)
                    .heightIn(min = 52.dp)
                    .background(
                        if (active) accent else Color.Transparent,
                        RoundedCornerShape(10.dp)
                    )
                    // 2.1: пункт не берёт фокус. Пока OK удерживали, повторы переводили фокус на первый пункт, и
                    // отпускание кнопки нажимало его: меню закрывалось само, а снимок попадал в избранное.
                    // С пульта пункты выбирает MainActivity.
                    .focusProperties { canFocus = false }
                    // Пальцем — сразу нужный пункт, без перебора стрелками.
                    .clickable { onPick(index) }
                    .padding(horizontal = 18.dp, vertical = 12.dp)
            ) {
                androidx.compose.material3.Text(
                    text = item.label,
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                )
            }
        }
        androidx.compose.material3.Text(
            text = if (menu.confirm || menu.subtitle != null) {
                "«Назад» или касание мимо меню — отменить"
            } else {
                "Скрытый снимок остаётся в хранилище, вернуть его можно в настройках. " +
                    "«Назад» или касание мимо меню — закрыть"
            },
            color = Color.White.copy(alpha = 0.45f),
            fontSize = 14.sp,
            modifier = Modifier.padding(top = 8.dp)
        )
    }
}

/** Две полоски, как на любом плеере, плюс подсказка, чем продолжить. */
@Composable
private fun PauseBadge(inHistory: Boolean, modifier: Modifier = Modifier) {
    Row(
        modifier
            .padding(40.dp)
            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(Modifier.width(6.dp).height(22.dp).background(Color.White))
        Box(Modifier.width(6.dp).height(22.dp).background(Color.White))
        androidx.compose.material3.Text(
            text = if (inHistory) "Просмотр истории — OK вернёт к показу" else "Пауза — OK продолжит",
            color = Color.White,
            fontSize = 18.sp
        )
    }
}

@Composable
private fun Notice(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .padding(40.dp)
            .background(Color(0xCC3A2226), RoundedCornerShape(10.dp))
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        androidx.compose.material3.Text(text = text, color = Color(0xFFFF8A80), fontSize = 18.sp)
    }
}

/**
 * Сколько нужно провести пальцем, чтобы это считалось свайпом.
 * В dp, а не в пикселях: на планшете с плотным экраном сотня пикселей —
 * это несколько миллиметров, и кадр листался бы от любого касания.
 */
private const val SWIPE_THRESHOLD_DP = 48

/** Во сколько раз должны разойтись пальцы для смены ступени. */
private const val PINCH_STEP = 1.25f

/**
 * Метка масштаба в углу — чтобы было видно, что кадр увеличен и стрелки
 * сейчас двигают его, а не листают.
 */
@Composable
private fun ZoomBadge(zoom: Float, modifier: Modifier = Modifier) {
    Box(
        modifier
            .padding(40.dp)
            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        androidx.compose.material3.Text(
            text = "×" + (if (zoom % 1f == 0f) zoom.toInt().toString() else "%.1f".format(zoom)) +
                "   стрелки — сдвиг, OK — обычный размер",
            color = Color.White,
            fontSize = 18.sp
        )
    }
}

/** Тонкая тень под текстом — иначе светлые снимки съедают подписи. */
/** 1.4: цвет надписей поверх кадра — из настройки «Цвет надписей». */
private val LocalTint = androidx.compose.runtime.compositionLocalOf { Color.White }

@Composable
private fun Text(
    text: String,
    fontSize: androidx.compose.ui.unit.TextUnit,
    weight: FontWeight = FontWeight.Normal,
    alpha: Float = 1f,
    /** 1.3: одной строкой, без переноса (прогноз погоды): строка не уходит вниз пятым днём. */
    oneLine: Boolean = false
) {
    val lines = if (oneLine) 1 else 3
    Box {
        androidx.compose.material3.Text(
            text = text,
            fontSize = fontSize,
            fontWeight = weight,
            color = Color.Black.copy(alpha = 0.5f * alpha),
            maxLines = lines,
            softWrap = !oneLine,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 2.dp, top = 2.dp)
        )
        androidx.compose.material3.Text(
            text = text,
            fontSize = fontSize,
            fontWeight = weight,
            color = LocalTint.current.copy(alpha = alpha),
            maxLines = lines,
            softWrap = !oneLine,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun EmptyState(message: String?) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (message == null) {
                // Кадра нет, но и ошибки нет — значит, первый кадр ещё
                // готовится: качается с хранилища и раскодируется. Раньше
                // тут сразу писалось «показывать нечего», и это была
                // неправда.
                CircularProgressIndicator(color = Color.White.copy(alpha = 0.7f))
                androidx.compose.material3.Text(
                    text = "Готовлю первый кадр…",
                    color = Color.White,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Light
                )
                androidx.compose.material3.Text(
                    text = "Снимок скачивается с хранилища. Обычно это несколько секунд.",
                    color = Color.White.copy(alpha = 0.6f),
                    fontSize = 17.sp
                )
            } else {
                androidx.compose.material3.Text(
                    text = "Показывать пока нечего",
                    color = Color.White,
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Light
                )
                androidx.compose.material3.Text(
                    text = message,
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 18.sp
                )
                androidx.compose.material3.Text(
                    text = "Коснитесь экрана или нажмите OK, чтобы открыть настройки",
                    color = Color.White.copy(alpha = 0.5f),
                    fontSize = 15.sp
                )
            }
        }
    }
}

private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
private val dateFormat = SimpleDateFormat("EEEE, d MMMM", Locale.getDefault())
private val photoDateFormat = SimpleDateFormat("d MMMM yyyy", Locale.getDefault())

/**
 * 1.3: сдвиг надписей против выгорания OLED: раз в 3 минуты часы, погода и подписи плавно переходят в соседнюю
 * точку (до 12 dp от исходной). На глаз незаметно, а пиксели не держат одну и ту же картинку часами.
 */
@Composable
private fun burnInDrift(on: Boolean): Pair<androidx.compose.ui.unit.Dp, androidx.compose.ui.unit.Dp> {
    var step by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(on) {
        while (on) { kotlinx.coroutines.delay(BURN_IN_STEP_MS); step++ }
    }
    val p = if (on) BURN_IN_POINTS[step % BURN_IN_POINTS.size] else (0 to 0)
    val x by androidx.compose.animation.core.animateDpAsState(p.first.dp, androidx.compose.animation.core.tween(4000), label = "driftX")
    val y by androidx.compose.animation.core.animateDpAsState(p.second.dp, androidx.compose.animation.core.tween(4000), label = "driftY")
    return x to y
}

private const val BURN_IN_STEP_MS = 3 * 60 * 1000L
private val BURN_IN_POINTS = listOf(0 to 0, 9 to -6, -7 to 8, 12 to 4, -10 to -8, 4 to 11, -12 to 2, 6 to -12)

private const val FADE_MS = 1500

/**
 * 1.3: погода — одним блоком, где бы она ни стояла: текущая (значок, температура, по желанию описание словами,
 * ветер, город), подсказка об осадках и прогноз по дням. Прогноз не переносится на вторую строку; «одной
 * строкой» — текущая и прогноз вместе. Появляется плавно; по настройке — на время, раз в несколько минут.
 */
@Composable
private fun WeatherBlock(w: com.fotoframe.engine.Weather, settings: com.fotoframe.data.prefs.SlideshowSettings,
                         now: Long, end: Boolean = false) {
    var visible by remember { mutableStateOf(settings.weatherShowSec <= 0) }
    LaunchedEffect(settings.weatherShowSec, settings.weatherEveryMin) {
        if (settings.weatherShowSec <= 0) { visible = true; return@LaunchedEffect }
        while (true) {
            visible = true
            delay(settings.weatherShowSec * 1000L)
            visible = false
            delay((settings.weatherEveryMin * 60L - settings.weatherShowSec).coerceAtLeast(5) * 1000L)
        }
    }
    androidx.compose.animation.AnimatedVisibility(visible,
        enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(FADE_MS)),
        exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(FADE_MS))) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalAlignment = if (end) Alignment.End else Alignment.Start) {
            val head = buildList {
                add(w.icon + "  " + (if (w.temperature > 0) "+" else "") + w.temperature + "°" +
                    (if (settings.weatherCondition && w.description.isNotBlank()) ", " + w.description else ""))
                if (settings.showWind) w.windSpeed?.let { v -> add("ветер $v м/с") }
                if (settings.showWeatherCity && settings.weatherPlace.isNotBlank()) add(settings.weatherPlace)
            }.joinToString(" · ")
            val days = if (settings.showForecast) w.upcomingDays(settings.forecastDays, now) else emptyList()
            val forecast = days.joinToString("  ") { d -> d.text() }
            if (settings.weatherOneLine && forecast.isNotEmpty()) {
                Text(text = "$head    $forecast", fontSize = 22.sp, alpha = 0.85f, oneLine = true)
            } else {
                Text(text = head, fontSize = 22.sp, alpha = 0.85f)
            }
            if (settings.showPrecipHint) {
                w.precipHint(now)?.let { hint -> Text(text = hint, fontSize = 20.sp, alpha = 0.8f) }
            }
            if (!settings.weatherOneLine && forecast.isNotEmpty()) {
                Text(text = forecast, fontSize = 20.sp, alpha = 0.8f, oneLine = true)
            }
        }
    }
}

/** 1.3: ночные часы — крупно и тускло, чтобы не светить в комнату. */
@Composable
private fun SleepClock(modifier: Modifier = Modifier) {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) { val t = System.currentTimeMillis(); now = t; delay(60_000 - t % 60_000 + 50) }
    }
    androidx.compose.material3.Text(
        text = timeFormat.format(Date(now)),
        fontSize = 96.sp,
        fontWeight = FontWeight.Thin,
        color = Color.White.copy(alpha = 0.22f),
        modifier = modifier
    )
}
