package dev.clavent.ui

import dev.clavent.engine.DshRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.text.DateFormat
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Date
import java.util.Locale

/**
 * The backup chain: the main model leads and the backups keep their order, every pick, swap, remove and add stays wired,
 * recorded switches are named by today's chain, and a daily limit is judged in whole units.
 */
class BackupChainStitchTest {
    @Test fun `primary leads the chain and backups follow in order`() {
        val primary = DshRoute("anthropic", "claude-sonnet")
        val backups =
            listOf(
                DshRoute("openai", "gpt-4.1-mini"),
                DshRoute("gemini", "gemini-2.5-flash"),
            )
        val entries =
            backupChainEntries(
                primary = primary,
                backups = backups,
                subtitle = { it.provider },
                available = { it.provider != "gemini" },
            )
        assertEquals(listOf("claude-sonnet", "gpt-4.1-mini", "gemini-2.5-flash"), entries.map { it.model })
        assertEquals(listOf(true, false, false), entries.map { it.primary })
        assertEquals(listOf(0, 1, 2), entries.map { it.position })
        assertEquals(listOf("anthropic", "openai", "gemini"), entries.map { it.subtitle })
        assertEquals(listOf(true, true, false), entries.map { it.available })
    }

    @Test fun `a chain without backups is the primary alone`() {
        val entries =
            backupChainEntries(
                primary = DshRoute.DEFAULT,
                backups = emptyList(),
                subtitle = { "x" },
                available = { true },
            )
        assertEquals(1, entries.size)
        assertTrue(entries[0].primary)
        assertEquals(DshRoute.DEFAULT.model, entries[0].model)
    }

    private val section = File("src/main/java/dev/clavent/ui/BackupModelsSection.kt").readText()
    private val stitch = File("src/main/java/dev/clavent/ui/BackupChainStitch.kt").readText()
    private val host = File("src/main/java/dev/clavent/ui/DshModelServices.kt").readText()
    private val page = File("src/main/java/dev/clavent/ui/ModelPage.kt").readText()
    private val picker = File("src/main/java/dev/clavent/ui/ModelPicker53.kt").readText()

    @Test fun `host wires real state into the stateless slot rows`() {
        assertTrue(host.contains("backupChainEntries("))
        assertTrue(stitch.contains("internal fun backupChainEntries("))
        assertTrue(section.contains("internal fun OfflineNanoSwitchRow("))
        assertTrue(section.contains("internal fun recentFailoversUi("))
        assertTrue(section.contains("failoverHistory"))
    }

    @Test fun `add, reorder and remove paths stay wired`() {
        val all = section + stitch + host + page + picker
        assertTrue(host.contains("shownBackups.moved(1, 0)"))
        assertTrue(host.contains("app.settings.setBackupRoutes(next)"))
        assertTrue(picker.contains("internal fun backupAfterPick("))
        assertTrue(all.contains("MAX_BACKUP_ROUTES"))
        assertTrue(all.contains("R.string.dsh_backup_add"))
        assertTrue(all.contains("R.string.model_backup_swap"))
        assertTrue(all.contains("R.string.dsh_backup_remove"))
        assertTrue(all.contains("backupProviderAvailable"))
    }

    @Test fun `the token limit wins over the request limit when both are set`() {
        val row =
            dailyBudgetRow(
                tokenLimit = 500_000,
                requestLimit = 100,
                tokensUsed = 182_000,
                requestsUsed = 90,
            )!!
        assertEquals(BudgetRowKind.TOKENS, row.kind)
        assertEquals(182_000L, row.used)
        assertEquals(500_000L, row.limit)
        assertEquals(BudgetTone.OK, row.tone)
    }

    @Test fun `the request limit is used when there is no token limit`() {
        val row =
            dailyBudgetRow(
                tokenLimit = 0,
                requestLimit = 50,
                tokensUsed = 999_000,
                requestsUsed = 10,
            )!!
        assertEquals(BudgetRowKind.REQUESTS, row.kind)
        assertEquals(10L, row.used)
        assertEquals(50L, row.limit)
    }

    @Test fun `an unlimited provider gets no budget row`() {
        assertNull(dailyBudgetRow(tokenLimit = 0, requestLimit = 0, tokensUsed = 5, requestsUsed = 5))
    }

    @Test fun `the bar warns at eighty percent and is over at the limit`() {
        fun tone(used: Long): BudgetTone {
            val row = dailyBudgetRow(tokenLimit = 100, requestLimit = 0, tokensUsed = used, requestsUsed = 0)
            return row!!.tone
        }
        assertEquals(BudgetTone.OK, tone(0))
        assertEquals(BudgetTone.OK, tone(79))
        assertEquals(BudgetTone.WARN, tone(80))
        assertEquals(BudgetTone.WARN, tone(99))
        assertEquals(BudgetTone.ERROR, tone(100))
        val over = dailyBudgetRow(tokenLimit = 100, requestLimit = 0, tokensUsed = 250, requestsUsed = 0)!!
        assertEquals(BudgetTone.ERROR, over.tone)
    }

    @Test fun `failover route labels name the main route and the backups by position`() {
        val backups = listOf("b/m1", "c/m2")

        fun label(key: String) = failoverRouteLabel(key, "a/main", backups, primaryLabel = "Ana") { n -> "Yedek $n" }
        assertEquals("Ana", label("a/main"))
        assertEquals("Yedek 1", label("b/m1"))
        assertEquals("Yedek 2", label("c/m2"))
        assertEquals("gone/m9", label("gone/m9"))
    }

    @Test fun `failover labels show today or the formatted day`() {
        fun at(
            day: Int,
            hour: Int,
        ): Long =
            LocalDateTime.of(2026, 12, day, hour, 2)
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        val now = at(14, 20)
        assertEquals("Bugün", failoverDayLabel(at(14, 14), now, Locale.ROOT, todayLabel = "Bugün"))
        assertEquals(
            DateFormat.getDateInstance(DateFormat.SHORT, Locale.ROOT).format(Date(at(13, 9))),
            failoverDayLabel(at(13, 9), now, Locale.ROOT, todayLabel = "Bugün"),
        )
        assertEquals(
            DateFormat.getTimeInstance(DateFormat.SHORT, Locale.ROOT).format(Date(at(14, 14))),
            failoverTimeLabel(at(14, 14), Locale.ROOT),
        )
    }

}
