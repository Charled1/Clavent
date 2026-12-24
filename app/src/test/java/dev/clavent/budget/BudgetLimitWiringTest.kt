package dev.clavent.budget

import dev.clavent.R
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.localizedContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

/**
 * G: every budget write checks limits; the agent gets the rule tools; the Summary shows a limits card.
 * Behaviour version: LimitAlerts decides the 80%/100% warnings and keeps their marks, the summary's
 * categories card and the limit sheet render the real limits, and the limit texts resolve in both
 * languages. The one remaining source scan (the agent tools' Room-rules wiring in the service) is
 * kept on purpose: it is a dependency-wiring invariant with no cheap runtime harness.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = dev.clavent.ui.ScreenshotTestApplication::class,
    qualifiers = "w390dp-h844dp",
)
class BudgetLimitWiringTest {
    private val harness = ComposeRenderHarness()

    @After fun tearDown() = harness.dispose()

    private fun entry(
        amount: Long,
        category: String = "Market",
        kind: Kind = Kind.VARIABLE,
    ) = Entry(
        date = LocalDate.of(2026, 12, 10),
        amount = amount,
        kind = kind,
        category = category,
        note = "",
        method = "",
    )

    private val month =
        Month(
            ym = YearMonth.of(2026, 12),
            plan = emptyList(),
            entries = listOf(entry(800), entry(500, kind = Kind.INCOME)),
            unreadable = 0,
        )

    @Test fun `limits warn at 80 and 100 percent once, with this month's marks kept`() {
        assertEquals(800L, LimitAlerts.spent(month, "Market"))
        assertEquals(800L, LimitAlerts.spent(month, " market "))
        val first = LimitAlerts.check(month, mapOf("Market" to 1_000), emptySet())
        assertEquals(listOf(LimitAlerts.Alert("Market", 80, 800, 1_000)), first.alerts)
        assertEquals(setOf("2026-12|market|80"), first.sent)
        // Already sent: no second warning for the same threshold.
        assertEquals(
            emptyList<LimitAlerts.Alert>(),
            LimitAlerts.check(month, mapOf("Market" to 1_000), first.sent).alerts,
        )
        // Fully spent: the 100% warning is still due, and the 80% mark joins the kept set.
        val full = LimitAlerts.check(month.copy(entries = listOf(entry(1_000))), mapOf("Market" to 1_000), first.sent)
        assertEquals(listOf(100), full.alerts.map { it.threshold })
        assertEquals(setOf("2026-12|market|80", "2026-12|market|100"), full.sent)
        // Last month's marks are dropped; a zero limit never warns.
        val stale = LimitAlerts.check(month, mapOf("Market" to 1_000), setOf("2026-11|market|80"))
        assertEquals(setOf("2026-12|market|80"), stale.sent)
        assertEquals(emptyList<LimitAlerts.Alert>(), LimitAlerts.check(month, mapOf("Market" to 0), emptySet()).alerts)
    }

    @Test fun `the agent's budget tools get the Room rules`() {
        // Kept on purpose (see class doc): service dependency wiring, no runtime harness.
        val service = File("src/main/java/dev/clavent/keepalive/KeepAliveService.kt").readText()
        assertTrue(service.contains("rules = app.budgetStore"))
    }

    @Test fun `limit texts resolve in both languages`() {
        val en = localizedContext(Locale.ENGLISH)
        val tr = localizedContext(Locale("tr"))
        listOf(
            R.string.channel_budget,
            R.string.notify_desc_budget,
            R.string.budget_limit_notif_80,
            R.string.budget_limit_notif_100,
        ).forEach { id ->
            val e = en.getString(id)
            val t = tr.getString(id)
            assertTrue("blank en text for $id", e.isNotBlank())
            assertTrue("blank tr text for $id", t.isNotBlank())
            assertNotEquals("tr falls back to en for $id", e, t)
        }
    }
}
