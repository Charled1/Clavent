package dev.clavent.ui.futures

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.budget.ui.Fold
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.budget.ui.label
import dev.clavent.futures.Cockpit
import dev.clavent.futures.DayRisk
import dev.clavent.futures.ExitReason
import dev.clavent.futures.Kind
import dev.clavent.futures.PaperPortfolio
import dev.clavent.futures.Position
import dev.clavent.futures.ProposalStatus
import dev.clavent.futures.ScanCoin
import dev.clavent.futures.Side
import dev.clavent.ui.settings.SettingsPart
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import kotlin.math.abs

/** Bugün: the worst this day can end, what waits for an answer, the open trades, what was done and which coins are watched. */
@Composable
internal fun TodayPage(
    view: VadeliView,
    act: VadeliActions,
    /** The virtual account, shown while no real one is connected. */
    paper: PaperPortfolio? = null,
    /** Cards the agent filed for an answer (rule cards, stop advice), drawn by the screen. */
    cards: @Composable () -> Unit = {},
) {
    val cash = rememberCash()
    Worth(view, paper, cash)
    MoneyHeadline(headline(view, cash))
    MoneyText(underline(view, cash))
    if (!view.connected) NoKey(view, act)
    view.day?.let { RiskBar(it, cash) }
    Waiting(view, cash, act)
    cards()
    Trades(view, cash, act)
    Done(view, cash, act)
    if (view.scans.isNotEmpty()) {
        Column(Modifier.padding(top = Space.lg)) { Fold(stringResource(R.string.vd_fold_coins)) { Watched(view, act) } }
    }
    val auto = if (view.auto) R.string.vd_auto_on else R.string.vd_auto_off
    MoneySection(stringResource(auto), stringResource(if (view.auto) R.string.vd_auto_on_text else R.string.vd_auto_off_text)) {
        MoneyGo(stringResource(R.string.vd_auto_go), Modifier) { act.open(VadeliRoute.OWN) }
    }
}

