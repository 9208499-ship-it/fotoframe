package com.fotoframe.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.fotoframe.data.prefs.FrameStyle
import com.fotoframe.data.prefs.FrameWidth
import com.fotoframe.data.prefs.PairFrame
import com.fotoframe.data.prefs.WallColor
import com.fotoframe.data.prefs.WallMargin
import com.fotoframe.engine.Slide
import kotlin.math.min

/** 2.1: вид рамы из настроек — общий для своих снимков и картин, кроме [frame] и [mat]. */
data class FrameLook(
    val frame: FrameStyle = FrameStyle.NONE,
    val mat: Boolean = false,
    val frameWidth: FrameWidth = FrameWidth.MEDIUM,
    val matWidth: FrameWidth = FrameWidth.MEDIUM,
    val margin: WallMargin = WallMargin.NORMAL,
    val wall: WallColor = WallColor.DARK,
    /** 2.2: файл с фото стены, если [wall] — своё фото. */
    val wallPhoto: String = "",
    val pair: PairFrame = PairFrame.COMMON
) {
    val on: Boolean get() = frame != FrameStyle.NONE || mat

    /** Будет ли этот кадр в раме: увеличенный вручную и пара «без рамы» показываются во весь экран. */
    fun frames(slide: Slide, zoom: Float): Boolean =
        on && !slide.photo.isVideo && (!slide.isPair || pair != PairFrame.NONE) && zoom <= 1.001f
}

/** Стена за рамой: цвет с мягкой виньеткой, как свет от лампы над картиной, или 2.2: своё фото. */
@Composable
fun Wall(wall: WallColor, photo: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(Color(wall.dark))) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.radialGradient(listOf(Color(wall.lit), Color(wall.dark)),
                center = Offset(size.width / 2, size.height * 0.42f), radius = size.maxDimension * 0.75f))
        }
        if (wall == WallColor.PHOTO) WallPhoto(photo)
    }
}

/** Само фото стены: пока не загрузилось, видно то, что под ним. */
@Composable
private fun WallPhoto(photo: String) {
    if (photo.isNotBlank()) AsyncImage(
        model = java.io.File(LocalContext.current.filesDir, photo),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize()
    )
}

internal data class Box4(val x: Float, val y: Float, val w: Float, val h: Float)

/** [frames] — наружные края рам, [photos] — сами снимки; координаты от левого верхнего угла экрана. */
internal class FramedLayout(val frames: List<Box4>, val photos: List<Box4>)

/**
 * 2.1: где на экране [w]×[h] стоят рамы и снимки с пропорциями [aspects] (ширина к высоте, уже с учётом поворота).
 * Рама строится вокруг вписанного кадра, поэтому подходит к любым пропорциям. У пары высота снимков общая:
 * [separate] — у каждого своя рама и между рамами стена, иначе рама одна, между снимками [gap].
 */
internal fun framedLayout(
    w: Float, h: Float, aspects: List<Float>, border: Float, margin: WallMargin, separate: Boolean, gap: Float
): FramedLayout {
    val n = aspects.size
    val bordersX = if (separate) 2 * border * n else 2 * border
    val between = gap * (n - 1)
    val sum = aspects.sum()
    val ih = min(h * margin.shareH - 2 * border, (w * margin.shareW - bordersX - between) / sum).coerceAtLeast(1f)
    val fullW = ih * sum + bordersX + between
    val top = (h - ih) / 2
    var x = (w - fullW) / 2
    val left = x
    val photos = ArrayList<Box4>(); val frames = ArrayList<Box4>()
    if (!separate) x += border
    for ((i, a) in aspects.withIndex()) {
        if (i > 0) x += gap
        val iw = ih * a
        if (separate) {
            frames += Box4(x, top - border, iw + 2 * border, ih + 2 * border)
            x += border
        }
        photos += Box4(x, top, iw, ih)
        x += iw
        if (separate) x += border
    }
    if (!separate) frames += Box4(left, top - border, fullW, ih + 2 * border)
    return FramedLayout(frames, photos)
}

/**
 * 1.3: снимок или картина «на стене» — как в заставке телевизоров LG и в Samsung The Frame: стена, рама с
 * объёмом (свет сверху слева, тень снизу справа, профиль багета градиентом), внутри паспарту со скосом и сам кадр.
 *
 * Ширина рамы и паспарту — доля короткой стороны экрана, одинаковая для всех кадров, как у настоящих рам одной
 * коллекции. 2.1: пара снимков — в общей раме или в двух рядом; ручной поворот снимка; размеры, отступ и цвет стены.
 * 2.2: [ownWall] false — стена уже нарисована под кадрами и при смене кадра стоит на месте.
 */
