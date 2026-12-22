package com.fotoframe

import android.graphics.Color
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fotoframe.engine.SlideshowViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Долгое OK на пульте. Приставка без курсора (не «сенсорный» режим): пульт шлёт повторы, и после
 * отпускания меню должно остаться открытым, ничего само не выбрав.
 */
@RunWith(AndroidJUnit4::class)
class RemoteOkTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val app get() = ins.targetContext.applicationContext as App
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var vm: SlideshowViewModel

    @Before fun open() {
        ins.setInTouchMode(false)
        runBlocking {
            app.settingsStore.setIndexEveryHours(0)
            app.settingsStore.setInterval(600)
            app.database.photoDao().insertAll(listOf(
                TestPhotos.make(app, "А", 1600, 900, Color.rgb(40, 90, 150)),
                TestPhotos.make(app, "Б", 1600, 900, Color.rgb(150, 70, 40))))
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity { vm = ViewModelProvider(it)[SlideshowViewModel::class.java] }
        waitFor("кадр на экране") { vm.state.value.current != null }
        SystemClock.sleep(1500)
    }

    @After fun close() { scenario.close() }

    private fun waitFor(what: String, ms: Long = 20_000, ok: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + ms
        while (!ok()) { check(SystemClock.uptimeMillis() < end) { "не дождались: $what" }; SystemClock.sleep(50) }
    }

    private fun key(action: Int, code: Int, down: Long, repeat: Int, flags: Int = 0) = ins.sendKeySync(
        KeyEvent(down, SystemClock.uptimeMillis(), action, code, repeat, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
            KeyEvent.FLAG_FROM_SYSTEM or flags, InputDevice.SOURCE_KEYBOARD or InputDevice.SOURCE_DPAD))

    /** Удержание: нажатие, повторы (первый — «долгое»), отпускание. */
    private fun hold(code: Int, repeats: Int) {
        val down = SystemClock.uptimeMillis()
        key(KeyEvent.ACTION_DOWN, code, down, 0)
        SystemClock.sleep(500)
        for (i in 1..repeats) {
            key(KeyEvent.ACTION_DOWN, code, down, i, if (i == 1) KeyEvent.FLAG_LONG_PRESS else 0)
            SystemClock.sleep(50)
        }
        key(KeyEvent.ACTION_UP, code, down, 0)
    }

    private fun press(code: Int) {
        val down = SystemClock.uptimeMillis()
        key(KeyEvent.ACTION_DOWN, code, down, 0); key(KeyEvent.ACTION_UP, code, down, 0)
        SystemClock.sleep(300)
    }

    private fun menuStays(code: Int) {
        hold(code, 25)
        SystemClock.sleep(700)
        assertNotNull("меню исчезло после отпускания OK", vm.state.value.menu)
        assertEquals("снимок сам попал в избранное", 0, vm.state.value.settings.favorites.size)
        // меню живое: стрелка двигает выбор на один пункт, «Назад» закрывает
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(1, vm.state.value.menu?.selected)
        press(KeyEvent.KEYCODE_BACK)
        assertNull(vm.state.value.menu)
    }

    @Test fun holdCenter() = menuStays(KeyEvent.KEYCODE_DPAD_CENTER)
    @Test fun holdEnter() = menuStays(KeyEvent.KEYCODE_ENTER)

    @Test fun shortOkPicksItem() {
        hold(KeyEvent.KEYCODE_DPAD_CENTER, 25)
        SystemClock.sleep(900)
        press(KeyEvent.KEYCODE_DPAD_CENTER) // «В избранное»
        waitFor("избранное") { vm.state.value.settings.favorites.size == 1 }
        assertNull(vm.state.value.menu)
        val id = vm.state.value.settings.favorites.first()
        runBlocking { app.settingsStore.toggleFavorite(id) }
        waitFor("избранное убрано") { vm.state.value.settings.favorites.isEmpty() }
    }
}
