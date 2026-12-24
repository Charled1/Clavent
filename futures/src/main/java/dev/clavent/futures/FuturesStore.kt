package dev.clavent.futures

// Public since the androidTest compile was restored (G2/A1 follow-up): SqliteFuturesStoreTest reads them.
const val PAPER_RESERVATION_TEXT = "paper analysis reserved"
const val SCAN_ANALYSIS_TEXT = "scan analysis"

interface FuturesStore {
    /** Bumped on every save, so an open screen reloads when the scanner adds a card while it is shown. */
    val changes: kotlinx.coroutines.flow.StateFlow<Long>

    fun saveProposal(proposal: Proposal)

    fun proposal(id: String): Proposal?

    fun proposals(limit: Int): List<Proposal>

    /**
     * Every proposal in [status], however old (G1/D6): the newest-first `proposals(limit)`
     * window must never hide a still-waiting entry from the pending scan.
     */
    fun proposalsByStatus(status: ProposalStatus): List<Proposal> = proposals(Int.MAX_VALUE).filter { it.status == status }

    /**
     * The subset the Vadeli screen shows: the newest [recentLimit] proposals plus every OPEN and PENDING row,
     * however old, newest first. Reloading on every store change must not decode the whole proposal table.
     */
    fun visibleProposals(recentLimit: Int): List<Proposal> =
        (proposalsByStatus(ProposalStatus.OPEN) + proposalsByStatus(ProposalStatus.PENDING) + proposals(recentLimit))
            .distinctBy { it.id }
            .sortedByDescending { it.createdAt }

    fun savePosition(position: Position)

    fun positions(
        kind: Kind? = null,
        open: Boolean? = null,
    ): List<Position>

    fun saveLesson(lesson: Lesson)

    fun lessons(): List<Lesson>

    /** Forgets virtual trades (futures_lessons_forget); never called for real ones. */
    fun deletePositions(ids: Set<String>)

    fun deleteLessons(ids: Set<String>)

    fun saveRule(rule: LearnedRule)

    /** Proposals already followed virtually, also where the entry never filled. */
    fun followedProposals(): Set<String> = positions().followed()

    fun rules(): List<LearnedRule>

    fun deleteRule(id: String)

    fun appendRuleChange(change: RuleChange)

    fun ruleChanges(): List<RuleChange>

    /** The agent's own strategies, also refused and retired ones, newest first (ADR-0080). */
    fun strategies(): List<Strategy>

    fun saveStrategy(strategy: Strategy)

    /** Virtual trades of one strategy, or of all, newest first. They are not part of the virtual portfolio. */
    fun strategyTrades(strategyId: String? = null): List<StrategyTrade>

    fun saveStrategyTrades(trades: List<StrategyTrade>)

    fun appendJournal(line: JournalLine)

    fun journal(limit: Int): List<JournalLine>

    fun noteNeeded(): List<Position>

    fun markNoted(positionId: String)

    fun paperAnalysesToday(
        contextId: String?,
        at: Long,
    ): Int

    fun reservePaperAnalysis(
        contextId: String?,
        at: Long,
        limit: Int,
    ): String?

    fun consumePaperReservation(reservationId: String): Boolean

    fun paperReservationValid(
        reservationId: String,
        contextId: String?,
        at: Long,
    ): Boolean

    fun completeScanAnalysis(reservationId: String): Boolean

    fun savePaperAnalysis(
        position: Position,
        limit: Int,
        reservationId: String,
    ): Boolean

    fun saveCard(card: Card)

    fun openCards(): List<Card>

    fun takeCard(id: String): Card?

    fun resolveCard(
        id: String,
        accepted: Boolean,
    )
}

class InMemoryFuturesStore : FuturesStore {
    private val changeCount = kotlinx.coroutines.flow.MutableStateFlow(0L)
    override val changes: kotlinx.coroutines.flow.StateFlow<Long> = changeCount

    private val proposalRows = mutableListOf<Proposal>()
    private val positionRows = mutableListOf<Position>()
    private val lessonRows = mutableListOf<Lesson>()
    private val ruleRows = mutableListOf<LearnedRule>()
    private val ruleChangeRows = mutableListOf<RuleChange>()
    private val journalRows = mutableListOf<JournalLine>()
    private val cardRows = mutableListOf<Card>()
    private val strategyRows = mutableListOf<Strategy>()
    private val strategyTradeRows = mutableListOf<StrategyTrade>()

    override fun saveProposal(proposal: Proposal) {
        proposalRows.upsert(proposal) { it.id }
        changeCount.value++
    }