@Composable
fun FramedPhoto(
    slide: Slide,
    look: FrameLook,
    onLoadError: () -> Unit,
    onLoadSuccess: () -> Unit,
    modifier: Modifier = Modifier,
    ownWall: Boolean = true
) {
    val shots = if (slide.isPair) listOf(slide.photo to slide.displayUrl, slide.second!! to slide.secondUrl!!)
    else listOf(slide.photo to slide.displayUrl)
    BoxWithConstraints(modifier.fillMaxSize()) {
        // Под своим фото та же стена уже лежит под кадрами: цвет поверх неё мигнул бы, пока копия грузится.
        if (ownWall) { if (look.wall == WallColor.PHOTO) WallPhoto(look.wallPhoto) else Wall(look.wall, "") }
        // Пропорции из индекса; у файла с хранилища их может не быть — тогда их сообщит загрузчик, а до того 3:2.
        val real = remember(shots.map { it.first.id }) { mutableStateMapOf<Int, Float>() }
        val aspects = shots.mapIndexed { i, (photo, _) ->
            val a = real[i] ?: if (photo.width > 0 && photo.height > 0) photo.width.toFloat() / photo.height else 1.5f
            if (photo.rotation % 180 != 0) 1f / a else a
        }
        val w = maxWidth.value; val h = maxHeight.value
        val short = min(w, h)
        val frameW = frameWidth(look.frame, short) * look.frameWidth.factor
        val matW = if (look.mat) short * 0.065f * look.matWidth.factor else 0f
        val separate = shots.size > 1 && look.pair == PairFrame.SEPARATE
        val gap = when {
            shots.size < 2 -> 0f
            separate -> short * 0.04f
            look.mat -> matW
            else -> short * 0.012f
        }
        val lay = framedLayout(w, h, aspects, frameW + matW, look.margin, separate, gap)
        for (f in lay.frames) {
            Canvas(Modifier.offset(f.x.dp, f.y.dp).requiredSize(f.w.dp, f.h.dp)) {
                val fpx = frameW.dp.toPx()
                drawShadow(fpx)
                if (look.mat) {
                    drawMat(fpx, matW.dp.toPx())
                    for (p in lay.photos) if (p.x >= f.x && p.x + p.w <= f.x + f.w) {
                        drawBevel((p.x - f.x).dp.toPx(), (p.y - f.y).dp.toPx(), p.w.dp.toPx(), p.h.dp.toPx(), matW.dp.toPx())
                    }
                } else if (lay.photos.size > lay.frames.size) {
                    // общая рама без паспарту: между снимками тонкая белая полоса, как у пары без рамы
                    drawRect(Color.White, topLeft = Offset(fpx, fpx), size = Size(size.width - 2 * fpx, size.height - 2 * fpx))
                }
                if (look.frame != FrameStyle.NONE) drawFrame(look.frame, fpx)
            }
        }
        for ((i, p) in lay.photos.withIndex()) {
            val (photo, url) = shots[i]
            val sideways = photo.rotation % 180 != 0
            Box(Modifier.offset(p.x.dp, p.y.dp).requiredSize(p.w.dp, p.h.dp), contentAlignment = Alignment.Center) {
                AsyncImage(
                    model = url,
                    contentDescription = photo.displayName,
                    contentScale = ContentScale.FillBounds,
                    onSuccess = { st ->
                        val dw = st.result.drawable.intrinsicWidth; val dh = st.result.drawable.intrinsicHeight
                        if (dw > 0 && dh > 0) real[i] = dw.toFloat() / dh
                        if (i == 0) onLoadSuccess()
                    },
                    onError = { onLoadError() },
                    // ручной поворот: стороны переставлены, и картинка повёрнута на месте — как у кадра без рамы
                    modifier = Modifier
                        .requiredSize((if (sideways) p.h else p.w).dp, (if (sideways) p.w else p.h).dp)
                        .graphicsLayer { rotationZ = photo.rotation.toFloat() }
                )
            }
        }
    }
}

private fun frameWidth(f: FrameStyle, short: Float): Float = when (f) {
    FrameStyle.NONE -> 0f
    FrameStyle.GOLD -> short * 0.055f
    FrameStyle.DARK_WOOD, FrameStyle.LIGHT_WOOD -> short * 0.045f
    FrameStyle.BLACK, FrameStyle.WHITE -> short * 0.016f
}

/** Профиль багета поперёк, от наружного края к внутреннему: [цвета] при свете сверху. */
private fun profile(f: FrameStyle): List<Color> = when (f) {
    FrameStyle.GOLD -> listOf(Color(0xFF5E4410), Color(0xFFD9B45A), Color(0xFFFFEDA8), Color(0xFFB8902F),
        Color(0xFF7A5A18), Color(0xFFE6C875), Color(0xFF5A400E))
    FrameStyle.DARK_WOOD -> listOf(Color(0xFF1E120B), Color(0xFF4A2E1D), Color(0xFF6B4329), Color(0xFF3D2516), Color(0xFF24150C))
    FrameStyle.LIGHT_WOOD -> listOf(Color(0xFF7A5A3A), Color(0xFFC9A57A), Color(0xFFE3C79F), Color(0xFFB48C5F), Color(0xFF8A6744))
    FrameStyle.BLACK -> listOf(Color(0xFF050505), Color(0xFF2A2A2A), Color(0xFF111111))
    FrameStyle.WHITE -> listOf(Color(0xFFBDBAB3), Color(0xFFF6F4EF), Color(0xFFDAD7D0))
    FrameStyle.NONE -> listOf(Color.Transparent)
}

