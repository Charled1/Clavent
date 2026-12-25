package dev.clavent.ui.futures

import android.app.Application
import android.app.NotificationManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.futures.AgentRules
import dev.clavent.futures.ChangeEvidence
import dev.clavent.futures.Cond
import dev.clavent.futures.FuturesNotifier
import dev.clavent.futures.LearnedAction
import dev.clavent.futures.LearnedRule
import dev.clavent.futures.RuleChange
import dev.clavent.futures.RuleMode
import dev.clavent.futures.Side
import dev.clavent.futures.Summary
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Group
import dev.clavent.ui.theme.page
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.util.Locale

/** ADR-0079: how a decision of the agent reads in the list and in its notice. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w360dp-h900dp")
class RuleChangeRowTest {
    private val locale = Locale.getDefault()
    private val at = Instant.parse("2026-12-19T09:04:00Z").toEpochMilli()
    private val rule = LearnedRule("L3", "Gece yarısından sonra kısa yönde açma", Cond.SideIs(Side.SHORT), RuleMode.WARN, null, at, "ctx")
    private val leverage =
        RuleChange(at, "leverage", 5.0, 10.0, "agent", "Son 12 sanal işlemin 9'unda teminat yetmediği için miktar yarıya indi.")
    private val blocks =
        RuleChange(
            at, "learnedRule:L3", null, null, "agent", "",
            ruleKey = "L3", learned = LearnedAction.TO_BLOCK, rule = rule, evidence = ChangeEvidence(12, -0.4),
        )

    @Before fun fixLocale() = Locale.setDefault(Locale.forLanguageTag("tr-TR"))

    @After fun restoreLocale() = Locale.setDefault(locale)

    @Test fun decisionsDark() = shot("rule-decisions-dark", AppSettings.Theme.DARK)

    @Test fun decisionsLight() = shot("rule-decisions-light", AppSettings.Theme.LIGHT)

    private fun shot(
        name: String,
        theme: AppSettings.Theme,
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        val undone = RuleChange(at - 86_400_000, "R6", 5.0, 9.0, "agent", "Üst üste dört kazanç geldi.", ruleKey = "R6")
        val rows =
            listOf(
                RuleChangeView(leverage, null, undoable = true, undone = false),
                RuleChangeView(blocks, null, undoable = true, undone = false),
                RuleChangeView(
                    RuleChange(
                        at - 3 * 86_400_000,
                        "R8b",
                        2.5,
                        2.0,
                        "agent",
                        "",
                        ruleKey = "R8B",
                        evidence = ChangeEvidence(34, 0.41, normalAvgR = 0.18),
                    ),
                    Summary(8, 0.5, 0.32, 1.0, 2.5),
                    undoable = true,
                    undone = false,
                ),
                RuleChangeView(
                    RuleChange(at - 3_600_000, "R6", 9.0, 5.0, "user", "revert", ruleKey = "R6", undoes = undone.id),
                    null,
                    undoable = false,
                    undone = false,
                ),
                RuleChangeView(undone, Summary(2, 0.0, -1.0, 2.0, -2.0), undoable = false, undone = true),
            )
        ClaventTheme(theme) {
            Box(Modifier.width(360.dp).page()) {
                Group("Son kararlar") { rows.forEach { RuleChangeRow(it) {} } }
            }
        }
    }

    @Test fun theNoticeSaysWhatAndWhyAndOffersTheWayBack() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val manager = shadowOf(app.getSystemService(NotificationManager::class.java))
        val notifier = FuturesNotifier(app)
        notifier.ruleChanged(leverage)
        val notice = manager.allNotifications.single()
        assertEquals("Kaldıraç 5× → 10×", shadowOf(notice).contentTitle)
        assertTrue(shadowOf(notice).contentText.toString(), shadowOf(notice).contentText.toString().contains("teminat yetmediği"))
        val undo = notice.actions.single()
        assertEquals("Geri al", undo.title)
        assertTrue("a locked phone must not move a rule", undo.isAuthenticationRequired)

        notifier.ruleUndone(leverage, AgentRules.Outcome.Done(leverage.copy(old = 10.0, new = 5.0, by = "user", undoes = leverage.id)))
        val back = manager.allNotifications.single()
        assertEquals("Kaldıraç yeniden 5×", shadowOf(back).contentText)
        assertTrue(back.actions.isNullOrEmpty())

        notifier.ruleChanged(blocks)
        assertEquals("another rule keeps its own notice", 2, manager.size())
        notifier.clearRuleChange(blocks)
        assertEquals(1, manager.size())
    }
}
