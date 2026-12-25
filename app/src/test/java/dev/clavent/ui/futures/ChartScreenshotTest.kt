package dev.clavent.ui.futures

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.futures.Side
import dev.clavent.ui.ScreenshotTestApplication
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * P0-11 visual lock (ADR-0060): the stop line is dashed and the take-profit line dotted, so the levels
 * differ by pattern as well as colour. Re-record with:
 * ./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class ChartScreenshotTest {
    @Test fun miniChartLevels() {
        captureRoboImage(File("src/test/screenshots/mini-chart.png")) {
            MaterialTheme {
                Box(Modifier.background(Color.White).width(320.dp).padding(16.dp)) {
                    MiniChart(entry = 100.0, stop = 95.0, tp = 110.0, side = Side.LONG)
                }
            }
        }
    }
}
