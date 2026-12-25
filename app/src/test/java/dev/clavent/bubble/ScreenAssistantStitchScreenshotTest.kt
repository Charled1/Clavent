package dev.clavent.bubble

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.R
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Hairline
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page
import dev.clavent.ui.theme.pageGround
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Stitch 47 (screen assistant sheet) visual lock (ADR-0060): the look strip above both preview
 * cards inside one sheet frame, dark and light. Record once with -Proborazzi.test.record=true.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = ScreenshotTestApplication::class,
    qualifiers = "w390dp-h1600dp",
)
class ScreenAssistantStitchScreenshotTest {
    @Composable
    private fun Frame(
        theme: AppSettings.Theme,
        content: @Composable () -> Unit,
    ) {
        ClaventTheme(theme) {
            Surface(Modifier.page(), color = pageGround, contentColor = Cp.colors.labelPrimary) {
                Box(Modifier.width(390.dp).page().padding(Space.page)) {
                    Column(
                        Modifier.clip(Radius.panel).background(Cp.colors.bgLayer1)
                            .border(Hairline, Cp.colors.borderStrong, Radius.panel).padding(Space.lg),
                        verticalArrangement = Arrangement.spacedBy(Space.md),
                    ) {
                        content()
                    }
                }
            }
        }
    }

    @Composable
    private fun sheetFrame() {
        BubbleLookStrip(onAsk = {}, more = listOf(R.string.card_act_summarize to {}, R.string.card_act_translate to {}))
        ScreenSendPreviewCard(
            preview =
                ScreenSendPreviewUi(
                    appLabel = "TeknoMarket",
                    redactionCount = 2,
                    excerpt = "Wireless earbuds Pro ANC · 2.499 TL · [redacted:password]",
                    hasPasswordField = true,
                    hasImage = false,
                ),
            onSend = {},
            onCancel = {},
        )
        ScreenActionPreviewCard(
            preview =
                ScreenActionPreviewUi(
                    appLabel = "WhatsApp",
                    instruction = "Write to Ayse: see you tomorrow at 10 and send it",
                    hasPasswordField = true,
                ),
            onSend = {},
            onCancel = {},
        )
    }

    @Test
    fun screenAssistantDark() {
        captureRoboImage(File("src/test/screenshots/stitch47-screen-dark.png")) {
            Frame(AppSettings.Theme.DARK) { sheetFrame() }
        }
    }

    @Test
    fun screenAssistantLight() {
        captureRoboImage(File("src/test/screenshots/stitch47-screen-light.png")) {
            Frame(AppSettings.Theme.LIGHT) { sheetFrame() }
        }
    }
}
