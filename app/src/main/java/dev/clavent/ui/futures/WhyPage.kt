package dev.clavent.ui.futures

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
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
import dev.clavent.budget.ui.areaPath
import dev.clavent.budget.ui.label
import dev.clavent.budget.ui.linePath
import dev.clavent.budget.ui.lineStroke
import dev.clavent.futures.Alike
import dev.clavent.futures.AlikeTrade
import dev.clavent.futures.Belief
import dev.clavent.futures.Counted
import dev.clavent.futures.Proposal
import dev.clavent.futures.ProposalStatus
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.CpSlider
import dev.clavent.ui.theme.Space
import kotlin.math.abs
import kotlin.math.exp

/** Neden bu işlem: what trades like it made, how sure that is once costs and doubt are counted, and what speaks for and against. */
@Composable
internal fun WhyPage(
    view: VadeliView,
    id: String,
    act: VadeliActions,
    busy: Boolean,
    onBack: () -> Unit,
) {
    val cash = rememberCash()
    val p = view.proposals.firstOrNull { it.id == id }
    MoneyPage(p?.let { stringResource(R.string.vd_why_title, coinName(it.symbol)) } ?: stringResource(R.string.vd_why), onBack) {
        if (p == null) {
            MoneyText(stringResource(R.string.vd_why_gone))
            return@MoneyPage
        }
        val alike = remember(view.positions, p) { Alike.of(p, view.positions, view.proposals, view.portfolio, view.rules.feeRoundTrip) }
        var counted by remember { mutableStateOf(Counted()) }
        var doubt by rememberSaveable { mutableIntStateOf(DOUBT) }
        val rs = Alike.results(alike, counted)
        val belief = Alike.belief(rs, doubt)
        val risk = p.gate.sizing?.risk?.takeIf { it > 0 }
        // Without a size the past is told as what ten dollars at risk made.
        val unit = risk ?: 10.0
        if (belief == null) {
            MoneyHeadline(stringResource(R.string.vd_why_little))
            MoneyText(pluralStringResource(R.plurals.vd_why_little_text, alike.size, alike.size))
            VotesOn(p.votes)
        } else {
            MoneyHeadline(
                if (belief.seen > 0) {
                    stringResource(R.string.vd_why_gain, cash.usd(unit), cash.usd(belief.seen * unit))
                } else {
                    stringResource(R.string.vd_why_lose, cash.usd(-belief.seen * unit))
                },
            )
            val lost = rs.count { it < 0 }
            MoneyText(stringResource(R.string.vd_why_chance, cash.chance(belief.gains)) + " " + pluralStringResource(R.plurals.vd_why_lost, rs.size, rs.size, lost))
            VotesOn(p.votes)
            Past(alike, counted, unit, cash)
            Curve(belief, unit, cash)
            CostChips(alike, counted) { counted = it }
            val word =
                when {
                    doubt == 0 -> R.string.vd_doubt_none
                    doubt < 60 -> R.string.vd_doubt_some
                    doubt < 110 -> R.string.vd_doubt_much
                    else -> R.string.vd_doubt_most
                }
            val name = stringResource(R.string.vd_doubt)
            MoneyChoice(name, stringResource(word))
            Box(Modifier.semantics { contentDescription = name }) { CpSlider(doubt, 0..160, 5) { doubt = it } }
            MoneyNote(stringResource(R.string.vd_doubt_note))
        }
        ForAndAgainst(p)
        Order(view, p, cash)
        PlanSteps(p.entry, p.stop, p.tp, p.management, cash, maxHoldMs = p.maxHoldMs)
        Answer(view, p, act, busy)
    }
}

private const val DOUBT = 40

