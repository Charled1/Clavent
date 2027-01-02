package dev.clavent.ui.futures

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.budget.ui.MoneyChoice
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyPage
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.budget.ui.dash
import dev.clavent.budget.ui.label
import dev.clavent.budget.ui.linePath
import dev.clavent.budget.ui.lineStroke
import dev.clavent.futures.Candle
import dev.clavent.futures.Cockpit
import dev.clavent.futures.Indicators
import dev.clavent.futures.Kind
import dev.clavent.futures.PlanPlay
import dev.clavent.futures.PlayEnd
import dev.clavent.futures.PlayedTrade
import dev.clavent.futures.Position
import dev.clavent.futures.PositionPlan
import dev.clavent.futures.Side
import dev.clavent.futures.forcedPrice
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpSlider
import dev.clavent.ui.theme.Space
import kotlin.math.abs
import kotlin.math.roundToInt

private const val STEPS = 1_000
private const val HOUR = 3_600_000L

/** Açık işlem: a finger moves the price, and the page says what the plan does there, what is kept and what may be lost. */
@Composable
internal fun TradePage(
    view: VadeliView,
    id: String,
    /** Hourly candles, the last one still forming; null while they are read. */
    candles: List<Candle>?,
    act: VadeliActions,
    onBack: () -> Unit,
) {
    val cash = rememberCash()
    val held = view.trade(id)
    MoneyPage(stringResource(R.string.vd_trade), onBack) {
        if (held == null) {
            MoneyText(stringResource(R.string.vd_trade_gone))
            return@MoneyPage
        }
        val p = held.position
        val others = if (p.kind == Kind.REAL) view.held else view.virtual
        if (others.size > 1) {
            VadeliChips(others.map { it.coin }, others.indexOfFirst { it.position.id == id }) { act.open(VadeliRoute.TRADE + others[it].position.id) }
        }
        val pnl = p.pnl
        if (p.closedAt != null) {
            MoneyHeadline(if (pnl == null) stringResource(R.string.vd_trade_closed, held.coin) else stringResource(R.string.vd_ev_closed, held.coin, cash.signed(pnl)))
            MoneyText(exitWords(p).replaceFirstChar { it.uppercase() })
            return@MoneyPage
        }
        val why = view.proposals.firstOrNull { it.id == p.proposalId }?.reasoning?.takeIf { it.isNotBlank() }
        val hours = ((view.now - p.openedAt) / HOUR).toInt().coerceAtLeast(0)
        val age = if (hours == 0) stringResource(R.string.vd_age_new) else pluralStringResource(R.plurals.vd_age, hours, hours)
        val play =
            remember(p, held.play?.now, candles) {
                held.play?.let { PlanPlay(p, it.now, view.rules.feeRoundTrip, candles?.dropLast(1)?.let(Indicators::atr)?.lastOrNull()) }
            }
        if (play == null) {
            MoneyHeadline(stringResource(R.string.vd_trade_no_price, held.coin))
            MoneyText(listOfNotNull(why, age).joinToString(" "))
        } else {
            MoneyHeadline(headline(held, play, cash))
            MoneyText(listOfNotNull(why, age).joinToString(" "))
            Play(held, play, candles.orEmpty(), cash)
        }
        Safety(view, p, cash)
        MoneyGo(stringResource(R.string.vd_chart_go), Modifier) { act.open(VadeliRoute.CHART + p.symbol) }
        if (p.kind == Kind.REAL) CloseIt(play, cash) { act.close(p) }
    }
}

@Composable
private fun headline(
    held: Held,
    play: PlanPlay,
    cash: Cash,
): String {
    val worst = play.worst(play.start)
    return when {
        !held.position.stopKnown -> stringResource(R.string.vd_trade_no_stop, held.coin)
        worst >= 0 -> stringResource(R.string.vd_trade_kept, held.coin, cash.usd(worst))
        else -> stringResource(R.string.vd_trade_now, held.coin, cash.signed(play.result(play.start, play.now)), cash.usd(-worst))
    }
}

