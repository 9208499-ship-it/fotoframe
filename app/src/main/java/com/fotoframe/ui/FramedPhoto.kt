package com.fotoframe.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.fotoframe.data.db.Photo
import com.fotoframe.data.prefs.FrameStyle
import kotlin.math.min

/**
 * 1.3: снимок или картина «на стене» — как в заставке телевизоров LG и в Samsung The Frame: тёмная стена, рама с
 * объёмом (свет сверху слева, тень снизу справа, профиль багета градиентом), внутри паспарту со скосом и сам кадр.
 *
 * Рама строится вокруг уже вписанного кадра, поэтому подходит к любым пропорциям: у вертикальной картины она
 * узкая и высокая, у панорамы — длинная. Ширина рамы и паспарту — доля короткой стороны экрана, одинаковая для
 * всех кадров, как у настоящих рам одной коллекции.
 */
@Composable
fun FramedPhoto(
    photo: Photo,
    url: String,
    frame: FrameStyle,
    mat: Boolean,
    onLoadError: () -> Unit,
    onLoadSuccess: () -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier.fillMaxSize().background(WALL)) {
        // стена: мягкая виньетка, как свет на стене от лампы над картиной
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.radialGradient(listOf(Color(0xFF3B3631), Color(0xFF1A1714)),
                center = Offset(size.width / 2, size.height * 0.42f), radius = size.maxDimension * 0.75f))
        }
        var iw by remember(photo.id) { mutableStateOf(photo.width.toFloat()) }
        var ih by remember(photo.id) { mutableStateOf(photo.height.toFloat()) }
        val w = maxWidth.value; val h = maxHeight.value
        val short = min(w, h)
        val frameW = frameWidth(frame, short)
        val matW = if (mat) short * 0.065f else 0f
        val border = frameW + matW
        val aw = w * 0.90f - 2 * border
        val ah = h * 0.88f - 2 * border
        // пока размеры неизвестны — как 3:2, загрузчик сообщит настоящие
        val (rw, rh) = if (iw > 0f && ih > 0f) iw to ih else 3f to 2f
        val k = min(aw / rw, ah / rh)
        val imgW = rw * k; val imgH = rh * k
        Box(Modifier.align(Alignment.Center).size((imgW + 2 * border).dp, (imgH + 2 * border).dp)) {
            Canvas(Modifier.fillMaxSize()) {
                val fpx = frameW.dp.toPx(); val mpx = matW.dp.toPx()
                drawShadow(fpx)
                if (mat) drawMat(fpx, mpx)
                if (frame != FrameStyle.NONE) drawFrame(frame, fpx)
            }
            AsyncImage(
                model = url,
                contentDescription = photo.displayName,
                contentScale = ContentScale.FillBounds,
                onSuccess = { st ->
                    val dw = st.result.drawable.intrinsicWidth; val dh = st.result.drawable.intrinsicHeight
                    if (dw > 0 && dh > 0) { iw = dw.toFloat(); ih = dh.toFloat() }
                    onLoadSuccess()
                },
                onError = { onLoadError() },
                modifier = Modifier.align(Alignment.Center).size(imgW.dp, imgH.dp)
            )
        }
    }
}

private val WALL = Color(0xFF221F1C)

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

/** Паспарту: светлое поле со скосом к кадру (тонкая светлая кромка и тень по верху). */
private fun DrawScope.drawMat(fpx: Float, mpx: Float) {
    drawRect(Color(0xFFEFEBE2), topLeft = Offset(fpx, fpx), size = Size(size.width - 2 * fpx, size.height - 2 * fpx))
    val bevel = (mpx * 0.06f).coerceIn(2f, 8f)
    val l = fpx + mpx; val t = fpx + mpx; val r = size.width - fpx - mpx; val b = size.height - fpx - mpx
    // скос: верх и лево освещены, низ и право в тени
    drawRect(Color(0xFFFFFFFF), topLeft = Offset(l - bevel, t - bevel), size = Size(r - l + 2 * bevel, bevel))
    drawRect(Color(0xFFFFFFFF), topLeft = Offset(l - bevel, t - bevel), size = Size(bevel, b - t + 2 * bevel))
    drawRect(Color(0xFFC9C3B6), topLeft = Offset(l - bevel, b), size = Size(r - l + 2 * bevel, bevel))
    drawRect(Color(0xFFC9C3B6), topLeft = Offset(r, t - bevel), size = Size(bevel, b - t + 2 * bevel))
    // тень от рамы на паспарту сверху
    drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.18f), Color.Transparent), startY = fpx, endY = fpx + mpx * 0.35f),
        topLeft = Offset(fpx, fpx), size = Size(size.width - 2 * fpx, mpx * 0.35f))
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
