package dev.clavent.bubble

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.chat.StepState
import dev.clavent.policy.GrantSpan
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Space
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale

/**
 * Stitch 27 görsel kilidi (ADR-0060): görev çalışırken onay bekleyen genişletilmiş balon kartı ve
 * bitmiş yanıtın kısa hâli. Kayıt:
 * ./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = dev.clavent.ui.ScreenshotTestApplication::class,
    qualifiers = "w390dp-h844dp",
)
class BubblePanelScreenshotTest {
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

    private val eightSteps =
        (1..8).map { i -> BubbleStepUi("Adım $i tamamlandı", if (i == 8) StepState.ACTIVE else StepState.DONE) }

    @Test fun workingWithApproval() {
        val ui =
            BubblePanelUi(
                header = "Görev çalışıyor · WhatsApp'ta mesaj hazırlanıyor…",
                percent = 67,
                steps =
                    listOf(
                        BubbleStepUi("Ayşe kişisi bulundu", StepState.DONE),
                        BubbleStepUi("Mesaj taslağı oluşturuldu", StepState.DONE),
                        BubbleStepUi("Gönderim onayı bekleniyor", StepState.ACTIVE),
                    ),
                approval =
                    BubbleApprovalUi(
                        id = 1,
                        title = "Ayşe'ye gönder",
                        detail = "Akşam eve erken geleceğim.",
                        allowInApp = false,
                        options = listOf(GrantSpan.ONCE, GrantSpan.TASK),
                    ),
                stoppable = true,
            )
        captureRoboImage(java.io.File("src/test/screenshots/bubble-panel-working.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Box(Modifier.width(390.dp).background(Color(0xFF0F0E16)).padding(Space.lg)) {
                    BubblePanel(ui, actions)
                }
            }
        }
    }

    @Test fun finishedReply() {
        val ui =
            BubblePanelUi(
                header = "Mesaj Ayşe'ye gönderildi.",
                percent = null,
                steps = emptyList(),
                approval = null,
                stoppable = false,
                compact = true,
                display = BubbleSideDisplay.DONE,
            )
        captureRoboImage(java.io.File("src/test/screenshots/bubble-panel-done.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Column(Modifier.width(390.dp).background(Color(0xFF0F0E16)).padding(Space.lg)) {
                    BubblePanel(ui, actions)
                }
            }
        }
    }

    /**
     * Device bug (Xiaomi 14T Pro, release): at the host's capped panel width, in Turkish at 1.3x font scale, the
     * approval row squeezed "İzin ver" into a one-letter-per-line pill, and a long step list let the whole panel
     * grow past half the screen. The panel must stay within 55% of the 844dp-high test screen and the approve
     * label must render on one line (visible in the golden; a compose-rule lineCount assert cannot host an
     * Activity under Robolectric in this setup, see ChartA11yTest). The height cap is asserted in the layout
     * measure pass: Roborazzi's verify path draws without reliably dispatching post-layout callbacks.
     */
    @Test fun longStepsWithApprovalTurkishLargeFont() {
        val ui =
            BubblePanelUi(
                header = "Görev çalışıyor · Telefonda komut çalıştırılıyor…",
                percent = 40,
                steps = eightSteps,
                approval =
                    BubbleApprovalUi(
                        id = 7,
                        title = "android_shell",
                        detail = "ls -la /sdcard/\ncat /sdcard/notlar.txt",
                        allowInApp = false,
                        options = listOf(GrantSpan.ONCE, GrantSpan.TASK, GrantSpan.HOUR),
                    ),
                stoppable = true,
            )
        // Robolectric's qualifiers carry no locale in this setup, so switch the app resources (and the default
        // locale the capture activity inherits) to Turkish for the capture, then put everything back.
        val app = RuntimeEnvironment.getApplication()
        val originalLocale = Locale.getDefault()
        val originalConfig = Configuration(app.resources.configuration)
        val turkishConfig =
            Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag("tr-TR")) }
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            app.resources.updateConfiguration(turkishConfig, app.resources.displayMetrics)
            captureRoboImage(java.io.File("src/test/screenshots/bubble-panel-approval-tr-large.png")) {
                CompositionLocalProvider(
                    LocalConfiguration provides turkishConfig,
                    LocalDensity provides Density(LocalDensity.current.density, LARGE_FONT_SCALE),
                ) {
                    ClaventTheme(AppSettings.Theme.DARK) {
                        Box(Modifier.width(390.dp).background(Color(0xFF0F0E16)).padding(Space.lg)) {
                            BubblePanel(
                                ui,
                                actions,
                                Modifier.widthIn(max = HOST_PANEL_MAX_WIDTH_DP.dp).layout { measurable, constraints ->
                                    val placeable = measurable.measure(constraints)
                                    val heightDp = placeable.height / density
                                    assertTrue(
                                        "panel ${heightDp}dp exceeds 55% of ${SCREEN_HEIGHT_DP}dp",
                                        heightDp <= SCREEN_HEIGHT_DP * MAX_HEIGHT_FRACTION + 1,
                                    )
                                    layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
                                },
                            )
                        }
                    }
                }
            }
        } finally {
            Locale.setDefault(originalLocale)
            app.resources.updateConfiguration(originalConfig, app.resources.displayMetrics)
        }
    }

    /** No pending approval: the panel is compact (header + current step + actions), whatever the step list length. */
    @Test fun workingWithoutApprovalIsCompact() {
        val ui =
            BubblePanelUi(
                header = "Görev çalışıyor · Ekran okunuyor…",
                percent = 75,
                steps = eightSteps,
                approval = null,
                stoppable = true,
            )
        captureRoboImage(java.io.File("src/test/screenshots/bubble-panel-working-compact.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Box(Modifier.width(390.dp).background(Color(0xFF0F0E16)).padding(Space.lg)) {
                    BubblePanel(
                        ui,
                        actions,
                        Modifier.widthIn(max = HOST_PANEL_MAX_WIDTH_DP.dp).layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            val heightDp = placeable.height / density
                            assertTrue(
                                "compact panel ${heightDp}dp taller than the 55% cap",
                                heightDp <= SCREEN_HEIGHT_DP * MAX_HEIGHT_FRACTION + 1,
                            )
                            layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
                        },
                    )
                }
            }
        }
    }

    /** Slim running pill: dot + short current step + percent only, one line, wrapping its content. */
    @Test fun runningPill() {
        val ui =
            BubblePanelUi(
                header = "Görev çalışıyor · Düşünüyor…",
                percent = 67,
                steps =
                    listOf(
                        BubbleStepUi("Ayşe kişisi bulundu", StepState.DONE),
                        BubbleStepUi("Maç detayını çek ve anlat lütfen", StepState.ACTIVE),
                    ),
                approval = null,
                stoppable = true,
                display = BubbleSideDisplay.PILL,
            )
        captureRoboImage(java.io.File("src/test/screenshots/bubble-panel-pill.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Box(Modifier.width(390.dp).background(Color(0xFF0F0E16)).padding(Space.lg)) {
                    BubblePanel(ui, actions)
                }
            }
        }
    }

    /** Pending approval strip: dot + short question + Deny/Allow on one line; scope chip stays expanded-only. */
    @Test fun approvalStrip() {
        val ui =
            BubblePanelUi(
                header = "Görev çalışıyor · Onay bekleniyor",
                percent = 67,
                steps = listOf(BubbleStepUi("Gönderim onayı bekleniyor", StepState.ACTIVE)),
                approval =
                    BubbleApprovalUi(
                        id = 1,
                        title = "Ayşe'ye gönderme onayı ver",
                        detail = "Akşam eve erken geleceğim.",
                        allowInApp = false,
                        options = listOf(GrantSpan.ONCE, GrantSpan.TASK),
                    ),
                stoppable = true,
                display = BubbleSideDisplay.APPROVAL_STRIP,
            )
        captureRoboImage(java.io.File("src/test/screenshots/bubble-panel-approval-strip.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Box(Modifier.width(390.dp).background(Color(0xFF0F0E16)).padding(Space.lg)) {
                    BubblePanel(ui, actions)
                }
            }
        }
    }

    /** Expanded running panel: task header, current step, and Stop / Open app / mic on one row. */
    @Test fun expandedWorking() {
        val ui =
            BubblePanelUi(
                header = "Görev çalışıyor · Ekran okunuyor…",
                percent = 75,
                steps = eightSteps,
                approval = null,
                stoppable = true,
                display = BubbleSideDisplay.EXPANDED,
            )
        captureRoboImage(java.io.File("src/test/screenshots/bubble-panel-expanded.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Box(Modifier.width(390.dp).background(Color(0xFF0F0E16)).padding(Space.lg)) {
                    BubblePanel(
                        ui,
                        actions,
                        Modifier.widthIn(max = HOST_PANEL_MAX_WIDTH_DP.dp),
                    )
                }
            }
        }
    }

    private companion object {
        const val HOST_PANEL_MAX_WIDTH_DP = 320
        const val SCREEN_HEIGHT_DP = 844
        const val MAX_HEIGHT_FRACTION = 0.55f
        const val LARGE_FONT_SCALE = 1.3f
    }
}
