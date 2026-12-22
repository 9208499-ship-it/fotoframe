package com.fotoframe

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fotoframe.data.db.Photo
import com.fotoframe.data.prefs.*
import com.fotoframe.engine.DayForecast
import com.fotoframe.engine.Slide
import com.fotoframe.engine.SlideshowState
import com.fotoframe.engine.Weather
import com.fotoframe.ui.SlideshowScreen
import com.fotoframe.ui.theme.FotoFrameTheme
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Снимки экрана с разными рамами и надписями — смотреть глазами (артефакт check). */
@RunWith(AndroidJUnit4::class)
class LookTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val app get() = ins.targetContext.applicationContext as App

    @Test fun shots() {
        val wide = TestPhotos.make(app, "Ш", 1600, 1067, Color.rgb(40, 90, 150))
        val p1 = TestPhotos.make(app, "Л", 900, 1200, Color.rgb(40, 120, 70)).copy(id = 2)
        val p2 = TestPhotos.make(app, "П", 900, 1600, Color.rgb(150, 70, 40)).copy(id = 3)
        fun one(p: Photo) = Slide(p, p.uri)
        val pair = Slide(p1, p1.uri, p2, p2.uri)
        val day = 86_400_000L; val now = System.currentTimeMillis()
        val weather = Weather(5, "переменная облачность", "☁", windSpeed = 4,
            days = (1..3).map { DayForecast(now + it * day, "☀", 9 + it, 3) })
        val base = SlideshowSettings(showClock = true, showDate = true, showPhotoDate = true, showLocation = true,
            showFileName = true, burnInShift = false, showForecast = true, transition = Transition.entries.first())
        val wood = base.copy(framePhotos = FrameStyle.DARK_WOOD, matPhotos = true)
        val cases = listOf(
            Triple("01_обычный", one(wide), base),
            Triple("02_рама", one(wide), wood),
            Triple("03_рама_поворот90", one(wide.copy(rotation = 90)), wood),
            Triple("04_рама_поворот180", one(wide.copy(rotation = 180)), wood),
            Triple("05_без_отступа_широкие", one(wide), wood.copy(wallMargin = WallMargin.NONE, frameWidth = FrameWidth.WIDE, matWidth = FrameWidth.WIDE)),
            Triple("06_узкие_бежевая", one(wide), wood.copy(wallMargin = WallMargin.SMALL, frameWidth = FrameWidth.NARROW, matWidth = FrameWidth.NARROW, wallColor = WallColor.BEIGE)),
            Triple("07_пара_общая", pair, wood),
            Triple("08_пара_две", pair, wood.copy(pairFrame = PairFrame.SEPARATE, wallColor = WallColor.GREEN)),
            Triple("09_пара_без_паспарту", pair, wood.copy(matPhotos = false, framePhotos = FrameStyle.GOLD)),
            Triple("10_пара_поворот", Slide(p1.copy(rotation = 90), p1.uri, p2, p2.uri), wood),
            Triple("11_пара_без_рамы", pair, wood.copy(pairFrame = PairFrame.NONE)),
            Triple("12_часы400_угол", one(wide), base.copy(clockScale = 4f, clockCorner = ScreenCorner.TOP_RIGHT)),
            Triple("13_всё_в_одном_углу", one(wide), base.copy(clockCorner = ScreenCorner.TOP_LEFT, captionCorner = ScreenCorner.TOP_LEFT, dateScale = 1.5f, captionScale = 0.7f)),
            Triple("14_погода_и_сведения_справа", one(wide), base.copy(weatherCorner = WeatherCorner.BOTTOM_RIGHT, captionCorner = ScreenCorner.BOTTOM_RIGHT, captionScale = 1.6f)),
            Triple("15_пара_погода_справа", pair, base.copy(weatherCorner = WeatherCorner.BOTTOM_RIGHT)),
            Triple("16_пара_подписи_сверху", pair, base.copy(captionCorner = ScreenCorner.TOP_LEFT, textTint = TextTint.entries[1]))
        )
        val current = mutableStateOf(SlideshowState())
        val dir = File(app.getExternalFilesDir(null), "shots").apply { mkdirs() }
        ActivityScenario.launch(MainActivity::class.java).use { sc ->
            sc.onActivity { a -> a.setContent { FotoFrameTheme { SlideshowScreen(current.value) } } }
            for ((name, slide, s) in cases) {
                ins.runOnMainSync {
                    current.value = SlideshowState(current = slide, settings = s, weather = weather, running = true,
                        paused = name.startsWith("12"))
                }
                SystemClock.sleep(2500)
                val shot = ins.uiAutomation.takeScreenshot()
                File(dir, "$name.jpg").outputStream().use { shot.compress(Bitmap.CompressFormat.JPEG, 80, it) }
            }
        }
    }
}