/** Тень рамы на стене: свет сверху — тень ниже и чуть правее. */
private fun DrawScope.drawShadow(fpx: Float) {
    val d = (fpx * 0.35f).coerceAtLeast(6f)
    for (i in 1..6) {
        val a = 0.10f * (7 - i) / 6
        drawRect(Color.Black.copy(alpha = a), topLeft = Offset(d * 0.4f + i, d * 0.9f + i),
            size = Size(size.width, size.height))
    }
}

/** Паспарту: светлое поле и тень от рамы по верху. */
private fun DrawScope.drawMat(fpx: Float, mpx: Float) {
    drawRect(Color(0xFFEFEBE2), topLeft = Offset(fpx, fpx), size = Size(size.width - 2 * fpx, size.height - 2 * fpx))
    drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.18f), Color.Transparent), startY = fpx, endY = fpx + mpx * 0.35f),
        topLeft = Offset(fpx, fpx), size = Size(size.width - 2 * fpx, mpx * 0.35f))
}

/** Скос паспарту вокруг окна со снимком: верх и лево освещены, низ и право в тени. */
private fun DrawScope.drawBevel(l: Float, t: Float, w: Float, h: Float, mpx: Float) {
    val bevel = (mpx * 0.06f).coerceIn(2f, 8f)
    val r = l + w; val b = t + h
    drawRect(Color(0xFFFFFFFF), topLeft = Offset(l - bevel, t - bevel), size = Size(w + 2 * bevel, bevel))
    drawRect(Color(0xFFFFFFFF), topLeft = Offset(l - bevel, t - bevel), size = Size(bevel, h + 2 * bevel))
    drawRect(Color(0xFFC9C3B6), topLeft = Offset(l - bevel, b), size = Size(w + 2 * bevel, bevel))
    drawRect(Color(0xFFC9C3B6), topLeft = Offset(r, t - bevel), size = Size(bevel, h + 2 * bevel))
}

/**
 * Рама из четырёх планок-трапеций (углы «на ус» под 45°). Каждая планка — градиент профиля поперёк, плюс
 * освещённость стороны: верх светлее, низ темнее.
 */
private fun DrawScope.drawFrame(f: FrameStyle, fpx: Float) {
    val w = size.width; val h = size.height; val p = profile(f)
    fun side(path: Path, brush: Brush, shade: Float) {
        drawPath(path, brush)
        if (shade > 0f) drawPath(path, Color.Black.copy(alpha = shade)) else drawPath(path, Color.White.copy(alpha = -shade))
    }
    val top = Path().apply { moveTo(0f, 0f); lineTo(w, 0f); lineTo(w - fpx, fpx); lineTo(fpx, fpx); close() }
    val bottom = Path().apply { moveTo(0f, h); lineTo(w, h); lineTo(w - fpx, h - fpx); lineTo(fpx, h - fpx); close() }
    val left = Path().apply { moveTo(0f, 0f); lineTo(fpx, fpx); lineTo(fpx, h - fpx); lineTo(0f, h); close() }
    val right = Path().apply { moveTo(w, 0f); lineTo(w - fpx, fpx); lineTo(w - fpx, h - fpx); lineTo(w, h); close() }
    side(top, Brush.verticalGradient(p, startY = 0f, endY = fpx), -0.06f)
    side(bottom, Brush.verticalGradient(p, startY = h, endY = h - fpx), 0.22f)
    side(left, Brush.horizontalGradient(p, startX = 0f, endX = fpx), 0.04f)
    side(right, Brush.horizontalGradient(p, startX = w, endX = w - fpx), 0.16f)
    // стыки «на ус» — тонкие тёмные линии, кромки рамы
    val seam = Color.Black.copy(alpha = 0.35f)
    drawLine(seam, Offset(0f, 0f), Offset(fpx, fpx), 1.2f)
    drawLine(seam, Offset(w, 0f), Offset(w - fpx, fpx), 1.2f)
    drawLine(seam, Offset(0f, h), Offset(fpx, h - fpx), 1.2f)
    drawLine(seam, Offset(w, h), Offset(w - fpx, h - fpx), 1.2f)
    drawRect(Color.Black.copy(alpha = 0.45f), topLeft = Offset(fpx, fpx), size = Size(w - 2 * fpx, h - 2 * fpx), style = Stroke(1.5f))
    drawRect(Color.Black.copy(alpha = 0.55f), size = Size(w, h), style = Stroke(1.5f))
}
