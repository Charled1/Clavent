package dev.clavent.ui.futures

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyChoice
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyPage
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.budget.ui.dash
import dev.clavent.budget.ui.label
import dev.clavent.futures.Kind
import dev.clavent.futures.Moves
import dev.clavent.futures.NextDay
import dev.clavent.futures.PlanPlay
import dev.clavent.futures.PlayEnd
import dev.clavent.futures.Position
import dev.clavent.futures.Proposal
import dev.clavent.futures.Side
import dev.clavent.futures.Together
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpSlider
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Hepsi birlikte: are the open trades separate ideas, and what do they lose together? */
@Composable
internal fun TogetherPage(
    view: VadeliView,
    /** The last week of the open coins; null while it is read. */
    moves: Moves?,
    onBack: () -> Unit,
    work: CoroutineContext = Dispatchers.Default,
) {
    val cash = rememberCash()
    MoneyPage(stringResource(R.string.vd_together), onBack) {
        val now = view.together.mapNotNull { it.play }.filter { it.position.stopKnown }
        if (now.isEmpty()) {
            MoneyHeadline(stringResource(R.string.vd_together_none))
            MoneyText(stringResource(R.string.vd_together_none_text))
            return@MoneyPage
        }
        val asked = view.asking?.takeIf { it.gate.go && (it.gate.sizing?.qty ?: 0.0) > 0 }
        val biggest = now.maxBy { t -> moves?.let { Together.swing(t, it) }?.let(::abs) ?: t.risk }
        val coin = coinName(biggest.position.symbol)
        val ways =
            buildList {
                add(stringResource(R.string.vd_mix_now) to now)
                if (now.size > 1) {
                    add(stringResource(R.string.vd_mix_without, coin) to now - biggest)
                    add(stringResource(R.string.vd_mix_other, coin) to now.map { if (it === biggest) reversed(it, view) else it })
                }
                if (asked != null) add(stringResource(R.string.vd_mix_with, coinName(asked.symbol)) to now + opened(asked, view))
            }
        var picked by rememberSaveable { mutableIntStateOf(0) }
        val chosen = picked.coerceAtMost(ways.lastIndex)
        val trades = ways[chosen].second
        if (moves == null) {
            MoneyHeadline(pluralStringResource(R.plurals.vd_together_open, trades.size, trades.size))
            MoneyText(stringResource(R.string.vd_together_reading))
            return@MoneyPage
        }
        val ideas = Together.ideas(trades, moves)
        val opposite = trades.map { it.position.side }.distinct().size > 1
        MoneyHeadline(
            when {
                ideas == null -> pluralStringResource(R.plurals.vd_together_open, trades.size, trades.size)
                trades.size == 1 -> stringResource(R.string.vd_together_one)
                ideas < trades.size * 0.62 -> stringResource(R.string.vd_together_same, trades.size, cash.number(ideas, 1))
                else -> stringResource(R.string.vd_together_apart, trades.size, cash.number(ideas, 1))
            },
        )
        MoneyText(
            when {
                ideas == null -> stringResource(R.string.vd_together_unknown)
                trades.size == 1 -> stringResource(R.string.vd_together_one_text)
                opposite -> stringResource(R.string.vd_together_other_text)
                ideas < trades.size * 0.62 -> stringResource(R.string.vd_together_same_text)
                else -> stringResource(R.string.vd_together_apart_text)
            } + if (view.held.isEmpty()) " " + stringResource(R.string.vd_together_virtual) else "",
        )
        if (ways.size > 1) VadeliChips(ways.map { it.first }, chosen) { picked = it }
        if (ideas != null) Links(trades, moves, cash)
        var gap by rememberSaveable { mutableStateOf(false) }
        Bitcoin(view, trades, moves, gap, cash) { gap = it }
        if (ideas != null) key(chosen) { Tomorrow(trades, moves, gap, cash, work) }
    }
}

