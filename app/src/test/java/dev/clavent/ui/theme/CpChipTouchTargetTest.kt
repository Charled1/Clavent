package dev.clavent.ui.theme

import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ScreenshotTestApplication
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * CpChip promises its own 48 dp touch target (Space.touch) so callers never add the modifier:
 * render one chip tight in a box and measure the captured pixels. Record the golden with
 * -Proborazzi.test.record=true (ADR-0060).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class CpChipTouchTargetTest {
    @Test fun chip_is_at_least_48dp_tall() {
        val golden = File("src/test/screenshots/chip-touch-target.png")
        captureRoboImage(golden) {
            ClaventTheme(AppSettings.Theme.LIGHT) {
                Box(Modifier.background(Color.White)) {
                    CpChip("Tamam", onClick = {})
                }
            }
        }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(golden.path, options)
        val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
        val expectedPx = (Space.touch.value * density).toInt()
        assertTrue(
            "chip height ${options.outHeight}px < 48dp (${expectedPx}px at density $density)",
            options.outHeight >= expectedPx,
        )
    }
}
