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

    /** Экран «Оформление»: новые строки на месте, снимки — в артефакт. */
    @Test fun styleSettings() {
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        SystemClock.sleep(1500)
        runBlocking { app.settingsStore.setMatPhotos(true) }
        click("Оформление")
        val dir = java.io.File(app.getExternalFilesDir(null), "shots").apply { mkdirs() }
        val want = mutableSetOf("Ширина паспарту", "Отступ от краёв экрана", "Стена вокруг рамы",
            "Два вертикальных снимка рядом", "Размер часов", "Размер сведений о снимке", "Где часы и дата", "Где сведения о снимке")
        for (i in 0..14) {
            SystemClock.sleep(500)
            want.removeAll { text -> find(text) != null }
            ins.uiAutomation.takeScreenshot().let { b ->
                java.io.File(dir, "настройки_%02d.jpg".format(i)).outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 75, it) }
            }
            if (want.isEmpty()) break
            val list = nodes().filter { it.isScrollable }
                .maxByOrNull { n -> android.graphics.Rect().also { n.getBoundsInScreen(it) }.height() }
            list?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        }
        runBlocking { app.settingsStore.setMatPhotos(false) }
        assertEquals("нет строк в настройках", emptySet<String>(), want)
    }

    @Test fun hideBothOfPair() {
        val dao = app.database.photoDao()
        val a = TestPhotos.make(app, "В", 900, 1200, Color.GRAY).copy(id = 901)
        val b = TestPhotos.make(app, "Г", 900, 1200, Color.DKGRAY).copy(id = 902)
        val ids = listOf(901L, 902L)
        runBlocking { dao.insertAll(listOf(a, b)) }
        ins.runOnMainSync { vm.hide(ids) }
        waitFor("оба скрыты") { runBlocking { ids.all { dao.photoById(it)!!.hidden } } }
        assertNotNull(vm.state.value.current)
        runBlocking { ids.forEach { dao.deleteById(it) } }
    }

    /** 2.2: пункт меню делает снимок стеной: копия на месте, снимок скрыт, цвет переключился. */
    @Test fun makeWallFromMenu() {
        val id = vm.state.value.current!!.photo.id
        hold(KeyEvent.KEYCODE_DPAD_CENTER, 25)
        SystemClock.sleep(900)
        val at = vm.state.value.menu!!.items.indexOfFirst { it.wallId == id }
        repeat(at) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        waitFor("стена") { vm.state.value.settings.wallColor == com.fotoframe.data.prefs.WallColor.PHOTO }
        val file = java.io.File(app.filesDir, vm.state.value.settings.wallPhoto)
        val b = android.graphics.BitmapFactory.decodeFile(file.path)
        assertEquals(16f / 9, b.width.toFloat() / b.height, 0.02f)
        val dao = app.database.photoDao()
        waitFor("снимок скрыт") { runBlocking { dao.photoById(id)!!.hidden } }
        waitFor("следующий кадр") { vm.state.value.current.let { it != null && it.photo.id != id } }
        runBlocking { dao.setHidden(id, false); app.settingsStore.setWallColor(com.fotoframe.data.prefs.WallColor.DARK) }
    }

    /** 2.2: расписание — строки на месте, время переживает запись и чтение. */
    @Test fun scheduleSettings() {
        val spans = listOf(com.fotoframe.data.prefs.ShowSpan(0, 0), com.fotoframe.data.prefs.ShowSpan(19 * 60, 23 * 60 + 45))
        runBlocking {
            app.settingsStore.setShowWeekday(spans); app.settingsStore.setWeekendApart(true); app.settingsStore.setScreenSleep(true)
        }
        waitFor("расписание") { vm.state.value.settings.let { it.weekendApart && it.showWeekday == spans && it.showWeekend == spans } }
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        SystemClock.sleep(1500)
        click("Экран и погода")
        val dir = java.io.File(app.getExternalFilesDir(null), "shots").apply { mkdirs() }
        val want = mutableSetOf("Выходные отдельно", "Будни, 2-й показ: конец — 23:45", "Выходные, 1-й показ: начало — 00:00",
            "Выходные: второй показ за день", "Пока рамка спит — тусклые часы")
        // с пульта: стрелкой вниз от переключателя — к кнопкам времени, OK меняет время, вправо — соседняя кнопка
        fun texts(n: android.view.accessibility.AccessibilityNodeInfo?): List<String> = if (n == null) emptyList() else
            listOfNotNull(n.text?.toString()) + (0 until n.childCount).flatMap { texts(n.getChild(it)) }
        fun focused() = texts(nodes().firstOrNull { it.isFocused })
        fun start() = vm.state.value.settings.showWeekday[0].from
        waitFor("переключатель выходных") { find("Выходные отдельно") != null }
        val path = ArrayList<List<String>>()
        var tries = 0
        while ("− час" !in focused() && tries++ < 25) { press(KeyEvent.KEYCODE_DPAD_DOWN); path += focused() }
        ins.uiAutomation.takeScreenshot().let { b ->
            java.io.File(dir, "расписание_фокус.jpg").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 75, it) }
        }
        org.junit.Assert.assertTrue("стрелкой вниз не дойти до времени: $path", "− час" in focused())
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        waitFor("− час") { start() == 23 * 60 }
        press(KeyEvent.KEYCODE_DPAD_RIGHT); press(KeyEvent.KEYCODE_DPAD_CENTER)
        waitFor("− 15 минут") { start() == 22 * 60 + 45 }
        press(KeyEvent.KEYCODE_DPAD_DOWN); press(KeyEvent.KEYCODE_DPAD_CENTER)
        waitFor("следующая строка") { vm.state.value.settings.showWeekday[0].let { it.from == 22 * 60 + 45 && it.to != 0 } }
        for (i in 0..9) {
            SystemClock.sleep(500)
            want.removeAll { text -> find(text) != null }
            ins.uiAutomation.takeScreenshot().let { b ->
                java.io.File(dir, "расписание_%02d.jpg".format(i)).outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 75, it) }
            }
            if (want.isEmpty()) break
            nodes().filter { it.isScrollable }.maxByOrNull { n -> android.graphics.Rect().also { n.getBoundsInScreen(it) }.height() }
                ?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        }
        runBlocking { app.settingsStore.setScreenSleep(false); app.settingsStore.setWeekendApart(false) }
        assertEquals("нет строк в расписании", emptySet<String>(), want)
    }

    private fun nodes(): List<android.view.accessibility.AccessibilityNodeInfo> {
        val all = ArrayList<android.view.accessibility.AccessibilityNodeInfo>()
        fun walk(n: android.view.accessibility.AccessibilityNodeInfo?) {
            n ?: return; all += n; for (i in 0 until n.childCount) walk(n.getChild(i))
        }
        walk(ins.uiAutomation.rootInActiveWindow)
        return all
    }

    private fun find(text: String) = nodes().firstOrNull { it.text?.toString() == text }

    private fun click(text: String) {
        waitFor("«$text»") { find(text) != null }
        var n = find(text)
        while (n != null && !n.isClickable) n = n.parent
        checkNotNull(n) { "«$text» не нажимается" }.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
        SystemClock.sleep(700)
    }
}