/** Each past trade as one mark, gains right of zero and losses left of it; hollow ones would not have been filled. */
@Composable
private fun Past(
    alike: List<AlikeTrade>,
    counted: Counted,
    unit: Double,
    cash: Cash,
) {
    val c = Cp.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelMedium.copy(color = c.labelTertiary)
    val everyone = counted.copy(unfilled = false)
    val rows = Alike.results(alike, everyone).zip(alike.map { it.unfilled })
    val used = Alike.results(alike, counted)
    val missed = alike.count { it.unfilled }
    val text =
        stringResource(R.string.vd_past_text, used.size, cash.signed(used.average() * unit)) +
            if (missed > 0) " " + pluralStringResource(if (counted.unfilled) R.plurals.vd_past_missed else R.plurals.vd_past_all, missed, missed) else ""
    val gain = stringResource(R.string.vd_gain)
    val loss = stringResource(R.string.vd_loss)
    MoneySection(stringResource(R.string.vd_past), text) {
        Canvas(Modifier.fillMaxWidth().height(136.dp).clearAndSetSemantics { contentDescription = text }) {
            val low = minOf(-1.5, rows.minOf { it.first } - 0.2)
            val high = maxOf(1.5, rows.maxOf { it.first } + 0.2)

            fun x(v: Double) = axis(v, high - low, size.width, origin = low)
            val floor = size.height - 24.dp.toPx()
            val cell = 10.dp.toPx()
            val bins = (size.width / cell).toInt()
            val fits = ((floor - 24.dp.toPx()) / cell).toInt().coerceAtLeast(1)
            val counts = IntArray(bins + 1)
            rows.sortedBy { it.first }.forEach { (v, unfilled) ->
                val bin = (x(v) / cell).toInt().coerceIn(0, bins)
                val row = counts[bin]++
                val at = Offset((bin + 0.5f) * cell, floor - (row % fits + 0.6f) * cell)
                val color = if (v < 0) c.warn else c.success
                if (unfilled) {
                    drawCircle(c.labelTertiary, 3.5.dp.toPx(), at, style = Stroke(1.5.dp.toPx()))
                } else if (v < 0) {
                    drawPath(bar(at.x - 3.5.dp.toPx(), at.y - 3.5.dp.toPx(), 7.dp.toPx(), 7.dp.toPx(), 1.5.dp.toPx()), color)
                } else {
                    drawCircle(color, 4.dp.toPx(), at)
                }
            }
            drawLine(c.borderStrong, Offset(0f, floor), Offset(size.width, floor), 1.dp.toPx())
            drawLine(c.labelTertiary, Offset(x(0.0), 0f), Offset(x(0.0), floor), 1.dp.toPx())
            label(measurer, loss, small, Offset(x(0.0) - 6.dp.toPx(), 8.dp.toPx()), 1f)
            label(measurer, gain, small, Offset(x(0.0) + 6.dp.toPx(), 8.dp.toPx()))
            for (v in listOf(-1.0, 0.0, 1.0, 2.0)) {
                if (v in low..high) label(measurer, if (v == 0.0) "0" else cash.signed(v * unit), small, Offset(x(v), size.height - 8.dp.toPx()), 0.5f)
            }
        }
    }
}

/** Where the true average may lie; the hatched part is every case in which the idea loses. */
@Composable
private fun Curve(
    belief: Belief,
    unit: Double,
    cash: Cash,
) {
    val c = Cp.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelMedium.copy(color = c.labelTertiary)
    val strong = MaterialTheme.typography.labelLarge.copy(color = c.labelPrimary)
    val lose = stringResource(R.string.vd_curve_lose, cash.chance(1 - belief.gains))
    val gain = stringResource(R.string.vd_curve_gain, cash.chance(belief.gains))
    MoneySection(stringResource(R.string.vd_curve), stringResource(R.string.vd_curve_text)) {
        Canvas(Modifier.fillMaxWidth().height(150.dp).clearAndSetSemantics { contentDescription = "$lose, $gain" }) {
            val reach = maxOf(0.7, abs(belief.avg) + 3 * belief.error)
            val floor = size.height - 24.dp.toPx()

            fun x(v: Double) = axis(v, 2 * reach, size.width, origin = -reach)

            fun y(v: Double) = axis(exp(-((v - belief.avg) / belief.error).let { it * it } / 2), 1, 40.dp.toPx(), floor)

            fun part(
                from: Double,
                to: Double,
            ) = (0..60).map { from + (to - from) * it / 60 }.map { Offset(x(it), y(it)) }
            val minus = part(-reach, 0.0)
            val plus = part(0.0, reach)
            hatch(areaPath(minus, listOf(Offset(x(-reach), floor), Offset(x(0.0), floor))), c.warn)
            drawPath(areaPath(plus, listOf(Offset(x(0.0), floor), Offset(x(reach), floor))), c.success, alpha = 0.28f)
            drawPath(linePath(minus + plus), c.labelPrimary, style = lineStroke())
            drawLine(c.borderStrong, Offset(0f, floor), Offset(size.width, floor), 1.dp.toPx())
            drawLine(c.labelSecondary, Offset(x(0.0), 26.dp.toPx()), Offset(x(0.0), floor + 4.dp.toPx()), 1.dp.toPx())
            label(measurer, lose, strong, Offset(0f, 10.dp.toPx()))
            label(measurer, gain, strong, Offset(size.width, 10.dp.toPx()), 1f)
            for (v in listOf(-reach * 0.6, 0.0, reach * 0.6)) {
                label(measurer, if (v == 0.0) "0" else cash.signed(v * unit), small, Offset(x(v), size.height - 8.dp.toPx()), 0.5f)
            }
        }
    }
}