    override fun proposal(id: String): Proposal? = proposalRows.firstOrNull { it.id == id }

    override fun proposals(limit: Int): List<Proposal> = proposalRows.sortedByDescending { it.createdAt }.take(limit.coerceAtLeast(0))

    override fun savePosition(position: Position) {
        positionRows.upsert(position) { it.id }
        changeCount.value++
    }

    override fun positions(
        kind: Kind?,
        open: Boolean?,
    ): List<Position> =
        positionRows
            .filter { !it.unfilled }
            .filter { kind == null || it.kind == kind }
            .filter { open == null || (it.closedAt == null) == open }
            .sortedByDescending { it.openedAt }

    override fun followedProposals(): Set<String> = positionRows.followed()

    override fun saveLesson(lesson: Lesson) {
        lessonRows.upsert(lesson) { it.id }
    }

    override fun lessons(): List<Lesson> = lessonRows.sortedByDescending { it.createdAt }

    override fun deletePositions(ids: Set<String>) {
        positionRows.removeAll { it.id in ids }
        changeCount.value++
    }

    override fun deleteLessons(ids: Set<String>) {
        lessonRows.removeAll { it.id in ids }
        changeCount.value++
    }

    override fun saveRule(rule: LearnedRule) {
        ruleRows.upsert(rule) { it.id }
    }

    override fun rules(): List<LearnedRule> = ruleRows.sortedByDescending { it.createdAt }

    override fun deleteRule(id: String) {
        ruleRows.removeAll { it.id == id }
    }

    override fun appendRuleChange(change: RuleChange) {
        ruleChangeRows += change
    }

    override fun ruleChanges(): List<RuleChange> = ruleChangeRows.sortedByDescending { it.at }

    override fun strategies(): List<Strategy> = strategyRows.sortedByDescending { it.createdAt }

    override fun saveStrategy(strategy: Strategy) {
        strategyRows.upsert(strategy) { it.id }
        changeCount.value++
    }

    override fun strategyTrades(strategyId: String?): List<StrategyTrade> =
        strategyTradeRows.filter { strategyId == null || it.strategyId == strategyId }.sortedByDescending { it.entryAt }

    override fun saveStrategyTrades(trades: List<StrategyTrade>) {
        if (trades.isEmpty()) return
        trades.forEach { trade -> strategyTradeRows.upsert(trade) { it.id } }
        changeCount.value++
    }

    override fun appendJournal(line: JournalLine) {
        journalRows.upsert(line) { it.id }
        // Like SqliteFuturesStore.save: journal writes bump the change counter listeners key on.
        changeCount.value++
    }

    override fun journal(limit: Int): List<JournalLine> =
        journalRows.sortedWith(compareByDescending<JournalLine> { it.at }.thenBy { it.id }).take(limit.coerceAtLeast(0))

    override fun noteNeeded(): List<Position> {
        val noted = journalRows.notedPositionIds()
        return positionRows.filter { !it.unfilled && it.closedAt != null && it.id !in noted }.sortedByDescending { it.closedAt }
    }

    override fun markNoted(positionId: String) {
        val position = positionRows.firstOrNull { it.id == positionId } ?: return
        appendJournal(
            JournalLine(
                id = "note-$positionId-${System.currentTimeMillis()}",
                at = System.currentTimeMillis(),
                event = JournalEvent.NOTE,
                kind = position.kind,
                text = "position noted",
                positionId = positionId,
                symbol = position.symbol,
                contextId = position.contextId,
            ),
        )
    }

    override fun paperAnalysesToday(
        contextId: String?,
        at: Long,
    ): Int =
        synchronized(this) {
            paperAnalysesTodayLocked(contextId, at)
        }

    override fun reservePaperAnalysis(
        contextId: String?,
        at: Long,
        limit: Int,
    ): String? =
        synchronized(this) {
            if (paperAnalysesTodayLocked(contextId, at) >= limit) {
                null
            } else {
                val id = "paper-reservation-${java.util.UUID.randomUUID()}"
                appendJournal(
                    JournalLine(
                        id = id,
                        at = at,
                        event = JournalEvent.SYSTEM,
                        kind = Kind.PAPER,
                        text = PAPER_RESERVATION_TEXT,
                        contextId = contextId,
                    ),
                )
                id
            }
        }

    override fun consumePaperReservation(reservationId: String): Boolean =
        synchronized(this) {
            journalRows.removeAll { it.id == reservationId && it.text == PAPER_RESERVATION_TEXT }
        }