/** The same trade the other way round, with its stop and target mirrored around the price. */
private fun reversed(
    t: PlanPlay,
    view: VadeliView,
): PlanPlay {
    val p = t.position
    val other =
        p.copy(
            side = if (p.side == Side.LONG) Side.SHORT else Side.LONG,
            entry = t.now,
            stop = 2 * t.now - p.stop,
            tp = 2 * t.now - p.tp,
            management = null,
            planStep = 0,
            realizedPnl = 0.0,
        )
    return PlanPlay(other, t.now, view.rules.feeRoundTrip)
}

private fun opened(
    p: Proposal,
    view: VadeliView,
): PlanPlay =
    PlanPlay(
        Position(p.id, Kind.REAL, p.id, p.symbol, p.side, p.entry, p.gate.sizing?.qty ?: 0.0, p.stop, p.tp, view.now, view.now, management = p.management),
        p.entry,
        view.rules.feeRoundTrip,
    )

/** A circle per trade, as big as what it moves on a usual day; the thicker the line, the more two coins move together. */
@Composable
private fun Links(
    trades: List<PlanPlay>,
    moves: Moves,
    cash: Cash,
) {
    val c = Cp.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelMedium.copy(color = c.labelSecondary)
    val strong = MaterialTheme.typography.labelLarge.copy(color = c.labelPrimary)
    val weights = trades.map { Together.swing(it, moves) ?: 0.0 }
    val same = stringResource(R.string.vd_link_same)
    val apart = stringResource(R.string.vd_link_apart)

    // How many of ten days two coins with this link end on the same side.
    fun days(link: Double) = ((0.5 + asin(link) / PI) * 10).roundToInt()

    fun link(
        i: Int,
        j: Int,
    ) = moves.link(trades[i].position.symbol, trades[j].position.symbol)
    val pairs = trades.indices.flatMap { i -> (i + 1 until trades.size).mapNotNull { j -> link(i, j)?.let { Triple(i, j, it) } } }

    fun words(
        i: Int,
        j: Int,
        l: Double,
    ): String = if (trades[i].position.side == trades[j].position.side) same.format(days(l)) else apart.format(days(l))
    val spoken = pairs.joinToString { (i, j, l) -> coinName(trades[i].position.symbol) + " " + coinName(trades[j].position.symbol) + " " + words(i, j, l) }
    Canvas(Modifier.fillMaxWidth().padding(top = Space.sm).height((if (trades.size > 2) 250 else 130).dp).clearAndSetSemantics { contentDescription = spoken }) {
        val biggest = weights.maxOf { abs(it) }.coerceAtLeast(1e-9)
        val middle = Offset(size.width / 2, size.height / 2)
        val places =
            trades.indices.map { i ->
                if (trades.size == 1) return@map middle
                val turn = if (trades.size == 2) i * PI else i * 2 * PI / trades.size - PI / 2
                val lift = if (trades.size == 3) 18.dp.toPx() else 0f
                middle + Offset((cos(turn) * size.width * 0.34).toFloat(), (sin(turn) * size.height * 0.36).toFloat() + lift)
            }
        pairs.forEach { (i, j, l) ->
            val against = trades[i].position.side != trades[j].position.side
            val color = if (against) c.success else c.accent
            drawLine(color, places[i], places[j], (l * l * 16).toFloat().dp.toPx().coerceAtLeast(1f), alpha = 0.5f, pathEffect = if (against) dash(10f, 6f) else null)
        }
        // With many trades the words would cover the circles; TalkBack still reads them.
        if (trades.size <= 4) {
            pairs.forEach { (i, j, l) ->
                // Diagonals cross in the middle, so each writes nearer to one end.
                val part = if (trades.size == 4 && j - i == 2) 0.3f else 0.5f
                val at = places[i] + (places[j] - places[i]) * part
                val days = "${days(l)}/10"
                val text = measurer.measure(days, strong, maxLines = 1, softWrap = false)
                val pad = 7.dp.toPx()
                val left = (at.x - text.size.width / 2 - pad).coerceIn(0f, size.width - text.size.width - 2 * pad)
                drawPath(bar(left, at.y - text.size.height / 2 - 2.dp.toPx(), text.size.width + 2 * pad, text.size.height + 4.dp.toPx(), 10.dp.toPx()), c.bgBase)
                label(measurer, days, strong, Offset(left + pad, at.y))
            }
        }
        trades.forEachIndexed { i, t ->
            val r = (20 + 16 * sqrt(abs(weights[i]) / biggest)).toFloat().dp.toPx()
            drawCircle(c.bgBase, r + 2.dp.toPx(), places[i])
            drawCircle(c.accentSoft, r, places[i])
            drawCircle(if (t.position.side == Side.SHORT) c.success else c.accent, r, places[i], style = Stroke(2.dp.toPx()))
            label(measurer, coinName(t.position.symbol), strong, places[i] - Offset(0f, 7.dp.toPx()), 0.5f)
            label(measurer, cash.usd(abs(weights[i])), small, places[i] + Offset(0f, 10.dp.toPx()), 0.5f)
        }
    }
    MoneyNote(stringResource(R.string.vd_link_key))
}

