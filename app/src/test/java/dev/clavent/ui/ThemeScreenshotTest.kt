package dev.clavent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.ui.theme.StateDot
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * G2/A3 screenshot foundation (ADR-0060): theme primitives render exactly as recorded.
 * Re-record with: ./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class ThemeScreenshotTest {
    @Test fun stateDotVariants() {
        captureRoboImage(File("src/test/screenshots/state-dots.png")) {
            Box(Modifier.background(Color.White).padding(16.dp)) {
                Row {
                    StateDot(Color.Red)
                    StateDot(Color.Green, size = 12.dp)
                    StateDot(Color.Blue, size = 3.dp)
                }
            }
        }
    }
}
