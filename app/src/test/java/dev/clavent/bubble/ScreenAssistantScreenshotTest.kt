package dev.clavent.bubble

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.chat.StepState
import dev.clavent.policy.GrantSpan
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Space
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Mockup 47 görsel kilidi: balon "Bu ne?" şeridi ve "ne gönderilecek" önizlemesi (A2/A3).
 * Kayıt: ./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = ScreenshotTestApplication::class,
    qualifiers = "w390dp-h844dp",
)
class ScreenAssistantScreenshotTest {
    private val actions: BubblePanelActions =
        object : BubblePanelActions {
            override val onHeader: () -> Unit = {}
            override val onStopAll: () -> Unit = {}
            override val onOpenApp: () -> Unit = {}
            override val onMic: () -> Unit = {}
            override val onApprove: (Int, GrantSpan) -> Unit = { _, _ -> }
            override val onDeny: (Int) -> Unit = {}
            override val onApproveInApp: () -> Unit = {}
        }

    private val preview =
        ScreenSendPreviewUi(
            appLabel = "TeknoMarket",
            redactionCount = 2,
            excerpt = "Kablosuz Kulaklık Pro ANC · 2.499 TL · [redacted:password]",
            hasPasswordField = true,
            hasImage = false,
        )

    @Test fun lookStrip() {
        captureRoboImage(File("src/test/screenshots/bubble-look-strip.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Box(Modifier.width(390.dp).background(Color(0xFF0F0E16)).padding(Space.lg)) {
                    BubbleLookStrip(onAsk = {})
                }
            }
        }
    }

    @Test fun screenDoPreview() {
        captureRoboImage(File("src/test/screenshots/bubble-screen-do-preview.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Box(Modifier.width(390.dp).background(Color(0xFF0F0E16)).padding(Space.lg)) {
                    ScreenActionPreviewCard(
                        ScreenActionPreviewUi(
                            appLabel = "WhatsApp",
                            instruction = "Ayşe'ye yarın 10'da görüşelim yaz ve gönder",
                            hasPasswordField = true,
                        ),
                        onSend = {},
                        onCancel = {},
                    )
                }
            }
        }
    }

    @Test fun screenPreview() {
        captureRoboImage(File("src/test/screenshots/bubble-screen-preview.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Box(Modifier.width(390.dp).background(Color(0xFF0F0E16)).padding(Space.lg)) {
                    ScreenSendPreviewCard(preview, onSend = {}, onCancel = {})
                }
            }
        }
    }

    @Test fun panelWithScreenPreview() {
        val ui =
            BubblePanelUi(
                header = "Ne gönderilecek",
                percent = null,
                steps = listOf(BubbleStepUi("Ekran okunmayı bekliyor", StepState.ACTIVE)),
                approval = null,
                stoppable = false,
                display = BubbleSideDisplay.EXPANDED,
                screenPreview = preview,
            )
        captureRoboImage(File("src/test/screenshots/bubble-panel-screen-preview.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Column(Modifier.width(390.dp).background(Color(0xFF0F0E16)).padding(Space.lg)) {
                    BubblePanel(ui, actions)
                }
            }
        }
    }
}
