package dev.clavent.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Stitch 22 (task running) visual lock (ADR-0060): the chat while a task runs — header stop pill,
 * user bubble, the steps card (2 done, 1 current), the interim result, the approval card, the thin
 * progress line and the running composer, dark and light. The pending card is long past its
 * startedAt so its countdown reads the clamped zero on every run. Record once with
 * -Proborazzi.test.record=true, then verify without.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = dev.clavent.ui.ScreenshotTestApplication::class,
    qualifiers = "w390dp-h2000dp",
)
class TaskRunningScreenshotTest {
    @Test
    @Config(qualifiers = "tr-w390dp-h120dp-xhdpi")
    fun personalAgentBarWithStop() =
        captureRoboImage(java.io.File("src/test/screenshots/personal-agent-stop.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Column(Modifier.background(Cp.colors.bgBase)) {
                    ThreadBar(0, false, {}, {}, onStop = {}) {}
                    ThreadBar(2, false, {}, {}, onStop = {}) {}
                }
            }
        }
}