/** The account first: the exchange's own figure, or the virtual one while there is no other. */
@Composable
private fun Worth(
    view: VadeliView,
    paper: PaperPortfolio?,
    cash: Cash,
) {
    val equity = view.account?.equity?.takeIf { view.connected && it.isFinite() }
    val virtual = paper?.takeIf { !view.connected }
    val sum = equity ?: virtual?.balance ?: return
    val c = Cp.colors
    Column(Modifier.fillMaxWidth().padding(top = Space.sm).clip(Radius.lg).background(c.bgLayer2).padding(Space.lg)) {
        val title =
            if (equity == null) {
                R.string.vd_worth_virtual
            } else if (view.demo) {
                R.string.vd_worth_demo
            } else {
                R.string.vd_worth
            }
        Text(stringResource(title), style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
        Text(cash.usd(sum), style = MaterialTheme.typography.headlineLarge, color = c.labelPrimary)
        val moved =
            if (equity != null) {
                view.day?.let { stringResource(R.string.vd_worth_today, cash.signed(it.result)) }
            } else {
                virtual?.let { stringResource(R.string.vd_worth_since, cash.usd(it.start), cash.signed(it.realized)) }
            }
        if (moved != null) Text(moved, style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
    }
}

@Composable
private fun headline(
    view: VadeliView,
    cash: Cash,
): String {
    val day = view.day
    return when {
        !view.connected && view.otherKey -> stringResource(if (view.demo) R.string.vd_head_demo_no_key else R.string.vd_head_real_no_key)
        !view.connected -> stringResource(R.string.vd_head_no_account)
        day == null -> stringResource(R.string.vd_head_unknown)
        abs(day.worst) < day.small -> stringResource(R.string.vd_head_even)
        day.worst < 0 -> stringResource(R.string.vd_head_lose, cash.usd(-day.worst))
        else -> stringResource(R.string.vd_head_gain, cash.usd(day.worst))
    }
}

@Composable
private fun underline(
    view: VadeliView,
    cash: Cash,
): String {
    val day = view.day
    val fallen = view.account?.fallenPct
    val room =
        when {
            !view.connected && view.otherKey -> stringResource(if (view.demo) R.string.vd_room_real_saved else R.string.vd_room_demo_saved)
            !view.connected -> stringResource(R.string.vd_room_no_account)
            day == null -> stringResource(R.string.vd_room_unknown)
            view.fallen && fallen != null ->
                stringResource(R.string.vd_room_fallen, cash.percent(fallen, 1), cash.percent(view.rules.h9DrawdownPct, 1))
            view.account?.dailyLossBlocked == true || day.free <= day.small -> stringResource(R.string.vd_room_none, cash.usd(day.limit))
            else -> stringResource(R.string.vd_room, cash.usd(day.limit), cash.usd(day.free))
        }
    return if (view.demo && view.connected) stringResource(R.string.vd_demo) + " " + room else room
}

/** The chosen account has no key: over to the one that has, or to where a key is typed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NoKey(
    view: VadeliView,
    act: VadeliActions,
) {
    val keys = { act.open(VadeliRoute.own(SettingsPart.FUTURES_KEYS)) }
    FlowRow(Modifier.padding(top = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        if (view.otherKey) {
            CpButton(stringResource(if (view.demo) R.string.vd_go_real else R.string.vd_go_demo), act.otherAccount)
            CpButton(stringResource(if (view.demo) R.string.vd_key_demo else R.string.vd_key_real), keys, primary = false)
        } else {
            CpButton(stringResource(R.string.vd_key_first), keys)
        }
    }
}

/** What is gone, what each open trade may still take, and what the limit leaves. */
@Composable
private fun RiskBar(
    day: DayRisk,
    cash: Cash,
) {
    val c = Cp.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelMedium.copy(color = c.labelTertiary)
    val strong = MaterialTheme.typography.labelMedium.copy(color = c.labelPrimary)
    val lostWord = stringResource(R.string.vd_bar_lost)
    val freeWord = stringResource(R.string.vd_bar_free)
    val limit = stringResource(R.string.vd_bar_limit, cash.usd(day.limit))
    val parts = listOf(lostWord to day.lost) + day.bets.map { coinName(it.symbol) to it.risk } + (freeWord to day.free.coerceAtLeast(0.0))
    val spoken = parts.filter { it.second >= day.small }.joinToString { "${it.first} ${cash.usd(it.second)}" } + ", " + limit
    val key = if (day.lost >= day.small) stringResource(R.string.vd_bar_key_lost, cash.usd(day.lost)) else stringResource(R.string.vd_bar_key)
    Canvas(Modifier.fillMaxWidth().padding(top = Space.lg).height(100.dp).clearAndSetSemantics { contentDescription = spoken }) {
        val all = maxOf(day.limit, day.lost + day.risk)
        if (all <= 0) return@Canvas
        val top = 26.dp.toPx()
        val tall = 30.dp.toPx()
        var x = 0f
        parts.forEachIndexed { i, (name, sum) ->
            if (sum < day.small) return@forEachIndexed
            val wide = axis(sum, all, size.width)
            val shape = bar(x, top, (wide - 2.dp.toPx()).coerceAtLeast(2.dp.toPx()), tall)
            when (i) {
                0 -> drawPath(shape, c.warn)
                parts.lastIndex -> drawPath(shape, c.bgModule)
                else -> hatch(shape, c.warn)
            }
            val named = measurer.measure(name, small)
            val money = measurer.measure(cash.usd(sum), strong)
            // A name wider than its part would run into the next one.
            if (maxOf(named.size.width, money.size.width) < wide - 2.dp.toPx()) {
                drawText(named, topLeft = Offset(x, top + tall + 6.dp.toPx()))
                drawText(money, topLeft = Offset(x, top + tall + 6.dp.toPx() + named.size.height))
            }
            x += wide
        }
        val at = axis(day.limit, all, size.width).coerceAtMost(size.width - 1.dp.toPx())
        drawLine(c.labelPrimary, Offset(at, top - 7.dp.toPx()), Offset(at, top + tall + 5.dp.toPx()), 2.dp.toPx())
        label(measurer, limit, small.copy(color = c.labelSecondary), Offset(at, 8.dp.toPx()), 1f)
    }
    MoneyNote(key)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Waiting(
    view: VadeliView,
    cash: Cash,
    act: VadeliActions,
) {
    view.waiting.forEach { p ->
        val left = ((p.pendingUntil ?: view.now) - view.now).coerceAtLeast(0) / MINUTE
        val text =
            if (p.unwinding) stringResource(R.string.vd_unwinding) else pluralStringResource(R.plurals.vd_waiting_text, left.toInt(), cash.price(p.entry), left.toInt())
        VadeliCard(stringResource(R.string.vd_waiting, coinName(p.symbol)), text) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                if (!p.unwinding) CpButton(stringResource(R.string.vd_withdraw), { act.withdraw(p) }, primary = false)
                CpButton(stringResource(R.string.vd_see_why), { act.open(VadeliRoute.WHY + p.id) }, primary = false)
            }
        }
    }
    val p = view.asking ?: return
    val s = p.gate.sizing
    if (!p.gate.go) return
    val text =
        if (s == null) {
            stringResource(R.string.vd_asking_plain, cash.price(p.entry))
        } else {
            stringResource(R.string.vd_asking_text, cash.usd(s.risk), cash.usd(s.reward), cash.price(p.entry))
        }
    VadeliCard(stringResource(R.string.vd_asking, coinName(p.symbol)), text) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            CpButton(stringResource(R.string.vd_see_why), { act.open(VadeliRoute.WHY + p.id) })
            CpButton(stringResource(R.string.vd_skip), { act.skip(p) }, primary = false)
        }
    }
}

