package dev.clavent.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.R
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.notify.NotificationChannels
import dev.clavent.policy.GrantRecord
import dev.clavent.policy.GrantSpan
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
 * 2.0 ayar sayfaları (Stitch 11/12/13) görsel kilidi (ADR-0060): each page's stateless blocks with
 * sample state, dark theme, recorded once and compared after. Record:
 * ./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = dev.clavent.ui.ScreenshotTestApplication::class,
    qualifiers = "w390dp-h844dp",
)
class SettingsStitchScreenshotTest {
    @Composable
    private fun Frame(content: @Composable () -> Unit) {
        ClaventTheme(AppSettings.Theme.DARK) {
            androidx.compose.material3.Surface(
                color = Cp.colors.bgBase,
                contentColor = Cp.colors.labelPrimary,
            ) {
                Box(Modifier.width(390.dp).background(Cp.colors.bgBase).padding(Space.page)) {
                    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) { content() }
                }
            }
        }
    }

    @Config(qualifiers = "tr-w390dp-h1400dp-xhdpi")
    @Test fun securityAndApprovals() {
        captureRoboImage(java.io.File("src/test/screenshots/settings-security.png")) {
            Frame {
                AskView(AskUi(mode = 1, unaskedMinutes = 7, grants = 2), AskActs())
                AskBody(stringResource(R.string.ask_which)) { ModeWays(1) {} }
                HardlineCard()
            }
        }
    }

    @Config(qualifiers = "tr-w390dp-h1400dp-xhdpi")
    @Test fun grants() {
        captureRoboImage(java.io.File("src/test/screenshots/settings-approvals.png")) {
            Frame {
                MoneyHeadline(androidx.compose.ui.res.pluralStringResource(R.plurals.rights_grants, 1, 1))
                GrantCard(sampleGrant()) {}
                PlainSection(stringResource(R.string.ask_short)) { QuietWindowLine(active = true, leftMin = 7) {} }
            }
        }
    }

    @Config(qualifiers = "tr-w390dp-h7000dp-xhdpi")
    @Test fun limits() {
        captureRoboImage(java.io.File("src/test/screenshots/settings-limits.png")) {
            Frame {
                AgentLimitsContent(dev.clavent.engine.AgentLimits(), {}, {})
            }
        }
    }

    @Config(qualifiers = "tr-w390dp-h1400dp-xhdpi")
    @Test fun notifications() {
        val kinds = NotificationChannels.kinds
        captureRoboImage(java.io.File("src/test/screenshots/settings-notifications.png")) {
            Frame {
                val context = androidx.compose.ui.platform.LocalContext.current
                val nights = QuietNights(context.getSharedPreferences("quiet-shot", android.content.Context.MODE_PRIVATE))
                nights.set(QuietNight(true, "23:00", "07:30"))
                AskBody(stringResource(R.string.tell_ask_quiet)) { QuietHoursChoice(nights) }
                PlainSection(stringResource(R.string.notify_channels)) {
                    kinds.take(3).forEachIndexed { i, k -> KindRow(k, on = i != 1) {} }
                    KindsFold(R.string.notify_group_other, kinds.filterNot { it.task }, kinds.drop(6).associate { it.id to true }, last = true)
                }
            }
        }
    }

    private fun sampleGrant(): GrantRecord =
        GrantRecord(
            id = "sample",
            span = GrantSpan.ALWAYS,
            tool = "notif_reply",
            pkg = "example.post",
            pkgLabel = "Posta Örneği",
            action = null,
            turnKey = null,
            target = null,
            targetMasked = null,
            targetLabel = "Örnek Kişi",
            createdAt = System.currentTimeMillis(),
            createdElapsed = 0L,
            expiresAt = null,
            expiresElapsed = null,
            origin = "",
        )
}