@Composable
private fun Bitcoin(
    view: VadeliView,
    trades: List<PlanPlay>,
    moves: Moves,
    gap: Boolean,
    cash: Cash,
    onGap: (Boolean) -> Unit,
) {
    val c = Cp.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelMedium.copy(color = c.labelSecondary)
    val strong = MaterialTheme.typography.labelLarge.copy(color = c.labelPrimary)
    var half by rememberSaveable { mutableIntStateOf(-12) }
    val percent = half / 2.0
    val changes = Together.shock(trades, moves, percent, gap)
    val known = changes.filterNotNull()
    if (known.isEmpty()) return
    MoneySection(stringResource(R.string.vd_btc)) {
        val name = stringResource(R.string.vd_btc_slider)
        MoneyChoice(name, (if (percent > 0) "+" else "") + cash.percent(percent, 1))
        Box(Modifier.semantics { contentDescription = name }) { CpSlider(half, -30..20) { half = it } }
        val total = known.sum()
        val stopped =
            trades.count { t ->
                moves.bitcoin[t.position.symbol]?.let { t.to((t.now * (1 + it * percent / 100)).coerceAtLeast(t.now * 0.01)).end == PlayEnd.STOP } == true
            }
        val equity = view.account?.equity?.takeIf { it > 0 && view.held.isNotEmpty() }
        MoneyText(
            buildString {
                append(
                    when {
                        percent == 0.0 -> stringResource(R.string.vd_btc_still)
                        total < 0 -> stringResource(R.string.vd_btc_lose, cash.usd(-total))
                        else -> stringResource(R.string.vd_btc_gain, cash.usd(total))
                    },
                )
                if (percent != 0.0 && equity != null) append(" " + stringResource(R.string.vd_btc_share, cash.percent(abs(total) / equity * 100, 1)))
                if (stopped > 0) append(" " + pluralStringResource(if (gap) R.plurals.vd_btc_stopped_gap else R.plurals.vd_btc_stopped, stopped, stopped))
                if (known.size < changes.size) append(" " + stringResource(R.string.vd_btc_missing))
            },
        )
        val row = 34.dp
        Canvas(Modifier.fillMaxWidth().padding(top = Space.md).height(row * trades.size).clearAndSetSemantics {}) {
            val name2 = size.width * 0.18f
            val middle = name2 + (size.width - name2) / 2
            val most = maxOf(20.0, known.maxOf { abs(it) })
            drawLine(c.borderStrong, Offset(middle, 0f), Offset(middle, size.height), 1.dp.toPx())
            trades.forEachIndexed { i, t ->
                val y = row.toPx() * i + 6.dp.toPx()
                label(measurer, coinName(t.position.symbol), strong, Offset(0f, y + 10.dp.toPx()))
                val v = changes[i] ?: return@forEachIndexed
                val wide = (abs(v) / most * (size.width - middle) * 0.62f).toFloat()
                val shape = bar(if (v < 0) middle - wide else middle, y, wide, 20.dp.toPx())
                if (v < 0) hatch(shape, c.warn) else drawPath(shape, c.success)
                val gone = 7.dp.toPx()
                label(measurer, cash.signed(v), small, Offset(if (v < 0) middle - wide - gone else middle + wide + gone, y + 10.dp.toPx()), if (v < 0) 1f else 0f)
            }
        }
        VadeliSwitch(stringResource(R.string.vd_gap), stringResource(R.string.vd_gap_text), gap, onChange = onGap)
    }
}

