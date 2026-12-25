package dev.clavent.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.R
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.engine.AgentLimits
import dev.clavent.notify.NotificationChannels
import dev.clavent.policy.GrantRecord
import dev.clavent.policy.GrantSpan
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 2.0 ayar sayfaları (Stitch 11/12/13) görsel kilidi (ADR-0060): each page's stateless blocks with
 * sample state, dark theme, recorded once and compared after. Record:
 * ./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = ScreenshotTestApplication::class,
    qualifiers = "w390dp-h844dp",
)
class SettingsStitchScreenshotTest {
    @Composable
    private fun Frame(content: @Composable () -> Unit) {
        ClaventTheme(AppSettings.Theme.DARK) {
            Surface(
                color = Cp.colors.bgBase,
                contentColor = Cp.colors.labelPrimary,
            ) {
                Box(Modifier.width(390.dp).page().padding(Space.page)) {
                    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) { content() }
                }
            }
        }
    }

    @Config(qualifiers = "tr-w390dp-h1400dp-xhdpi")
    @Test
    fun securityAndApprovals() {
        captureRoboImage(File("src/test/screenshots/settings-security.png")) {
            Frame {
                AskView(AskUi(mode = 1, unaskedMinutes = 7, grants = 2), AskActs())
                AskBody(stringResource(R.string.ask_which)) { ModeWays(1) {} }
                HardlineCard()
            }
        }
    }

    @Config(qualifiers = "tr-w390dp-h1400dp-xhdpi")
    @Test
    fun grants() {
        captureRoboImage(File("src/test/screenshots/settings-approvals.png")) {
            Frame {
                MoneyHeadline(pluralStringResource(R.plurals.rights_grants, 1, 1))
                GrantCard(sampleGrant()) {}
                PlainSection(stringResource(R.string.ask_short)) { QuietWindowLine(active = true, leftMin = 7) {} }
            }
        }
    }

    @Config(qualifiers = "tr-w390dp-h7000dp-xhdpi")
    @Test
    fun limits() {
        captureRoboImage(File("src/test/screenshots/settings-limits.png")) {
            Frame {
                AgentLimitsContent(AgentLimits(), {}, {})
            }
        }
    }

    @Config(qualifiers = "tr-w390dp-h1400dp-xhdpi")
    @Test
    fun notifications() {
        val kinds = NotificationChannels.kinds
        captureRoboImage(File("src/test/screenshots/settings-notifications.png")) {
            Frame {
                val context = LocalContext.current
                val nights = QuietNights(context.getSharedPreferences("quiet-shot", Context.MODE_PRIVATE))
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