@Composable
private fun Trades(
    view: VadeliView,
    cash: Cash,
    act: VadeliActions,
) {
    if (view.held.isNotEmpty() || view.virtual.isEmpty()) {
        MoneySection(stringResource(R.string.vd_open)) {
            if (view.held.isEmpty()) MoneyText(stringResource(R.string.vd_open_none))
            view.held.forEach { TradeLine(it, cash, act) }
        }
    }
    if (view.virtual.isNotEmpty()) {
        MoneySection(stringResource(R.string.vd_virtual), stringResource(R.string.vd_virtual_text)) {
            view.virtual.forEach { TradeLine(it, cash, act) }
        }
    }
    if (view.together.size > 1) MoneyGo(stringResource(R.string.vd_together_go), Modifier) { act.open(VadeliRoute.TOGETHER) }
}

@Composable
private fun TradeLine(
    held: Held,
    cash: Cash,
    act: VadeliActions,
) {
    val c = Cp.colors
    val p = held.position
    val play = held.play
    val worst = play?.let { it.worst(it.start) }
    val safe =
        when {
            !p.stopKnown -> stringResource(R.string.vd_line_no_stop)
            worst == null -> stringResource(R.string.vd_line_no_price)
            worst >= -minOf(0.5, (p.initialRisk ?: Double.MAX_VALUE) * 0.05) -> stringResource(R.string.vd_line_safe)
            else -> stringResource(R.string.vd_line_worst, cash.signed(worst))
        }
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { act.open(VadeliRoute.TRADE + p.id) }.padding(vertical = Space.md)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            Column(Modifier.weight(1f)) {
                Text(held.coin + if (p.side == Side.SHORT) " · " + stringResource(R.string.vd_falls) else "", style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
                Text(safe, style = MaterialTheme.typography.bodySmall, color = if (p.stopKnown) c.labelTertiary else c.error)
            }
            if (play != null) {
                val v = play.result(play.start, play.now)
                Text(cash.signed(v), style = MaterialTheme.typography.titleMedium, color = tone(v))
            }
        }
        if (play != null && p.stopKnown && p.tpKnown) WayBar(held)
    }
    HorizontalDivider(color = c.border)
}