@Composable
private fun Play(
    held: Held,
    play: PlanPlay,
    candles: List<Candle>,
    cash: Cash,
) {
    val p = held.position
    if (!p.stopKnown || !p.tpKnown) {
        MoneyText(stringResource(R.string.vd_play_no_levels), Modifier.padding(top = Space.md))
        return
    }
    val long = p.side == Side.LONG
    val span = abs(p.tp - p.stop)
    val low = minOf(p.stop, p.tp) - span * 0.05
    val high = maxOf(p.stop, p.tp) + span * 0.03

    fun step(price: Double) = ((price - low) / (high - low) * STEPS).roundToInt().coerceIn(0, STEPS)
    val home = step(play.now)
    var moved by rememberSaveable(p.id) { mutableStateOf<Int?>(null) }
    val at = moved ?: home
    val same = abs(at - home) < 5
    val price = if (same) play.now else low + (high - low) * at / STEPS
    val there = if (same) play.start else play.to(price)
    LevelChart(p, play, there, price, candles, low, high, cash)
    val name = stringResource(R.string.vd_play)
    MoneyChoice(name, cash.price(price) + " $")
    Box(Modifier.semantics { contentDescription = name }) { CpSlider(at, 0..STEPS) { moved = it } }
    val end = cash.signed(there.banked)
    MoneyText(
        when {
            same -> stringResource(if (long) R.string.vd_play_now else R.string.vd_play_now_short)
            there.end == PlayEnd.TARGET -> stringResource(R.string.vd_play_target, end)
            there.end == PlayEnd.STOP -> stringResource(R.string.vd_play_stop, cash.price(p.stop), end)
            there.step > play.start.step -> stringResource(R.string.vd_play_step, cash.signed(there.banked - play.start.banked), cash.price(there.stop))
            there.stop != play.start.stop -> stringResource(R.string.vd_play_trail, cash.price(there.stop))
            else -> stringResource(R.string.vd_play_nothing, cash.price(there.stop))
        },
        Modifier.padding(top = Space.sm),
    )
    val result = play.result(there, price)
    val worst = play.worst(there)
    val full = play.to(p.tp).banked
    VadeliFigures(
        listOf(
            Triple(stringResource(R.string.vd_play_result), cash.signed(result), tone(result)),
            Triple(stringResource(R.string.vd_play_worst), cash.signed(worst), tone(worst)),
            Triple(stringResource(R.string.vd_play_full), cash.signed(full), tone(full)),
        ),
    )
    PlanSteps(p.entry, p.stop, p.tp, p.management, cash, p.planStep, if (there.end == PlayEnd.TARGET) 3 else there.step, p.maxHoldMs, p.planFailure != null)
}

/** What the plan sells and moves on the way, the same before the trade is approved and while it runs. */
@Composable
internal fun PlanSteps(
    entry: Double,
    stop: Double,
    target: Double,
    plan: PositionPlan?,
    cash: Cash,
    /** Steps behind it now, and steps the price of the slider would bring; the target counts as the third. */
    done: Int = 0,
    reached: Int = 0,
    maxHoldMs: Long? = null,
    refused: Boolean = false,
) {
    MoneySection(stringResource(R.string.vd_plan), if (plan != null) stringResource(R.string.vd_plan_text) else null) {
        if (plan == null) {
            MoneyText(stringResource(R.string.vd_plan_none, cash.price(stop), cash.price(target)))
        } else {
            val part = cash.percent(plan.trim * 100)
            val steps =
                listOf(
                    Triple(plan.level(entry, target, plan.first), R.string.vd_plan_first, R.string.vd_plan_first_text),
                    Triple(plan.level(entry, target, plan.second), R.string.vd_plan_second, R.string.vd_plan_second_text),
                    Triple(target, R.string.vd_plan_last, R.string.vd_plan_last_text),
                )
            steps.forEachIndexed { i, (price, title, text) ->
                MoneyLine(
                    stringResource(title, cash.price(price), part),
                    stringResource(
                        if (done > i) {
                            R.string.vd_plan_done
                        } else if (reached > i) {
                            R.string.vd_plan_here
                        } else {
                            text
                        },
                    ),
                    amount = if (done > i || reached > i) "✓" else null,
                    last = i == steps.lastIndex,
                )
            }
        }
        val minutes = listOfNotNull(plan?.holdMinutes?.toLong(), maxHoldMs?.let { it / 60_000 }).minOrNull()
        if (minutes != null) {
            val hours = ((minutes + 30) / 60).toInt().coerceAtLeast(1)
            MoneyText(pluralStringResource(R.plurals.vd_plan_time, hours, hours), Modifier.padding(top = Space.sm))
        }
        if (refused) MoneyNote(stringResource(R.string.vd_plan_refused))
    }
}

