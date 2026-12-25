package dev.clavent.ui.futures

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.graphics.StrokeCap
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
import dev.clavent.budget.ui.MoneyChoice
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyKey
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.budget.ui.areaPath
import dev.clavent.budget.ui.dash
import dev.clavent.budget.ui.label
import dev.clavent.budget.ui.linePath
import dev.clavent.budget.ui.lineStroke
import dev.clavent.futures.Luck
import dev.clavent.futures.MarketRegime
import dev.clavent.futures.SignalPair
import dev.clavent.futures.Spread
import dev.clavent.futures.StrategyJudge
import dev.clavent.futures.StrategyStatus
import dev.clavent.futures.StrategyTrade
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpSlider
import dev.clavent.ui.theme.Space

/** Laboratuvar: is a strategy's gain real, or would the best of so many tries look as good by luck? */
@Composable
internal fun LabPage(
    board: StrategyBoard?,
    pairs: List<SignalPair>,
    working: Boolean,
    onStrategies: (String?) -> Unit,
    onSearch: () -> Unit,
) {
    val cash = rememberCash()
    val lines = board?.active.orEmpty()
    if (board == null || lines.isEmpty()) {
        MoneyHeadline(stringResource(R.string.vd_lab_none))
        MoneyText(stringResource(if (working) R.string.vd_lab_working else R.string.vd_lab_none_text))
        if (board != null && !working) CpButton(stringResource(R.string.strategy_search_first), onSearch, Modifier.padding(top = Space.lg))
        if (board?.ended?.isNotEmpty() == true) MoneyGo(stringResource(R.string.vd_lab_book), Modifier) { onStrategies(null) }
        return
    }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    val line = lines.firstOrNull { it.strategy.id == picked } ?: lines.first()
    VadeliChips(lines.map { it.strategy.name }, lines.indexOf(line)) { picked = lines[it].strategy.id }
    val trades = remember(line) { line.trades.filter { it.counts }.sortedBy { it.exitAt } }
    val tried = remember(board, line) { StrategyJudge.examsAround(line.strategy, (board.active + board.ended).map { it.strategy }) }
    if (trades.size < Spread.MIN_TRADES) {
        MoneyHeadline(stringResource(R.string.vd_lab_young))
        MoneyText(
            pluralStringResource(R.plurals.vd_lab_young_text, trades.size, trades.size, StrategyJudge.MIN_LIVE) + " " +
                stringResource(R.string.vd_lab_exam, line.strategy.exam.sealed.trades, cash.ten(line.strategy.exam.sealed.avgR)),
        )
    } else {
        Band(line.strategy.id, trades, tried, cash)
        Regimes(trades, cash)
    }
    Real(line, pairs.filter { it.strategyId == line.strategy.id }, cash)
    MoneySection(stringResource(R.string.vd_lab_more), line.strategy.how) {
        MoneyGo(stringResource(R.string.vd_lab_page), Modifier) { onStrategies(line.strategy.id) }
        MoneyGo(stringResource(R.string.vd_lab_book), Modifier) { onStrategies(null) }
    }
}