/** From the stop to the target, with the price between them. Mint: a stop that keeps a gain. */
@Composable
private fun WayBar(held: Held) {
    val c = Cp.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelSmall.copy(color = c.labelTertiary)
    val p = held.position
    val play = held.play ?: return
    val keeps = play.worst(play.start) >= 0
    val stop = stringResource(if (keeps) R.string.vd_stop_keeps else R.string.vd_stop)
    val target = stringResource(R.string.vd_target)
    Canvas(Modifier.fillMaxWidth().padding(top = Space.sm).height(36.dp).clearAndSetSemantics {}) {
        val pad = 7.dp.toPx()
        val y = 10.dp.toPx()

        fun x(price: Double) = axis(Cockpit.barFraction(p.stop, p.tp, price), 1, size.width - pad, pad)
        val now = x(play.now)
        drawPath(bar(pad, y - 2.dp.toPx(), size.width - 2 * pad, 4.dp.toPx()), c.borderStrong)
        val way = bar(pad, y - 3.dp.toPx(), now - pad, 6.dp.toPx())
        if (keeps) drawPath(way, c.success) else hatch(way, c.warn)
        drawLine(if (keeps) c.success else c.warn, Offset(pad, y - 8.dp.toPx()), Offset(pad, y + 8.dp.toPx()), 3.dp.toPx())
        drawLine(c.labelSecondary, Offset(size.width - pad, y - 8.dp.toPx()), Offset(size.width - pad, y + 8.dp.toPx()), 2.dp.toPx())
        drawCircle(c.bgBase, 8.dp.toPx(), Offset(now, y))
        drawCircle(c.labelPrimary, 6.dp.toPx(), Offset(now, y))
        label(measurer, stop, small, Offset(0f, 28.dp.toPx()))
        label(measurer, target, small, Offset(size.width, 28.dp.toPx()), 1f)
    }
}

/** Newest first: what opened, closed or was let go today. */
@Composable
private fun Done(
    view: VadeliView,
    cash: Cash,
    act: VadeliActions,
) {
    val events =
        remember(view.positions, view.proposals, view.now) {
            Cockpit.timeline(emptyList(), view.proposals, view.positions.filter { !it.unfilled }).filter { view.isToday(it.at) }
        }
    val shown = events.mapNotNull { e -> moment(e, view, cash)?.let { e to it } }
    MoneySection(stringResource(R.string.vd_done)) {
        if (shown.isEmpty()) MoneyText(stringResource(if (view.scanning) R.string.vd_done_none else R.string.vd_done_off))
        shown.take(MOMENTS).forEach { (event, words) ->
            // An idea that was voted on opens with the four reasons.
            val voted = (event as? Cockpit.Event.Suggested)?.proposal?.takeIf { it.votes.isNotEmpty() }
            val tap = voted?.let { p -> Modifier.clickable(role = Role.Button) { act.open(VadeliRoute.WHY + p.id) } } ?: Modifier
            VadeliMoment(words.first, words.second, words.third, tap)
        }
        MoneyGo(stringResource(R.string.vd_done_all), Modifier) { act.open(VadeliRoute.JOURNAL) }
    }
}

/** An opened trade needs no line of its own for the idea it came from. */
@Composable
private fun moment(
    e: Cockpit.Event,
    view: VadeliView,
    cash: Cash,
): Triple<String, String, Boolean>? {
    val context = LocalContext.current
    val at = cash.clock(e.at)
    return when (e) {
        is Cockpit.Event.Opened -> {
            val p = e.position
            if (p.pendingUntil != null) return null
            val how = stringResource(if (p.kind == Kind.REAL) R.string.vd_ev_real else R.string.vd_ev_virtual, cash.price(p.entry))
            Triple(stringResource(R.string.vd_ev_opened, coinName(p.symbol)), "$at, $how", false)
        }
        is Cockpit.Event.Closed -> {
            val p = e.position
            val pnl = p.pnl
            val sum = if (pnl == null || p.reconciliationUnknown) stringResource(R.string.vd_ev_unknown) else cash.signed(pnl)
            val kind = if (p.kind == Kind.REAL) "" else " " + stringResource(R.string.vd_ev_was_virtual)
            Triple(stringResource(R.string.vd_ev_closed, coinName(p.symbol), sum), "$at, ${exitWords(p)}$kind", (pnl ?: 0.0) < 0)
        }
        is Cockpit.Event.Suggested -> {
            val p = e.proposal
            if (p.status !in LET_GO || view.positions.any { it.proposalId == p.id && it.kind == Kind.REAL }) return null
            val why =
                when (p.status) {
                    ProposalStatus.BLOCKED -> p.gate.blocks.firstOrNull()?.let { findingText(context, it) } ?: stringResource(R.string.vd_ev_blocked)
                    ProposalStatus.EXPIRED -> stringResource(if (p.pendingUntil != null) R.string.vd_ev_unfilled else R.string.vd_ev_expired)
                    ProposalStatus.FAILED -> stringResource(R.string.vd_ev_failed)
                    else -> letGoWords(p, view.scans)
                }
            Triple(stringResource(R.string.vd_ev_not, coinName(p.symbol)), "$at, $why", false)
        }
        else -> null
    }
}

