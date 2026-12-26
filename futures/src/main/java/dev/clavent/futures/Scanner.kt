package dev.clavent.futures

import dev.clavent.automation.RunResult
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

data class Candidate(
    val symbol: String,
    val side: Side,
    val why: String,
)

/** What happened to one coin in a scan pass; LIMIT has an empty symbol and the count of coins left unscanned. */
enum class ScanOutcome { NO_DATA, TREND_FLAT, BTC_DOWN, FAR_FROM_EMA, NO_ATR, BAD_EMA, PROPOSED, PAPER, BLOCKED, NO_SETUP, FAILED, LIMIT }

@Serializable
data class ScanCoin(
    val symbol: String,
    val outcome: ScanOutcome,
    val args: List<String> = emptyList(),
    val reading: MarketReading? = null,
    val ranking: OpportunityScore? = null,
)

/** The prefilter's verdict on one snapshot: a candidate, or why it was dropped. */
sealed interface Screened {
    data class Pass(
        val candidate: Candidate,
    ) : Screened

    data class Rejected(
        val outcome: ScanOutcome,
        val args: List<String> = emptyList(),
    ) : Screened
}

/** One automatic entry per active scan, bound to its symbol and direction. */
class ScanEntries {
    private val offers = ConcurrentHashMap<String, ScanOffer>()
    private val readings = ConcurrentHashMap<String, MarketReading>()
    private val active = ConcurrentHashMap<String, Candidate>()

    internal fun begin(
        id: String,
        candidate: Candidate,
    ) {
        active[id] = candidate
    }

    internal fun observe(
        id: String,
        reading: MarketReading,
    ) {
        active.computeIfPresent(id) { _, candidate ->
            if (candidate.symbol == reading.symbol) readings[id] = reading
            candidate
        }
    }

    @Synchronized internal fun stage(
        id: String,
        offer: ScanOffer,
    ): Boolean {
        val p = offer.proposal
        if (!claim(id, p.symbol, p.side)) return false
        offers[id] = offer
        return true
    }

    @Synchronized internal fun collect(id: String): ScanOffer? {
        active.remove(id)
        return offers.remove(id)
    }

    internal fun finish(id: String): MarketReading? {
        active.remove(id)
        return readings.remove(id)
    }

    internal fun claim(
        id: String,
        symbol: String,
        side: Side,
    ): Boolean {
        val candidate = active[id] ?: return false
        return candidate.symbol == symbol && candidate.side == side && active.remove(id, candidate)
    }
}

