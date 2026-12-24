package com.fotoframe.engine

import com.fotoframe.data.prefs.ShowSpan
import com.fotoframe.data.prefs.SlideshowSettings
import com.fotoframe.data.prefs.encodeSpans
import com.fotoframe.data.prefs.parseSpans
import com.fotoframe.data.prefs.sleepingAt
import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.GregorianCalendar

class ShowTimesTest {
    /** Декабрь 2026: 24-е — четверг, 25-е — пятница, 26-е — суббота, 27-е — воскресенье, 28-е — понедельник. */
    private fun at(day: Int, h: Int, m: Int = 0) = GregorianCalendar(2026, Calendar.DECEMBER, day, h, m)
    private fun span(h1: Int, m1: Int, h2: Int, m2: Int) = ShowSpan(h1 * 60 + m1, h2 * 60 + m2)
    private val base = SlideshowSettings(screenSleep = true)

    @Test fun offNeverSleeps() = assertFalse(SlideshowSettings().sleepingAt(at(24, 3)))

    @Test fun defaultKeepsOldHours() {
        for (d in 24..28) for (h in 0..23) assertEquals("$d $h", h >= 23 || h < 7, base.sleepingAt(at(d, h)))
    }

    @Test fun twoSpansOnWeekdaysOneOnWeekend() {
        val s = base.copy(weekendApart = true, showWeekday = listOf(span(8, 0, 9, 0), span(19, 0, 23, 45)),
            showWeekend = listOf(span(10, 0, 23, 45)))
        assertTrue(s.sleepingAt(at(24, 7, 59))); assertFalse(s.sleepingAt(at(24, 8)))
        assertTrue(s.sleepingAt(at(24, 9))); assertTrue(s.sleepingAt(at(24, 18, 59)))
        assertFalse(s.sleepingAt(at(24, 23, 44))); assertTrue(s.sleepingAt(at(24, 23, 45)))
        for (d in 26..27) {
            assertTrue(s.sleepingAt(at(d, 8, 30))); assertFalse(s.sleepingAt(at(d, 10))); assertFalse(s.sleepingAt(at(d, 15)))
        }
        assertFalse(s.sleepingAt(at(28, 8, 30)))
        // выключили «выходные отдельно» — суббота снова как будни
        assertFalse(s.copy(weekendApart = false).sleepingAt(at(26, 8, 30)))
    }

    @Test fun nightTailBelongsToDayItStarted() {
        val s = base.copy(weekendApart = true, showWeekday = listOf(span(19, 0, 1, 0)), showWeekend = listOf(span(10, 0, 2, 30)))
        assertFalse(s.sleepingAt(at(26, 0, 59))); assertTrue(s.sleepingAt(at(26, 1)))   // пятница → суббота
        assertFalse(s.sleepingAt(at(28, 2, 29))); assertTrue(s.sleepingAt(at(28, 2, 30))) // воскресенье → понедельник
        assertTrue(s.sleepingAt(at(28, 18)))
    }

    @Test fun midnightAndAllDay() {
        val s = base.copy(showWeekday = listOf(span(10, 0, 0, 0)))
        assertFalse(s.sleepingAt(at(24, 23, 59))); assertTrue(s.sleepingAt(at(25, 0)))
        val all = base.copy(showWeekday = listOf(span(7, 0, 7, 0)))
        for (h in 0..23) assertFalse(all.sleepingAt(at(24, h)))
    }

    @Test fun recordRoundTripAndGarbage() {
        val v = listOf(span(8, 0, 9, 0), span(19, 0, 23, 45))
        assertEquals("480-540;1140-1425", v.encodeSpans()); assertEquals(v, parseSpans(v.encodeSpans()))
        for (bad in listOf(null, "", "480", "480-", "-5-10", "0-1440", "a-b", "1-2;3-4;5-6")) assertNull("$bad", parseSpans(bad))
    }

    @Test fun memoryLabelDoesNotBreak() {
        val taken = GregorianCalendar(2023, Calendar.DECEMBER, 24, 12, 0).timeInMillis
        assertEquals("3\u00A0года\u00A0назад", PhotoPicker.memoryLabel(taken, true, 3, at(24, 12)))
    }
}