@Composable
internal fun exitWords(p: Position): String =
    stringResource(
        when (p.exitReason) {
            ExitReason.STOP -> if ((p.pnl ?: 0.0) >= 0) R.string.vd_exit_kept else R.string.vd_exit_stop
            ExitReason.TP -> R.string.vd_exit_target
            ExitReason.TIME -> R.string.vd_exit_time
            ExitReason.INVALIDATION -> R.string.vd_exit_idea
            ExitReason.MOMENTUM -> R.string.vd_exit_weak
            ExitReason.LIQUIDATION_GUARD -> R.string.vd_exit_forced
            ExitReason.MANUAL, null -> R.string.vd_exit_hand
        },
    )

/** Where each coin of the last look stands, from an open trade to nothing to see. */
@Composable
private fun Watched(
    view: VadeliView,
    act: VadeliActions,
) {
    val scan = view.scans.maxByOrNull { it.at } ?: return
    val groups =
        remember(scan, view.positions, view.proposals) {
            val open = view.positions.filter { it.closedAt == null }.map { it.symbol }.toSet()
            val coins = Cockpit.grid(scan.details)
            val asked = (view.waiting + listOfNotNull(view.asking)).map { it.symbol }.toSet()
            listOf(
                R.string.vd_coin_open to coins.filter { it.symbol in open },
                R.string.vd_coin_asked to coins.filter { it.symbol in asked && it.symbol !in open },
                R.string.vd_coin_near to coins.filter { Cockpit.stage(it.outcome) >= 3 && it.symbol !in open && it.symbol !in asked },
                R.string.vd_coin_far to coins.filter { Cockpit.stage(it.outcome) == 2 && it.symbol !in open && it.symbol !in asked },
                R.string.vd_coin_flat to coins.filter { Cockpit.stage(it.outcome) == 1 && it.symbol !in open && it.symbol !in asked },
                R.string.vd_coin_no_data to coins.filter { Cockpit.stage(it.outcome) == 0 && it.symbol !in open && it.symbol !in asked },
            ).filter { it.second.isNotEmpty() }
        }
    if (groups.isEmpty()) return
    var picked by rememberSaveable { mutableIntStateOf(0) }
    val chosen = picked.coerceAtMost(groups.lastIndex)
    val count = groups.sumOf { it.second.size }
    MoneySection(pluralStringResource(R.plurals.vd_coins, count, count), stringResource(R.string.vd_coins_at, rememberCash().clock(scan.at))) {
        VadeliChips(groups.map { (name, coins) -> stringResource(name) + " " + coins.size }, chosen) { picked = it }
        CoinDots(groups.map { it.second }, chosen)
        MoneyNote(stringResource(R.string.vd_coins_tap))
        VadeliChips(groups[chosen].second.map { coinName(it.symbol) }, -1) { act.coin(groups[chosen].second[it]) }
        MoneyGo(stringResource(R.string.vd_scans_go), Modifier) { act.open(VadeliRoute.SCANS) }
    }
}

@Composable
private fun CoinDots(
    groups: List<List<ScanCoin>>,
    chosen: Int,
) {
    val c = Cp.colors
    val all = groups.flatMapIndexed { i, coins -> coins.map { i } }
    Canvas(Modifier.fillMaxWidth().height(20.dp).clearAndSetSemantics {}) {
        val step = (size.width / all.size).coerceAtMost(17.dp.toPx())
        all.forEachIndexed { k, group ->
            val color = if (group == chosen) c.accent else c.borderStrong
            drawCircle(color, minOf(step * 0.36f, 6.dp.toPx()), Offset(step * (k + 0.5f), size.height / 2))
        }
    }
}

private val LET_GO = setOf(ProposalStatus.BLOCKED, ProposalStatus.EXPIRED, ProposalStatus.SKIPPED, ProposalStatus.FAILED)
private const val MINUTE = 60_000L
private const val MOMENTS = 8