class Scanner(
    private val market: suspend (String) -> MarketSnapshot?,
    private val enabled: () -> Boolean,
    private val watchlist: () -> List<String>,
    private val intervalMin: () -> Int,
    private val limit: () -> Int,
    private val store: FuturesStore,
    private val run: suspend (String) -> RunResult,
    private val clock: () -> Long,
    private val contextId: suspend () -> String? = { null },
    private val beforeTick: suspend () -> Unit = {},
    /** Asked each tick; non-null skips the pass without spending its slot (4b). */
    private val pause: suspend () -> ScanPause? = { null },
    private val onPause: (ScanPause?) -> Unit = {},
    private val entries: ScanEntries = ScanEntries(),
    private val futures: Futures? = null,
    /** The scan's model run failed (A3): told once per failure streak, so the user hears it without spam. */
    private val onRunFailed: (String) -> Unit = {},
) {
    private var runFailing = false

    private var lastRunAt: Long? = null
    private var activeContext: String? = null

    suspend fun tick() {
        if (!enabled()) return
        val paused =
            try {
                pause()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        onPause(paused)
        if (paused != null) return
        try {
            beforeTick()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Unit
        }
        val now = clock()
        activeContext = contextId()
        val intervalMs = intervalMin().coerceAtLeast(1) * 60_000L
        val previous = lastRunAt ?: lastPass(now)
        lastRunAt = previous
        if (previous != null && now - previous < intervalMs) return
        lastRunAt = now
        val counts = IntArray(2)
        val coins = mutableListOf<ScanCoin>()
        val offers = mutableListOf<ScanOffer>()
        try {
            scan(now, counts, coins, offers)
            decide(now, coins, offers)
        } finally {
            store.appendJournal(
                JournalLine(
                    id = ScanSummary.slotId(activeContext, now),
                    at = now,
                    event = JournalEvent.SYSTEM,
                    kind = Kind.PAPER,
                    text = "scan-summary scanned=${counts[0]} candidates=${counts[1]}" + ScanSummary.detailSuffix(coins),
                    contextId = activeContext,
                ),
            )
        }
    }

    /** Ranks the ideas found so far, has the best one voted on and writes the outcome to its coin. */
    private suspend fun decide(
        since: Long,
        coins: MutableList<ScanCoin>,
        offers: MutableList<ScanOffer>,
    ) {
        if (offers.isEmpty() || !enabled()) return
        if (contextId() != activeContext || pause() != null) return
        val ranks = futures?.rankScan(offers.toList(), enabled).orEmpty()
        offers.clear()
        coins.indices.forEach { i ->
            val coin = coins[i]
            val rank = ranks[coin.symbol] ?: return@forEach
            val outcome = if (rank.reason == RankReason.SELECTED) candidateOutcome(coin.symbol, since) else coin
            coins[i] = outcome.copy(reading = coin.reading, ranking = rank)
        }
    }

    /** When this account was last scanned, from the journal: a restarted app keeps the rhythm. */
    private fun lastPass(now: Long): Long? =
        store.journal(LAST_PASS_LOOKBACK)
            .firstOrNull { it.at <= now && it.contextId == activeContext && ScanSummary.parse(it) != null }
            ?.at

    /** One pass over the watchlist; [counts] gets symbols loaded (0) and prefilter candidates (1). */
    private suspend fun scan(
        now: Long,
        counts: IntArray,
        coins: MutableList<ScanCoin>,
        offers: MutableList<ScanOffer>,
    ) {
        val watch = watchlist().distinct()
        if (watch.isEmpty()) return
        val available = limit() - analysesToday()
        if (available <= 0) {
            coins += ScanCoin("", ScanOutcome.LIMIT, listOf(watch.size.toString()))
            return
        }
        val snapshots =
            watch.associateWith { symbol ->
                if (!enabled()) return
                try {
                    market(symbol)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }
        val symbols =
            if (available < watch.size) {
                watch.sortedByDescending {
                    snapshots[it]?.priorTurnover?.takeIf(Double::isFinite) ?: 0.0
                }
            } else {
                watch
            }
        for ((index, symbol) in symbols.withIndex()) {
            if (!enabled() || contextId() != activeContext) return
            val left = (symbols.size - index).toString()
            if (analysesToday() >= limit()) {
                coins += ScanCoin("", ScanOutcome.LIMIT, listOf(left))
                return
            }
            val snapshot = snapshots[symbol]
            if (snapshot == null) {
                store.appendJournal(
                    JournalLine(
                        id = "scan-unknown-${UUID.randomUUID()}",
                        at = now,
                        event = JournalEvent.SYSTEM,
                        kind = Kind.PAPER,
                        text = "unknown symbol skipped: $symbol",
                        symbol = symbol,
                        contextId = activeContext,
                    ),
                )
                coins += ScanCoin(symbol, ScanOutcome.NO_DATA)
                continue
            }
            counts[0]++
            val candidate =
                when (val screened = screen(snapshot)) {
                    is Screened.Rejected -> {
                        coins += ScanCoin(symbol, screened.outcome, screened.args)
                        continue
                    }
                    is Screened.Pass -> screened.candidate
                }
            counts[1]++
            // An idea lives fifteen minutes and the vote takes some of them: it does not wait for every other coin.
            if (offers.any { clock() - it.proposal.createdAt >= DECIDE_AFTER_MS }) decide(now, coins, offers)
            val reservation = store.reservePaperAnalysis(activeContext, clock(), limit())
            if (reservation == null) {
                coins += ScanCoin("", ScanOutcome.LIMIT, listOf(left))
                return
            }
            val prompt =
                "Run the vadeli-analiz skill for $symbol ${candidate.side} in scan mode. " +
                    "analysis_id=$reservation. Pass this exact analysis_id to futures_propose with source=SCAN. " +
                    "Request market_data with intelligence=true and analysis_id=$reservation once for this symbol. Missing readings are not signals. " +
                    "Prefilter reason: ${candidate.why}. Use futures tools only. A GO joins the ranking. Only its winner is voted on and may enter. Propose at most once."
            val reading: MarketReading?
            val offered: ScanOffer?
            val result =
                try {
                    entries.begin(reservation, candidate)
                    run(prompt)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    RunResult(false, error.message ?: "scan run failed", null)
                } finally {
                    offered = entries.collect(reservation)
                    reading = entries.finish(reservation)
                    store.completeScanAnalysis(reservation)
                }
            val outcome = if (result.ok) candidateOutcome(symbol, now) else ScanCoin(symbol, ScanOutcome.FAILED)
            if (result.ok && offered != null && offered.proposal.contextId == activeContext) offers += offered
            coins += outcome.copy(reading = reading)
            if (result.ok) {
                runFailing = false
            } else if (!runFailing) {
                runFailing = true
                onRunFailed(result.text.take(200))
            }
            if (!result.ok) {
                store.appendJournal(
                    JournalLine(
                        id = "scan-failed-${UUID.randomUUID()}",
                        at = now,
                        event = JournalEvent.SYSTEM,
                        kind = Kind.PAPER,
                        text = "scan analysis failed",
                        symbol = symbol,
                        contextId = activeContext,
                    ),
                )
            }
        }
    }

    fun prefilter(s: MarketSnapshot): Candidate? = (screen(s) as? Screened.Pass)?.candidate

    /** The prefilter with its reason: same decisions as before, now saying why a coin was dropped. */
    fun screen(s: MarketSnapshot): Screened {
        val side =
            when (s.trend4h) {
                Trend.UP -> {
                    val btc = s.btc24hPct ?: return Screened.Rejected(ScanOutcome.NO_DATA)
                    if (btc >= 0.0) Side.LONG else return Screened.Rejected(ScanOutcome.BTC_DOWN, listOf(fmt(btc)))
                }
                Trend.DOWN -> Side.SHORT
                Trend.FLAT, null -> return Screened.Rejected(ScanOutcome.TREND_FLAT)
            }
        if (s.ema20_4h == 0.0 || !s.ema20_4h.isFinite()) return Screened.Rejected(ScanOutcome.BAD_EMA)
        val distancePct = abs(s.close1h - s.ema20_4h) / abs(s.ema20_4h) * 100.0
        if (distancePct > MAX_EMA_DISTANCE_PCT) {
            return Screened.Rejected(ScanOutcome.FAR_FROM_EMA, listOf(fmt(distancePct), MAX_EMA_DISTANCE_PCT.toInt().toString()))
        }
        if (s.atr1h == null || !s.atr1h.isFinite() || s.atr1h <= 0.0) return Screened.Rejected(ScanOutcome.NO_ATR)
        return Screened.Pass(Candidate(s.symbol, side, "4h ${s.trend4h}, 1h close within $distancePct% of 4h EMA20"))
    }

    /** What the analysis left for [symbol] in this pass: the proposal it saved at or after [since], if any. */
    private fun candidateOutcome(
        symbol: String,
        since: Long,
    ): ScanCoin {
        val proposal =
            store.proposals(PROPOSAL_LOOKBACK)
                .filter { it.symbol == symbol && it.createdAt >= since && it.contextId == activeContext }
                .maxByOrNull { it.createdAt }
                ?: return ScanCoin(symbol, ScanOutcome.NO_SETUP)
        val rules = proposal.gate.blocks.map { it.rule }.distinct()
        return when (proposal.status) {
            ProposalStatus.OPEN, ProposalStatus.PENDING, ProposalStatus.APPROVED -> ScanCoin(symbol, ScanOutcome.PROPOSED)
            ProposalStatus.SKIPPED -> ScanCoin(symbol, ScanOutcome.PAPER, rules)
            ProposalStatus.BLOCKED -> ScanCoin(symbol, ScanOutcome.BLOCKED, rules)
            ProposalStatus.EXPIRED, ProposalStatus.FAILED -> ScanCoin(symbol, ScanOutcome.NO_SETUP)
        }
    }

    private fun fmt(value: Double) = String.format(Locale.ROOT, "%.2f", value)

    private companion object {
        const val MAX_EMA_DISTANCE_PCT = 3.0
        const val PROPOSAL_LOOKBACK = 50
        const val LAST_PASS_LOOKBACK = 500
        const val DECIDE_AFTER_MS = 5 * 60_000L
    }

    fun analysesToday(): Int = store.paperAnalysesToday(activeContext, clock())
}

/** The journal line a scan pass leaves behind, read by the Vadeli feed. */
object ScanSummary {
    const val PREFIX = "scan-summary-"
    private const val SLOTS = 1_440

    /** One row per context and minute of day: a new summary replaces the one from the same minute yesterday, so the table stays bounded. */
    fun slotId(
        contextId: String?,
        at: Long,
    ): String = PREFIX + (contextId?.hashCode() ?: 0) + "-" + Math.floorMod(at / 60_000L, SLOTS.toLong())

    private val pattern = Regex("""scanned=(\d+) candidates=(\d+)""")

    private const val DETAIL = " detail="
    private val coinsJson = Json { ignoreUnknownKeys = true }
    private val coinsSerializer = ListSerializer(ScanCoin.serializer())

    fun detailSuffix(coins: List<ScanCoin>): String = if (coins.isEmpty()) "" else DETAIL + coinsJson.encodeToString(coinsSerializer, coins)

    /** Per-coin outcomes of a summary line (empty for lines written before H2), or null for any other line. */
    fun details(line: JournalLine): List<ScanCoin>? {
        if (!line.id.startsWith(PREFIX)) return null
        val raw = line.text.substringAfter(DETAIL, "").ifEmpty { return emptyList() }
        return runCatching { coinsJson.decodeFromString(coinsSerializer, raw) }.getOrDefault(emptyList())
    }

    /** Symbols scanned to candidates found, or null for any other line. */
    fun parse(line: JournalLine): Pair<Int, Int>? {
        if (!line.id.startsWith(PREFIX)) return null
        val m = pattern.find(line.text) ?: return null
        return m.groupValues[1].toInt() to m.groupValues[2].toInt()
    }
}
