package dev.clavent.futures

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.util.SortedMap

/** The account a report belongs to, read in one step so its name and its environment always match. */
data class ReportAccount(
    val contextId: String,
    val demo: Boolean,
)

/**
 * Writes the report of each finished Istanbul day of the active account (ADR-0095). One journal row per account and day
 * holds it, so a second run replaces the row and never adds one. It reads stored trades only: no model, network, notice
 * or rule change.
 */
class DailyReports(
    private val store: FuturesStore,
    private val clock: () -> Long,
    private val paperResetAt: () -> Long,
    private val account: suspend () -> ReportAccount,
) {
    private class Seen(
        val contextId: String,
        val today: LocalDate,
        val changes: Long,
        val at: Long,
    )

    private val writing = Mutex()

    @Volatile private var seen: Seen? = null

    /** Whether a day still lacks its report, or the store changed an hour or more ago and may hold a late result. */
    suspend fun due(): Boolean {
        val now = clock()
        val today = TradingDay.dayOf(now)
        val last = seen
        return when {
            now < DailyReportBuilder.startOf(today) + SETTLE_MS -> false
            last == null || last.today != today -> true
            last.changes != store.changes.value && now - last.at >= RECHECK_MS -> true
            else -> last.contextId != account().contextId
        }
    }

    /** Writes what the last [CATCH_UP_DAYS] days miss, refreshes the newest [OPEN_DAYS]; returns the rows saved. */
    suspend fun write(): Int =
        writing.withLock {
            val now = clock()
            val today = TradingDay.dayOf(now)
            val owner = account()
            val changes = store.changes.value
            val known = stored(owner.contextId).associateBy { it.date }.toSortedMap()
            val data = load(owner)
            var saved = 0
            for (back in CATCH_UP_DAYS downTo 1) {
                val day = today.minusDays(back.toLong())
                val old = known[day]
                val fresh = if (old != null && back > OPEN_DAYS) null else build(data, day, known, now)
                val report = replacing(old, fresh)
                if (report != null) {
                    save(owner.contextId, report)
                    known[day] = report
                    saved++
                }
            }
            seen = Seen(owner.contextId, today, changes, now)
            saved
        }

    /** The running day as it stands; never stored. */
    suspend fun today(): DailyReport? {
        val owner = account()
        val now = clock()
        val known = stored(owner.contextId).associateBy { it.date }.toSortedMap()
        return build(load(owner), TradingDay.dayOf(now), known, now)
    }

    /** Stored reports of the active account, newest first. */
    suspend fun all(): List<DailyReport> = stored(account().contextId)

    /** What to store for a day: null when there is nothing, or nothing but the time would change. */
    private fun replacing(
        old: DailyReport?,
        fresh: DailyReport?,
    ): DailyReport? {
        if (fresh == null || old == null) return fresh
        // The claim and its verdict stay as first written: a claim changed after its trades are known tests nothing.
        val report = fresh.copy(writtenAt = old.writtenAt, check = old.check, hypothesis = old.hypothesis)
        return report.takeUnless { it.copy(updatedAt = old.updatedAt) == old }
    }

    private fun build(
        data: DailyReportData,
        day: LocalDate,
        known: SortedMap<LocalDate, DailyReport>,
        now: Long,
    ): DailyReport? {
        val before = known.headMap(day)
        val claim = if (before.isEmpty()) null else before.getValue(before.lastKey()).hypothesis
        return DailyReportBuilder.build(data, day, paperResetAt(), claim, now)
    }

    private fun load(owner: ReportAccount) =
        DailyReportData(
            owner,
            store.positions(),
            store.proposals(Int.MAX_VALUE),
            store.journal(Int.MAX_VALUE),
            store.strategies(),
            store.strategyTrades(),
        )

    private fun stored(contextId: String): List<DailyReport> =
        store.journal(Int.MAX_VALUE)
            .filter { it.contextId == contextId && it.id.startsWith(PREFIX) }
            .mapNotNull { runCatching { json.decodeFromString<DailyReport>(it.text) }.getOrNull() }
            .sortedByDescending { it.day }

    private fun save(
        contextId: String,
        report: DailyReport,
    ) = store.appendJournal(
        JournalLine(
            id = "$PREFIX$contextId-${report.day}",
            at = report.writtenAt,
            event = JournalEvent.SYSTEM,
            kind = Kind.REAL,
            text = json.encodeToString(report),
            contextId = contextId,
        ),
    )

    companion object {
        const val PREFIX = "daily-report-"
        const val CATCH_UP_DAYS = 7

        /** Binance may confirm a close a day late; until then the numbers of a day may still change. */
        const val OPEN_DAYS = 2

        /** Virtual trades of the last minutes are settled by the first learning rounds after midnight. */
        const val SETTLE_MS = 10 * 60_000L
        const val RECHECK_MS = 3_600_000L
        internal val json = Json { ignoreUnknownKeys = true }
    }
}
