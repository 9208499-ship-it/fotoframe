package com.fotoframe.engine

import com.fotoframe.data.db.FilterRow
import com.fotoframe.data.db.PhotoDao
import com.fotoframe.data.prefs.SlideshowSettings
import com.fotoframe.data.prefs.sleepingAt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

class ArchiveTest {
    @Test fun pagesWithGapsAndMixedMedia() = runBlocking {
        val rows = (1L..1001L).map {
            FilterRow(it * 3, true, "local", it % 2 == 0L, 0, "a.jpg", null, 4000, 3000, 9000000)
        }
        val disabled = mutableListOf<Long>()
        val dao = Proxy.newProxyInstance(PhotoDao::class.java.classLoader, arrayOf(PhotoDao::class.java)) { _, method, args ->
            when (method.name) {
                "filterRows" -> rows.filter { it.id > args[0] as Long }.take(args[1] as Int)
                "setEnabledByIds" -> {
                    assertEquals(false, args[1])
                    disabled.addAll((args[0] as List<*>).filterIsInstance<Long>())
                    Unit
                }
                else -> error(method.name)
            }
        } as PhotoDao
        val outcome = ContentFilter(dao).apply(SlideshowSettings())
        assertEquals(501, outcome.enabled)
        assertEquals(rows.filter { it.isVideo }.map { it.id }, disabled)
    }

    @Test fun sleepCrossesMidnightAndEndsOnTime() {
        val s = SlideshowSettings(screenSleep = true, sleepFrom = 23, sleepTo = 7)
        assertTrue(s.sleepingAt(23))
        assertTrue(s.sleepingAt(0))
        assertFalse(s.sleepingAt(7))
        assertFalse(s.copy(sleepTo = 23).sleepingAt(23))
    }
}