@Composable
private fun Safety(
    view: VadeliView,
    p: Position,
    cash: Cash,
) {
    val source = view.proposals.firstOrNull { it.id == p.proposalId }
    val latest = view.scans.sortedByDescending { it.at }.firstNotNullOfOrNull { s -> s.details.firstOrNull { it.symbol == p.symbol } }
    val idea = Cockpit.thesis(p.side, latest, view.trade(p.id)?.play?.now, source?.invalidation)
    MoneySection(stringResource(R.string.vd_safety)) {
        if (idea.flags.isNotEmpty() || source?.invalidation != null) {
            val holds = idea.flags.all { it.second }
            MoneyLine(
                stringResource(if (holds) R.string.vd_idea_holds else R.string.vd_idea_weak),
                listOfNotNull(
                    if (idea.flags.isEmpty()) null else stringResource(ideaRes(idea.flags.toMap())),
                    source?.invalidation?.let { stringResource(R.string.vd_idea_price, cash.price(it)) },
                ).joinToString(" "),
            )
        }
        if (p.kind == Kind.REAL) {
            if (p.stopKnown) {
                MoneyLine(stringResource(R.string.vd_safe_stop), stringResource(R.string.vd_safe_stop_text), cash.price(p.stop))
            } else {
                MoneyLine(stringResource(R.string.vd_safe_no_stop), stringResource(R.string.vd_safe_no_stop_text))
            }
            val forced = forcedPrice(p, view.account, view.rules)
            if (forced != null && p.stopKnown) {
                val apart = cash.percent(abs(p.stop - forced) / p.stop * 100)
                MoneyLine(stringResource(R.string.vd_safe_forced), stringResource(R.string.vd_safe_forced_text, apart), cash.price(forced))
            }
        } else {
            MoneyLine(stringResource(R.string.vd_safe_virtual), stringResource(R.string.vd_safe_virtual_text), if (p.stopKnown) cash.price(p.stop) else null)
        }
        val paid = -(p.commissionNet + p.fundingNet)
        val known = p.commissionNet != 0.0 || p.fundingNet != 0.0
        MoneyLine(stringResource(R.string.vd_size), cash.quantity(p.qty) + " " + coinName(p.symbol), cash.usd(p.qty * p.entry))
        MoneyLine(
            stringResource(R.string.vd_safe_cost),
            if (known) stringResource(R.string.vd_safe_cost_text, cash.usd(-p.commissionNet, 2), cash.usd(-p.fundingNet, 2)) else stringResource(R.string.vd_safe_cost_none),
            if (known) cash.usd(paid, 2) else null,
            last = true,
        )
    }
}

private fun ideaRes(flags: Map<Cockpit.Check, Boolean>): Int =
    when {
        flags[Cockpit.Check.TREND] == false -> R.string.vd_idea_no_trend
        flags[Cockpit.Check.BTC] == false -> R.string.vd_idea_bitcoin
        else -> R.string.vd_idea_fine
    }

@Composable
private fun CloseIt(
    play: PlanPlay?,
    cash: Cash,
    onClose: () -> Unit,
) {
    var asked by remember { mutableStateOf(false) }
    if (!asked) {
        CpButton(stringResource(R.string.vd_close), { asked = true }, Modifier.padding(top = Space.md), primary = false)
        return
    }
    val sum = play?.let { cash.signed(it.result(it.start, it.now)) }
    VadeliCard(
        stringResource(R.string.vd_close_title),
        if (sum == null) stringResource(R.string.vd_close_text_plain) else stringResource(R.string.vd_close_text, sum),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            CpButton(
                stringResource(R.string.vd_close_yes),
                {
                    asked = false
                    onClose()
                },
            )
            CpButton(stringResource(R.string.vd_back_out), { asked = false }, primary = false)
        }
    }
}