/** Taking a cost out of the count shows what it does; nothing is changed by it. */
@Composable
private fun CostChips(
    alike: List<AlikeTrade>,
    counted: Counted,
    onChange: (Counted) -> Unit,
) {
    var said by rememberSaveable { mutableIntStateOf(R.string.vd_cost_commission_text) }
    MoneyText(stringResource(R.string.vd_cost_count), Modifier.padding(top = Space.lg))
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = Space.sm),
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        @Composable
        fun chip(
            name: Int,
            text: Int,
            on: Boolean,
            next: Counted,
        ) = CpFilterChip(
            on,
            {
                said = text
                onChange(next)
            },
            stringResource(name),
            multi = true,
        )
        chip(R.string.vd_cost_commission, R.string.vd_cost_commission_text, counted.commission, counted.copy(commission = !counted.commission))
        chip(R.string.vd_cost_slippage, R.string.vd_cost_slippage_text, counted.slippage, counted.copy(slippage = !counted.slippage))
        chip(R.string.vd_cost_funding, R.string.vd_cost_funding_text, counted.funding, counted.copy(funding = !counted.funding))
        if (alike.any { it.unfilled }) {
            chip(R.string.vd_cost_unfilled, R.string.vd_cost_unfilled_text, counted.unfilled, counted.copy(unfilled = !counted.unfilled))
        }
    }
    MoneyNote(stringResource(said))
}

@Composable
private fun ForAndAgainst(p: Proposal) {
    val context = LocalContext.current
    MoneySection(stringResource(R.string.vd_sides)) {
        if (p.reasoning.isNotBlank()) VadeliMoment(p.reasoning, stringResource(R.string.vd_side_for))
        p.gate.blocks.forEach { VadeliMoment(findingText(context, it), stringResource(R.string.vd_side_block), loss = true) }
        p.gate.warnings.forEach { VadeliMoment(findingText(context, it), stringResource(R.string.vd_side_against), loss = true) }
        if (p.gate.blocks.isEmpty() && p.gate.warnings.isEmpty()) MoneyText(stringResource(R.string.vd_side_no_against))
        if (p.lessonsUsed.isNotEmpty()) {
            MoneyNote(pluralStringResource(R.plurals.vd_side_lessons, p.lessonsUsed.size, p.lessonsUsed.size))
        }
    }
}

@Composable
private fun Order(
    view: VadeliView,
    p: Proposal,
    cash: Cash,
) {
    val s = p.gate.sizing
    MoneySection(stringResource(R.string.vd_order)) {
        val size =
            if (s == null) {
                stringResource(R.string.vd_order_no_size)
            } else {
                stringResource(R.string.vd_order_size, cash.quantity(s.qty), coinName(p.symbol), cash.usd(s.notional), view.rules.leverage)
            }
        MoneyLine(stringResource(R.string.vd_entry), size, cash.price(p.entry))
        MoneyLine(stringResource(R.string.vd_stop), s?.let { stringResource(R.string.vd_order_stop, cash.usd(it.risk)) }, cash.price(p.stop))
        MoneyLine(
            stringResource(R.string.vd_target),
            stringResource(if (p.management != null) R.string.vd_order_target_plan else R.string.vd_order_target),
            cash.price(p.tp),
            last = true,
        )
    }
}

@Composable
private fun Answer(
    view: VadeliView,
    p: Proposal,
    act: VadeliActions,
    busy: Boolean,
) {
    val left = ((p.expiresAt - view.now) / 60_000).toInt()
    when {
        p.status == ProposalStatus.PENDING ->
            VadeliCard(stringResource(R.string.vd_waiting, coinName(p.symbol)), stringResource(R.string.vd_answer_sent)) {
                if (!p.unwinding) CpButton(stringResource(R.string.vd_withdraw), { act.withdraw(p) }, primary = false, enabled = !busy)
            }
        p.status == ProposalStatus.OPEN && left < 0 -> VadeliCard(stringResource(R.string.vd_answer_late), stringResource(R.string.vd_answer_late_text))
        p.status == ProposalStatus.OPEN && p.gate.go ->
            VadeliCard(
                stringResource(R.string.vd_answer),
                pluralStringResource(R.plurals.vd_answer_text, left, left),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    CpButton(stringResource(R.string.vd_approve), { act.approve(p) }, enabled = !busy)
                    CpButton(stringResource(R.string.vd_skip), { act.skip(p) }, primary = false, enabled = !busy)
                }
            }
        p.status == ProposalStatus.OPEN || p.status == ProposalStatus.BLOCKED ->
            VadeliCard(stringResource(R.string.vd_answer_no), stringResource(R.string.vd_answer_no_text))
        else -> MoneyNote(stringResource(R.string.vd_answer_over))
    }
    MoneyGo(stringResource(R.string.vd_chart_go), Modifier) { act.open(VadeliRoute.CHART + p.symbol) }
}
