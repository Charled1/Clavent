package dev.clavent.ledger

import android.content.res.Resources
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.automation.TaskRunState
import dev.clavent.futures.Kind
import dev.clavent.futures.Position
import dev.clavent.mcp.UndoLedger
import dev.clavent.mcp.snapshot
import dev.clavent.ui.approvalToolName
import dev.clavent.ui.chat.StepVoice
import dev.clavent.ui.settings.parseWhatDidIActions
import dev.clavent.ui.toolNameRes
import java.io.File
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.util.Locale

/** What today's thinking cost: tokens always, money only where the service said it. */
data class ThinkingToday(
    val turns: Int,
    val tokens: Long,
    val usd: Double?,
    /** 0..1 of the main service's own daily limit; null while it has none. */
    val used: Float?,
)

/** Blocking reads: call off the main thread. A store that fails leaves its part out, never the page. */
internal object LedgerData {
    fun read(app: ClaventApp): List<LedgerEntry> {
        val logs = File(app.filesDir, "logs")
        // Both files: the search goes back as far as the record itself does.
        val lines = listOf("audit.log.1", "audit.log").flatMap { name -> runCatching { File(logs, name).readLines() }.getOrDefault(emptyList()) }
        val trades = runCatching { app.futures.store.positions().filter { it.kind == Kind.REAL && !it.unfilled } }.getOrDefault(emptyList())
        val jobs =
            app.tasks.runHistory.value
                .filter { it.state == TaskRunState.SUCCEEDED || it.state == TaskRunState.FAILED }
                .map { LedgerJob(it.id, Instant.ofEpochMilli(it.endedAt ?: it.startedAt ?: it.createdAt), it.request.name, !it.needsAttention) }
        return Ledger.of(parseWhatDidIActions(lines), UndoLedger.shared.snapshot(), trades.map { trade(app.resources, it, app.mainMoneyPrefs.hideAmounts.value) }, jobs)
    }

    /** The trade in one line, with the most it can lose while that is known. */
    private fun trade(
        res: Resources,
        p: Position,
        hidden: Boolean,
    ): LedgerTrade {
        val name = p.symbol.removeSuffix("USDT")
        val risk = p.initialRisk?.takeIf { !hidden && it > 0 }?.let { amount(it, res.configuration.locales[0]) }
        val pnl = p.pnl
        val title =
            when {
                p.closedAt != null && pnl != null && !hidden -> res.getString(R.string.ledger_trade_closed, name, amount(pnl, res.configuration.locales[0]))
                p.closedAt != null -> res.getString(R.string.ledger_trade_over, name)
                risk != null -> res.getString(R.string.ledger_trade_risk, name, risk)
                else -> res.getString(R.string.ledger_trade_open, name)
            }
        return LedgerTrade(p.id, Instant.ofEpochMilli(p.openedAt), title, p.closedAt == null)
    }

    private fun amount(
        value: Double,
        locale: Locale,
    ): String = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 2 }.format(value) + " USDT"

    fun thinking(app: ClaventApp): ThinkingToday {
        val day = LocalDate.now()
        val (turns, tokens) = app.usage.day(day)
        val provider = app.settings.dshProvider.value
        val budget = app.dshProviders.budget(provider)
        val (asked, spent) = app.usage.dayProvider(day, provider)
        val used =
            when {
                budget.dailyTokens > 0 -> spent.toFloat() / budget.dailyTokens
                budget.dailyRequests > 0 -> asked.toFloat() / budget.dailyRequests
                else -> null
            }
        return ThinkingToday(turns, tokens, app.usage.dayCost(day), used?.coerceIn(0f, 1f))
    }

    /** The line in words: what was done, never a tool's name. */
    fun words(
        e: LedgerEntry,
        res: Resources,
    ): String {
        if (e.tool.isEmpty()) return e.title
        // What did not happen is called by its name, never told as done.
        if (e.refused) toolNameRes(approvalToolName(e.tool))?.let { return res.getString(it) }
        val voice = StepVoice.of(e.tool, "")
        return if (voice.arg == null) res.getString(voice.did) else res.getString(voice.did, voice.arg)
    }

    /** What the record adds to the words; a raw call or the tool's own name says nothing to a person. */
    fun detail(e: LedgerEntry): String? {
        if (e.tool.isEmpty()) return null
        val bare = e.tool.substringAfterLast("__").replace('_', ' ')
        return e.title.takeIf { it != bare && it.isNotBlank() && it.first() !in "{[" }
    }
}