private class Level(
    val name: String,
    val price: Double,
    val color: Color,
    val strong: Boolean = false,
)

/** The way so far, the levels ahead, and the price under the finger. */
@Composable
private fun LevelChart(
    p: Position,
    play: PlanPlay,
    there: PlayedTrade,
    price: Double,
    candles: List<Candle>,
    low: Double,
    high: Double,
    cash: Cash,
) {
    val c = Cp.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelMedium.copy(color = c.labelSecondary)
    val quiet = MaterialTheme.typography.labelSmall.copy(color = c.labelTertiary)
    val keeps = play.worst(there) >= 0
    val stopName = stringResource(if (keeps) R.string.vd_stop_keeps else R.string.vd_stop)
    val plan = p.management
    val levels =
        buildList {
            add(Level(stringResource(R.string.vd_target), p.tp, c.labelTertiary))
            if (plan != null && there.step < 2) add(Level(stringResource(R.string.vd_level_second), plan.level(p.entry, p.tp, plan.second), c.labelTertiary))
            if (plan != null && there.step < 1) add(Level(stringResource(R.string.vd_level_first), plan.level(p.entry, p.tp, plan.first), c.labelTertiary))
            if (abs(there.stop - p.entry) > (high - low) * 0.03) add(Level(stringResource(R.string.vd_entry), p.entry, c.labelTertiary))
            add(Level(stopName, there.stop, if (keeps) c.success else c.warn, strong = true))
        }
    val spoken = levels.joinToString { it.name + " " + cash.price(it.price) } + ", " + stringResource(R.string.vd_now) + " " + cash.price(play.now)
    Canvas(Modifier.fillMaxWidth().padding(top = Space.md).height(248.dp).clearAndSetSemantics { contentDescription = spoken }) {
        val pad = 14.dp.toPx()
        val wide = size.width * 0.56f

        fun y(v: Double) = axis(v, high - low, pad, size.height - pad, low).coerceIn(0f, size.height)
        val zone = bar(0f, minOf(y(there.stop), y(p.entry)), wide, abs(y(there.stop) - y(p.entry)))
        if (keeps) drawPath(zone, c.success, alpha = 0.16f) else hatch(zone, c.warn)
        val places = spread(levels.map { y(it.price) }, 34.dp.toPx(), pad, size.height - pad)
        levels.forEachIndexed { i, l ->
            val line = linePath(listOf(Offset(0f, y(l.price)), Offset(wide, y(l.price)), Offset(wide + 12.dp.toPx(), places[i])))
            drawPath(line, l.color, alpha = if (l.strong) 1f else 0.6f, style = Stroke(if (l.strong) 2.5.dp.toPx() else 1.dp.toPx()))
            label(measurer, l.name, if (l.strong) small.copy(color = c.labelPrimary) else small, Offset(wide + 16.dp.toPx(), places[i] - 7.dp.toPx()))
            label(measurer, cash.price(l.price), quiet, Offset(wide + 16.dp.toPx(), places[i] + 8.dp.toPx()))
        }
        val now = Offset(wide - 26.dp.toPx(), y(play.now))
        val path = candles.takeLast(48)
        if (path.size > 1) {
            val points = path.mapIndexed { i, k -> Offset(axis(i, path.size - 1, now.x), y(if (i == path.lastIndex) play.now else k.close)) }
            drawPath(linePath(points), c.accent, style = lineStroke())
            val start = path.indexOfLast { it.openTime <= p.openedAt }
            if (start >= 0) {
                drawCircle(c.bgBase, 6.dp.toPx(), Offset(points[start].x, y(p.entry)))
                drawCircle(c.labelPrimary, 4.5.dp.toPx(), Offset(points[start].x, y(p.entry)))
            }
        }
        val finger = if (price == play.now) now else Offset(wide - 8.dp.toPx(), y(price))
        if (finger != now) drawPath(linePath(listOf(now, finger)), c.labelPrimary, style = lineStroke(dash(3f, 5f)))
        drawCircle(c.bgBase, 9.dp.toPx(), finger)
        drawCircle(c.labelPrimary, 6.5.dp.toPx(), finger)
    }
}
