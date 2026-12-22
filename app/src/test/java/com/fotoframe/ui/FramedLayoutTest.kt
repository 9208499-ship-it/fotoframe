package com.fotoframe.ui

import com.fotoframe.data.prefs.ScreenCorner
import com.fotoframe.data.prefs.SlideshowSettings
import com.fotoframe.data.prefs.WallMargin
import com.fotoframe.data.prefs.WeatherCorner
import com.fotoframe.data.prefs.scaleOf
import com.fotoframe.data.prefs.weatherAt
import org.junit.Assert.*
import org.junit.Test

class FramedLayoutTest {
    private val e = 0.01f

    private fun check(w: Float, h: Float, l: FramedLayout, aspects: List<Float>) {
        for (b in l.frames + l.photos) {
            assertTrue("$b", b.x >= -e && b.y >= -e && b.x + b.w <= w + e && b.y + b.h <= h + e)
        }
        for ((p, a) in l.photos.zip(aspects)) assertEquals(a, p.w / p.h, 0.001f)
    }

    @Test fun singleFillsScreenWithoutMargin() {
        val l = framedLayout(960f, 540f, listOf(16f / 9), 0f, WallMargin.NONE, false, 0f)
        assertEquals(Box4(0f, 0f, 960f, 540f).w, l.frames[0].w, e)
        assertEquals(540f, l.photos[0].h, e)
    }

    @Test fun singleKeepsOldPlaceByDefault() {
        // так считалось в 2.0: 90 % ширины и 88 % высоты вместе с рамой, посередине
        val border = 40f
        val l = framedLayout(960f, 540f, listOf(1.5f), border, WallMargin.NORMAL, false, 0f)
        val ih = minOf(540 * .88f - 80, (960 * .9f - 80) / 1.5f)
        assertEquals(ih, l.photos[0].h, e)
        assertEquals((540 - ih) / 2, l.photos[0].y, e)
        assertEquals(ih * 1.5f + 80, l.frames[0].w, e)
    }

    @Test fun pairsFitOnAnyScreen() {
        for ((w, h) in listOf(960f to 540f, 540f to 960f, 1280f to 800f)) for (separate in listOf(false, true))
            for (m in WallMargin.entries) for (border in listOf(0f, 20f, 80f)) {
                val a = listOf(0.75f, 0.5625f)
                val l = framedLayout(w, h, a, border, m, separate, 20f)
                check(w, h, l, a)
                assertEquals(if (separate) 2 else 1, l.frames.size)
                assertEquals(l.photos[0].h, l.photos[1].h, e)
                val gap = l.photos[1].x - l.photos[0].x - l.photos[0].w
                assertEquals(if (separate) 20f + 2 * border else 20f, gap, e)
                if (separate) assertEquals(20f, l.frames[1].x - l.frames[0].x - l.frames[0].w, e)
            }
    }

    @Test fun oldCommonSizeStaysUntilOwnIsSet() {
        assertEquals(1f, scaleOf(null, null), 0f)
        assertEquals(1.5f, scaleOf(null, 1.5f), 0f)
        assertEquals(0.75f, scaleOf(null, 1.5f, 0.5f), 0f)
        assertEquals(3f, scaleOf(3f, 1.5f, 0.5f), 0f)
    }

    @Test fun weatherFollowsClock() {
        val s = SlideshowSettings(clockCorner = ScreenCorner.TOP_RIGHT)
        assertEquals(ScreenCorner.TOP_RIGHT, s.weatherAt())
        assertEquals(ScreenCorner.BOTTOM_LEFT, s.copy(weatherCorner = WeatherCorner.BOTTOM_LEFT).weatherAt())
        assertEquals(ScreenCorner.TOP_LEFT, ScreenCorner.TOP_RIGHT.side(right = false))
    }
}