    override fun paperReservationValid(
        reservationId: String,
        contextId: String?,
        at: Long,
    ): Boolean =
        synchronized(this) {
            journalRows.any {
                it.id == reservationId && it.text == PAPER_RESERVATION_TEXT && it.contextId == contextId &&
                    TradingDay.dayOf(it.at) == TradingDay.dayOf(at)
            }
        }

    override fun completeScanAnalysis(reservationId: String): Boolean =
        synchronized(this) {
            val reservation =
                journalRows.firstOrNull { it.id == reservationId && it.text == PAPER_RESERVATION_TEXT }
                    ?: return false
            journalRows.removeAll { it.id == reservationId }
            appendJournal(
                reservation.copy(
                    id = "scan-analysis-$reservationId",
                    text = SCAN_ANALYSIS_TEXT,
                ),
            )
            true
        }

    override fun savePaperAnalysis(
        position: Position,
        limit: Int,
        reservationId: String,
    ): Boolean =
        synchronized(this) {
            val reservation =
                journalRows.firstOrNull {
                    it.id == reservationId && it.text == PAPER_RESERVATION_TEXT &&
                        it.contextId == position.contextId && TradingDay.dayOf(it.at) == TradingDay.dayOf(position.openedAt)
                } ?: return false
            if (paperAnalysesTodayLocked(position.contextId, position.openedAt) > limit) return false
            journalRows.removeAll { it.id == reservationId }
            savePosition(position)
            true
        }

    private fun paperAnalysesTodayLocked(
        contextId: String?,
        at: Long,
    ): Int {
        val today = TradingDay.dayOf(at)
        return positionRows.count {
            it.contextId == contextId && !it.auto &&
                (it.kind == Kind.PAPER || it.kind == Kind.EXPERIMENT) && TradingDay.dayOf(it.openedAt) == today
        } +
            journalRows.count {
                it.contextId == contextId && TradingDay.dayOf(it.at) == today &&
                    (it.text == PAPER_RESERVATION_TEXT || it.text == SCAN_ANALYSIS_TEXT)
            }
    }

    override fun saveCard(card: Card) {
        cardRows.upsert(card) { it.id }
        changeCount.value++
    }

    override fun openCards(): List<Card> = cardRows.toList()

    override fun takeCard(id: String): Card? {
        val index = cardRows.indexOfFirst { it.id == id }
        if (index < 0) return null
        return cardRows.removeAt(index)
    }

    override fun resolveCard(
        id: String,
        accepted: Boolean,
    ) {
        cardRows.removeAll { it.id == id }
    }

    private fun <T> MutableList<T>.upsert(
        value: T,
        id: (T) -> String,
    ) {
        val index = indexOfFirst { id(it) == id(value) }
        if (index >= 0) this[index] = value else this += value
    }
}

internal fun List<Position>.followed(): Set<String> = filter { it.kind != Kind.REAL }.mapNotNull { it.proposalId }.toSet()

/** The compact JSON fragment a stored proposal carries for [status]; the SQLite store matches live rows with it. */
internal fun proposalStatusJsonPattern(status: ProposalStatus): String = "\"status\":\"${status.name}\""

/**
 * Positions a lesson still counts for. A backfill correction line written after the
 * NOTE line supersedes that note (it was based on the wrong exit reason), so the
 * position needs a fresh note.
 */
internal fun List<JournalLine>.notedPositionIds(): Set<String> {
    val latestNote = mutableMapOf<String, Long>()
    val latestCorrection = mutableMapOf<String, Long>()
    for (line in this) {
        val positionId = line.positionId ?: continue
        if (line.event == JournalEvent.NOTE) {
            latestNote[positionId] = maxOf(latestNote[positionId] ?: Long.MIN_VALUE, line.at)
        } else if (line.text.startsWith(EXIT_REASON_CORRECTION_TEXT)) {
            latestCorrection[positionId] = maxOf(latestCorrection[positionId] ?: Long.MIN_VALUE, line.at)
        }
    }
    return latestNote.filter { (id, at) -> at >= (latestCorrection[id] ?: Long.MIN_VALUE) }.keys
}

/**
 * Open REAL positions in a stored list: the population the account tool's
 * openPositions count describes (exchange positions plus live waiting entries).
 * Virtual kinds (PAPER/EXPERIMENT/SHADOW, incl. limit entries still waiting for a
 * fill) must not inflate the home panel count against that tool.
 */
fun List<Position>.countOpenReal(): Int = count { it.kind == Kind.REAL && it.closedAt == null && !it.unfilled }