@Composable
private fun Band(
    id: String,
    trades: List<StrategyTrade>,
    tried: Int,
    cash: Cash,
) {
    val c = Cp.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelMedium.copy(color = c.labelTertiary)
    val strong = MaterialTheme.typography.labelLarge.copy(color = c.labelPrimary)
    var count by rememberSaveable(id, trades.size) { mutableIntStateOf(trades.size) }
    var tries by rememberSaveable(id, tried) { mutableIntStateOf(tried) }
    val rs = trades.map { it.r }
    val seen = rs.take(count)
    val spread = Spread.of(seen) ?: return
    val luck = Luck.chance(spread, tries)
    val none = spread.avg < 0.03
    val good = !none && luck < 0.05
    MoneyHeadline(
        stringResource(
            when {
                none -> R.string.vd_luck_loses
                good -> R.string.vd_luck_hard
                luck > 0.6 -> R.string.vd_luck_easy
                else -> R.string.vd_luck_maybe
            },
        ),
    )
    MoneyText(
        pluralStringResource(R.plurals.vd_luck_avg, count, count, cash.ten(spread.avg)) + " " +
            stringResource(
                if (none) {
                    R.string.vd_luck_loses_text
                } else if (good) {
                    R.string.vd_luck_out
                } else {
                    R.string.vd_luck_in
                },
            ),
    )
    val totals = seen.runningFold(0.0) { a, b -> a + b }
    val everything = rs.runningFold(0.0) { a, b -> a + b }
    val inside = stringResource(R.string.vd_luck_band)
    val total = stringResource(R.string.vd_luck_total, cash.signed(totals.last() * 10))
    val first = stringResource(R.string.vd_luck_first)
    val last = stringResource(R.string.vd_luck_last, rs.size)
    Canvas(Modifier.fillMaxWidth().padding(top = Space.md).height(210.dp).clearAndSetSemantics { contentDescription = total }) {
        val floor = size.height - 24.dp.toPx()
        val edge = rs.indices.map { Luck.edge(rs, it + 1, tries) }
        val top = maxOf(edge.last() * 1.05, everything.max() * 1.1, 1.0)
        val low = minOf(-top * 0.42, everything.min() * 1.1)

        fun at(
            i: Int,
            v: Double,
        ) = Offset(size.width * i / rs.size, (10.dp.toPx() + (top - v) / (top - low) * (floor - 10.dp.toPx())).toFloat())
        val upper = listOf(at(0, 0.0)) + edge.mapIndexed { i, v -> at(i + 1, v) }
        val lower = listOf(at(0, 0.0)) + edge.mapIndexed { i, v -> at(i + 1, maxOf(low, -v)) }
        drawPath(areaPath(upper, lower), c.bgModule)
        drawPath(linePath(upper), c.labelTertiary, style = Stroke(1.dp.toPx(), pathEffect = dash(4f, 4f)))
        drawLine(c.borderStrong, at(0, 0.0), at(rs.size, 0.0), 1.dp.toPx())
        drawPath(linePath(totals.mapIndexed { i, v -> at(i, v) }), c.accent, style = lineStroke())
        val end = at(count, totals.last())
        drawCircle(c.bgBase, 7.dp.toPx(), end)
        drawCircle(c.labelPrimary, 5.dp.toPx(), end)
        val right = end.x > size.width * 0.6f
        label(measurer, total, strong, Offset(end.x + (if (right) -10 else 10).dp.toPx(), end.y - 14.dp.toPx()), if (right) 1f else 0f)
        label(measurer, inside, small, Offset(2.dp.toPx(), floor - 10.dp.toPx()))
        label(measurer, first, small, Offset(0f, size.height - 8.dp.toPx()))
        label(measurer, last, small, Offset(size.width, size.height - 8.dp.toPx()), 1f)
    }
    val countName = stringResource(R.string.vd_luck_count)
    if (rs.size > Spread.MIN_TRADES) {
        MoneyChoice(countName, "$count")
        Box(Modifier.semantics { contentDescription = countName }) { CpSlider(count, Spread.MIN_TRADES..rs.size) { count = it } }
    }
    val triesName = stringResource(R.string.vd_luck_tries)
    MoneyChoice(triesName, "$tries")
    Box(Modifier.semantics { contentDescription = triesName }) { CpSlider(tries, 1..maxOf(60, tried)) { tries = it } }
    val needed = Luck.needed(seen, tries)
    MoneyText(
        pluralStringResource(R.plurals.vd_luck_chance, tries, tries, cash.chance(luck)) +
            when {
                none -> " " + stringResource(R.string.vd_luck_more_useless)
                !good && needed != null && needed > count -> " " + pluralStringResource(R.plurals.vd_luck_needed, needed - count, needed - count)
                else -> ""
            },
        Modifier.padding(top = Space.sm),
    )
}

/** The same strategy while the market rose, stood still, fell or shook. */
@Composable
private fun Regimes(
    trades: List<StrategyTrade>,
    cash: Cash,
) {
    val c = Cp.colors
    val context = LocalContext.current
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelMedium.copy(color = c.labelTertiary)
    val strong = MaterialTheme.typography.labelLarge.copy(color = c.labelPrimary)
    val rows =
        listOf(MarketRegime.UP, MarketRegime.RANGE, MarketRegime.DOWN, MarketRegime.SHOCK).mapNotNull { regime ->
            val rs = trades.filter { it.regime == regime }.map { it.r }
            regimeText(context, regime)?.takeIf { rs.isNotEmpty() }?.let { Triple(it, rs.size, Spread.of(rs)) }
        }
    if (rows.isEmpty()) return
    val z = Luck.width(0.9)
    val little = stringResource(R.string.vd_market_little)
    val counts = rows.map { pluralStringResource(R.plurals.vd_trades, it.second, it.second) }
    val sure = rows.filter { (_, _, s) -> s != null && s.low(z) > 0 }.map { it.first }
    val said = rows.joinToString { (name, _, s) -> name + " " + (s?.let { cash.ten(it.avg) } ?: little) }
    MoneySection(stringResource(R.string.vd_market), stringResource(R.string.vd_market_text)) {
        Canvas(Modifier.fillMaxWidth().height((44 * rows.size + 24).dp).clearAndSetSemantics { contentDescription = said }) {
            val left = size.width * 0.34f
            val lim = 1.7
            val floor = size.height - 22.dp.toPx()

            fun x(v: Double) = (left + (v.coerceIn(-lim, lim) + lim) / (2 * lim) * (size.width - left - 8.dp.toPx())).toFloat()
            drawLine(c.borderStrong, Offset(x(0.0), 0f), Offset(x(0.0), floor), 1.dp.toPx())
            rows.forEachIndexed { i, (name, _, s) ->
                val y = (22 + i * 44).dp.toPx()
                label(measurer, name, strong, Offset(0f, y - 8.dp.toPx()))
                label(measurer, counts[i], small, Offset(0f, y + 9.dp.toPx()))
                if (s == null) {
                    label(measurer, little, small, Offset(left + 8.dp.toPx(), y))
                    return@forEachIndexed
                }
                val color =
                    if (s.low(z) > 0) {
                        c.success
                    } else if (s.high(z) < 0) {
                        c.warn
                    } else {
                        c.labelSecondary
                    }
                drawLine(c.labelTertiary, Offset(x(s.low(z)), y), Offset(x(s.high(z)), y), 3.dp.toPx(), StrokeCap.Round)
                drawCircle(color, 6.dp.toPx(), Offset(x(s.avg), y))
                // An empty dot: the range holds zero, so nothing is known yet.
                if (s.low(z) <= 0 && s.high(z) >= 0) drawCircle(c.bgBase, 4.dp.toPx(), Offset(x(s.avg), y))
            }
            for (v in listOf(-1.0, 0.0, 1.0)) {
                label(measurer, if (v == 0.0) "0" else cash.signed(v * 10), small, Offset(x(v), size.height - 8.dp.toPx()), 0.5f)
            }
        }
        MoneyText(
            when (sure.size) {
                0 -> stringResource(R.string.vd_market_none)
                rows.size -> stringResource(R.string.vd_market_all)
                else -> stringResource(R.string.vd_market_some, sure.joinToString())
            },
        )
    }
}

