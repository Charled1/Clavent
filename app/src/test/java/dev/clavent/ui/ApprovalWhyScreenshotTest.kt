package dev.clavent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.policy.AccessLevel
import dev.clavent.policy.ApprovalWhy
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Stitch 34 ("Neden soruldu?"): the approval why body — outward pill, per-app setting pill, current
 * mode pill, the per-mode table with the current row lit, the app-setting link and the hardline
 * footer (ADR-0060 golden). Record: -Proborazzi.test.record=true
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = dev.clavent.ui.ScreenshotTestApplication::class,
    qualifiers = "w390dp-h844dp",
)
class ApprovalWhyScreenshotTest {
    @Test fun approvalWhyBody() {
        val model =
            ApprovalWhy.model(
                ApprovalWhy.Ask(
                    tool = "notif_reply",
                    kind = ApprovalKind.MESSAGE,
                    outward = true,
                    appLabel = "WhatsApp",
                    appLevel = AccessLevel.ASK,
                    modeIndex = 0,
                ),
            )
        captureRoboImage(java.io.File("src/test/screenshots/approval-why.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Box(
                    Modifier.width(390.dp).background(Cp.colors.bgBase).padding(Space.page),
                ) {
                    ApprovalWhyContent(model, onAppAccess = {})
                }
            }
        }
    }
}
