package dev.clavent.health.ui

import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.health.WaterAsk
import dev.clavent.health.WaterToday
import dev.clavent.health.WaterWidget
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ADR-0099, mockup "Su": the evening sheet and the home screen part. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "tr-w411dp-h900dp-xhdpi", application = dev.clavent.ui.ScreenshotTestApplication::class)
class WaterScreenshotTest {
    private fun sheet(
        name: String,
        theme: AppSettings.Theme,
        ask: WaterAsk.Day,
    ) = captureRoboImage(java.io.File("src/test/screenshots/$name.png")) {
        ClaventTheme(theme) {
            Column(Modifier.width(411.dp).background(Cp.colors.bgBase).padding(top = 24.dp)) { WaterDaySheet(ask) {} }
        }
    }

    @Test fun eveningSheetDark() = sheet("water-day-dark", AppSettings.Theme.DARK, WaterAsk.Day(1, 3, 7, 7))

    @Test fun eveningSheetLight() = sheet("water-day-light", AppSettings.Theme.LIGHT, WaterAsk.Day(1, 0, null, 10))

    @Test fun homeScreenPart() =
        captureRoboImage(java.io.File("src/test/screenshots/water-widget.png")) {
            AndroidView(
                { WaterWidget.views(it, WaterToday(750.0, 2000.0, 1_798_020_600_000)).apply(it, FrameLayout(it)) },
                Modifier.size(340.dp, 72.dp),
            )
        }

    @Test fun offersEnoughGlasses() {
        assertEquals(8, glassesOffered(WaterAsk.Day(1, 3, 7, 7)))
        assertEquals(16, glassesOffered(WaterAsk.Day(1, 3, null, 10)))
    }
}
