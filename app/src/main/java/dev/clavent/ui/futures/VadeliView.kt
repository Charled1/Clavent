package dev.clavent.ui.futures

import dev.clavent.futures.AccountState
import dev.clavent.futures.DayRisk
import dev.clavent.futures.FeedItem
import dev.clavent.futures.Kind
import dev.clavent.futures.PlanPlay
import dev.clavent.futures.Position
import dev.clavent.futures.Proposal
import dev.clavent.futures.ProposalStatus
import dev.clavent.futures.RuleSet
import dev.clavent.futures.ScanCoin
import dev.clavent.futures.TradingDay
import dev.clavent.ui.settings.SettingsPart

/** An open trade; [play] is null until its price is known. */
internal class Held(
    val position: Position,
    val play: PlanPlay?,
) {
    val coin: String get() = coinName(position.symbol)
}

/** What the Vadeli pages read, as one look at the store, the account and the prices. */
internal class VadeliView(
    val now: Long,
    /** Null before the first answer of the exchange and while it cannot be reached. */
    val account: AccountState?,
    /** An exchange key is saved for the chosen account. */
    val connected: Boolean,
    /** The account that is not chosen has its key saved. */
    val otherKey: Boolean = false,
    /** Binance's practice account: real orders, invented money. */
    val demo: Boolean,
    val rules: RuleSet,
    val positions: List<Position>,
    val proposals: List<Proposal>,
    marks: Map<String, Double>,
    val scans: List<FeedItem.Scan>,
    val auto: Boolean,
    val scanning: Boolean,
    /** When the virtual portfolio began. */
    val portfolio: Long,
) {
    private val open = positions.filter { it.closedAt == null && it.pendingUntil == null && !it.unfilled }.sortedByDescending { it.openedAt }
    private val prices = marks

    val day: DayRisk? = DayRisk.of(account, rules)
    val held: List<Held> = open.filter { it.kind == Kind.REAL }.map(::held)
    val virtual: List<Held> = open.filter { it.kind != Kind.REAL && it.portfolio == portfolio }.map(::held)
    val waiting: List<Proposal> = proposals.filter { it.status == ProposalStatus.PENDING }.sortedByDescending { it.createdAt }
    val asking: Proposal? = proposals.filter { it.status == ProposalStatus.OPEN && it.expiresAt > now }.maxByOrNull { it.createdAt }

    /** The trades looked at as one: the real ones, or the virtual ones while there is no real one. */
    val together: List<Held> get() = held.ifEmpty { virtual }

    /** The account fell as far as it may: no new real trade until the limit is wider or the account has risen. */
    val fallen: Boolean get() = account?.fallenPct?.let { it >= rules.h9DrawdownPct } == true

    fun trade(id: String): Held? = positions.firstOrNull { it.id == id }?.let(::held)

    private fun held(p: Position): Held = Held(p, prices[p.symbol.uppercase()]?.let { PlanPlay(p, it, rules.feeRoundTrip) })

    fun isToday(at: Long): Boolean = TradingDay.dayOf(at) == TradingDay.dayOf(now)
}

/** What a tap on the Vadeli pages does; every write runs off the main thread in the screen. */
internal class VadeliActions(
    val open: (String) -> Unit,
    val approve: (Proposal) -> Unit,
    val skip: (Proposal) -> Unit,
    val withdraw: (Proposal) -> Unit,
    val close: (Position) -> Unit,
    val coin: (ScanCoin) -> Unit,
    val ask: (String) -> Unit,
    /** Goes to the account that is not chosen; to the real one only behind the phone's lock. */
    val otherAccount: () -> Unit = {},
)

/** The pages behind the Vadeli tabs, kept as text so they survive a rotation. */
internal object VadeliRoute {
    const val TRADE = "trade:"
    const val WHY = "why:"
    const val TOGETHER = "together"
    const val OWN = "own"
    private const val OWN_PART = "own:"

    fun own(part: SettingsPart): String = OWN_PART + part.name

    fun partOf(page: String): SettingsPart? = SettingsPart.entries.firstOrNull { own(it) == page }

    const val CHART = "chart:"
    const val JOURNAL = "journal"
    const val SCANS = "scans"
    const val STRATEGIES = "strategies"
    const val TABLES = "tables"
    const val FULL_REPORT = "report"
}
