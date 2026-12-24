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

    @Test fun favoritesFilterSurvivesPageBoundaries() = runBlocking {
        val dao = Proxy.newProxyInstance(PhotoDao::class.java.classLoader, arrayOf(PhotoDao::class.java)) { _, method, args ->
            when (method.name) {
                "filterRows" -> {
                    val after = args[0] as Long
                    val limit = args[1] as Int
                    (after + 1..minOf(1000L, after + limit)).map {
                        FilterRow(it, false, "local", false, 0, "a.jpg", null, 4000, 3000, 9000000)
                    }
                }
                "setEnabledByIds" -> {
                    assertEquals(true, args[1])
                    assertTrue((args[0] as List<*>).single() in setOf(500L, 501L))
                    Unit
                }
                else -> error(method.name)
            }
        } as PhotoDao
        val settings = SlideshowSettings(showMode = "favorites", favorites = setOf(500, 501))
        val outcome = ContentFilter(dao).apply(settings)
        assertEquals(2, outcome.enabled)
        assertEquals(998, outcome.otherMode)
    }

    @Test fun selectedPhotosOnlyAndNoPrivateUrls() {
        val photo = com.fotoframe.data.db.Photo(7, "local", "42", "private", "photo.jpg",
            takenAt = 100000, firstSeenAt = 1, width = 300, height = 200)
        val local = SlideshowSettings(showMode = "local")
        assertTrue(local.acceptsSelection(photo))
        assertFalse(local.acceptsSelection(photo.copy(sourceId = "nc")))
        val favorites = SlideshowSettings(showMode = "favorites", favorites = setOf(7))
        assertTrue(favorites.acceptsSelection(photo))
        assertFalse(favorites.acceptsSelection(photo.copy(id = 8)))
        assertFalse(favorites.acceptsSelection(photo.copy(isVideo = true)))
        assertTrue(photoDetails(photo).contains("300 × 200"))
        assertFalse(photoDetails(photo).contains("private"))
        assertFalse(photoDetails(photo).contains("1970"))
    }

    @Test fun sleepCrossesMidnightAndEndsOnTime() {
        fun at(hour: Int) = java.util.GregorianCalendar(2026, java.util.Calendar.DECEMBER, 24, hour, 0)
        val s = SlideshowSettings(screenSleep = true, showWeekday = listOf(com.fotoframe.data.prefs.ShowSpan(7 * 60, 23 * 60)))
        assertTrue(s.sleepingAt(at(23)))
        assertTrue(s.sleepingAt(at(0)))
        assertFalse(s.sleepingAt(at(7)))
    }
}