/** Four thousand invented days: how bad a bad one is, and how often everything stops at once. */
@Composable
private fun Tomorrow(
    trades: List<PlanPlay>,
    moves: Moves,
    gap: Boolean,
    cash: Cash,
    work: CoroutineContext,
) {
    val c = Cp.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelMedium.copy(color = c.labelTertiary)
    val days by produceState<Pair<NextDay, NextDay>?>(null, trades.map { it.position to it.now }, moves, gap) {
        value =
            withContext(work) {
                val linked = Together.nextDay(trades, moves, gap)
                val apart = Together.nextDay(trades, moves, gap, apart = true)
                if (linked == null || apart == null) null else linked to apart
            }
    }
    MoneySection(stringResource(R.string.vd_next)) {
        val both = days
        if (both == null) {
            MoneyText(stringResource(R.string.vd_next_counting))
            return@MoneySection
        }
        val (linked, apart) = both
        MoneyText(
            stringResource(R.string.vd_next_bad, cash.usd(-linked.badDay)) +
                if (trades.size > 1) " " + stringResource(R.string.vd_next_all, cash.chance(linked.allStopped), cash.chance(apart.allStopped)) else "",
        )
        val here = stringResource(R.string.vd_next_here)
        val bars = 30
        val low = linked.results.first()
        val high = linked.results[linked.results.size * 995 / 1000]
        val key = stringResource(R.string.vd_next_key)
        val counts =
            remember(linked) {
                IntArray(bars).also {
                        n ->
                    linked.results.forEach { v -> ((v - low) / (high - low).coerceAtLeast(1e-9) * bars).toInt().takeIf { it < bars }?.let { n[it]++ } }
                }
            }
        Canvas(Modifier.fillMaxWidth().padding(top = Space.md).height(140.dp).clearAndSetSemantics { contentDescription = key }) {
            val floor = size.height - 24.dp.toPx()
            val step = size.width / bars
            val most = counts.max().coerceAtLeast(1)
            counts.forEachIndexed { i, n ->
                if (n == 0) return@forEachIndexed
                val tall = (n.toFloat() / most * floor).coerceAtLeast(2.dp.toPx())
                val shape = bar(i * step + 1, floor - tall, step - 2, tall, 2.dp.toPx())
                if (low + (high - low) * i / bars <= linked.badBelow) hatch(shape, c.warn) else drawPath(shape, c.labelTertiary, alpha = 0.55f)
            }
            drawLine(c.borderStrong, Offset(0f, floor), Offset(size.width, floor), 1.dp.toPx())
            val zero = ((0 - low) / (high - low).coerceAtLeast(1e-9) * size.width).toFloat().coerceIn(0f, size.width)
            drawLine(c.labelPrimary, Offset(zero, 0f), Offset(zero, floor + 4.dp.toPx()), 1.dp.toPx())
            label(measurer, cash.signed(low), small, Offset(0f, size.height - 8.dp.toPx()))
            label(measurer, cash.signed(high), small, Offset(size.width, size.height - 8.dp.toPx()), 1f)
            if (zero / size.width in 0.25f..0.75f) label(measurer, here, small, Offset(zero, size.height - 8.dp.toPx()), 0.5f)
        }
        MoneyNote(key)
    }
}
