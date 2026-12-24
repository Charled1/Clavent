package dev.clavent.assistant

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.policy.GrantSpan
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.ClaventTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Stitch 26 "Konuşma" visual lock: stateless content with sample state, dark and light.
 * Record once with -Proborazzi.test.record=true, then verify without.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = dev.clavent.ui.ScreenshotTestApplication::class,
    qualifiers = "tr-rTR-w390dp-h844dp",
)
class VoiceConversationStitchScreenshotTest {
    private val sampleState =
        VoiceConversationUiState(
            sttLabel = "Türkçe · Telefonun ses tanıma özelliği",
            elapsedLabel = "02:16",
            liveTranscript = "Yarın sabah 8'e alarm kur ve Ayşe'ye geç kalacağımı yaz",
            spokenText = null,
            isListening = true,
            stateCaption = "Dinliyorum…",
            statusLines = emptyList(),
            orbLevel = ORB_LEVEL,
            orbState = VoiceOrbState.LISTENING,
            room = 0f,
            liveFrame = null,
            lastReply = "Alarm 08:00'e kuruldu. Ayşe'ye mesaj için onay gerekiyor.",
            approval =
                VoiceApprovalUi(
                    title = "Mesaj gönder: Ayşe",
                    detail = "Merhaba Ayşe, yarın sabah geç kalacağım.",
                    effectText = null,
                    scopeLine = null,
                    options = listOf(GrantSpan.ONCE, GrantSpan.TASK, GrantSpan.HOUR),
                    selectedSpan = GrantSpan.ONCE,
                    needsBiometric = false,
                    quietable = true,
                    quietAfter = false,
                    timeLeftLabel = "Kalan süre 42 sn",
                    timeLeftFraction = TIME_LEFT_FRACTION,
                    rejectLabel = "Reddet",
                ),
            notice = null,
            grantChip = null,
            micActive = true,
            spokenRepliesOn = true,
        )

    private val sampleActions =
        VoiceConversationActions(
            onMicToggle = {},
            onHangUp = {},
            onKeyboard = {},
            onSpeakerToggle = {},
            onApprovalSpanChange = {},
            onQuietChange = {},
            onApprove = {},
            onReject = {},
        )

    @androidx.compose.runtime.Composable
    private fun stillFrame(state: VoiceConversationUiState) {
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalInspectionMode provides true) {
            VoiceConversationStitch(state = state, actions = sampleActions)
        }
    }

    @Test
    fun liveReady() {
        val ready = sampleState.copy(
            elapsedLabel = "Hazır",
            liveTranscript = "Birlikte ne yapalım?",
            isListening = false,
            stateCaption = "Başlamak için mikrofona dokun",
            orbLevel = 0f,
            orbState = VoiceOrbState.IDLE,
            lastReply = null,
            approval = null,
            micActive = false,
        )
        captureRoboImage(File("src/test/screenshots/clavent-live-ready.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Box(Modifier.width(SCREEN_WIDTH_DP).height(SCREEN_HEIGHT_DP)) {
                    stillFrame(ready)
                }
            }
        }
    }

    @Test
    fun darkListeningWithApproval() {
        captureRoboImage(File("src/test/screenshots/voice-conversation-dark.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Box(
                    Modifier
                        .width(SCREEN_WIDTH_DP)
                        .height(SCREEN_HEIGHT_DP)
                        .background(Color(0xFF0F0E16))
                        .padding(8.dp),
                ) {
                    stillFrame(sampleState)
                }
            }
        }
    }

    @Test
    fun lightListeningWithApproval() {
        captureRoboImage(File("src/test/screenshots/voice-conversation-light.png")) {
            ClaventTheme(AppSettings.Theme.LIGHT) {
                Box(
                    Modifier
                        .width(SCREEN_WIDTH_DP)
                        .height(SCREEN_HEIGHT_DP)
                        .background(Color(0xFFF3F4F6))
                        .padding(8.dp),
                ) {
                    stillFrame(sampleState)
                }
            }
        }
    }

    private companion object {
        const val ORB_LEVEL = 0.6f
        const val TIME_LEFT_FRACTION = 0.7f
        val SCREEN_WIDTH_DP = 390.dp
        val SCREEN_HEIGHT_DP = 844.dp
    }
}