/** The same signals traded virtually and with real money, the ones the real order missed among them. */
@Composable
private fun Real(
    line: StrategyLine,
    pairs: List<SignalPair>,
    cash: Cash,
) {
    val c = Cp.colors
    MoneySection(stringResource(R.string.vd_same)) {
        val filled = pairs.filter { it.real != null }
        if (filled.isEmpty()) {
            MoneyText(stringResource(if (line.strategy.status == StrategyStatus.PROVEN) R.string.vd_same_none_proven else R.string.vd_same_none))
            return@MoneySection
        }
        var all by rememberSaveable { mutableStateOf(true) }
        val shown = if (all) pairs else filled
        val missed = pairs.size - filled.size
        val virtual = shown.map { it.virtual }.average()
        val real = shown.sumOf { it.real ?: 0.0 } / shown.size
        val text =
            pluralStringResource(R.plurals.vd_same_text, shown.size, shown.size, cash.ten(virtual), cash.ten(real)) +
                if (missed > 0) " " + pluralStringResource(if (all) R.plurals.vd_same_missed else R.plurals.vd_same_hidden, missed, missed) else ""
        MoneyText(text)
        Canvas(Modifier.fillMaxWidth().padding(top = Space.md).height(130.dp).clearAndSetSemantics { contentDescription = text }) {
            val rows = shown.takeLast(24)
            val values = rows.map { it.virtual } + rows.mapNotNull { it.real } + 0.0
            val high = values.max() + 0.3
            val low = values.min() - 0.3

            fun y(v: Double) = ((high - v) / (high - low) * size.height).toFloat()
            drawLine(c.borderStrong, Offset(0f, y(0.0)), Offset(size.width, y(0.0)), 1.dp.toPx())
            val step = (size.width / rows.size).coerceAtMost(28.dp.toPx())
            rows.forEachIndexed { i, r ->
                val x = step * (i + 0.5f)
                val got = r.real
                if (got != null) drawLine(c.borderStrong, Offset(x, y(r.virtual)), Offset(x, y(got)), 2.dp.toPx())
                drawCircle(c.bgBase, 5.dp.toPx(), Offset(x, y(r.virtual)))
                drawCircle(c.labelSecondary, 5.dp.toPx(), Offset(x, y(r.virtual)), style = Stroke(1.5.dp.toPx()))
                if (got != null) {
                    drawCircle(c.accent, 4.dp.toPx(), Offset(x, y(got)))
                } else {
                    val a = 4.dp.toPx()
                    drawLine(c.warn, Offset(x - a, y(0.0) - a), Offset(x + a, y(0.0) + a), 2.dp.toPx())
                    drawLine(c.warn, Offset(x - a, y(0.0) + a), Offset(x + a, y(0.0) - a), 2.dp.toPx())
                }
            }
        }
        MoneyKey(
            listOf(c.labelSecondary to stringResource(R.string.vd_same_virtual), c.accent to stringResource(R.string.vd_same_real)) +
                if (missed > 0 && all) listOf(c.warn to stringResource(R.string.vd_same_unfilled)) else emptyList(),
        )
        if (missed > 0) VadeliSwitch(stringResource(R.string.vd_same_count), null, all) { all = it }
    }
}
