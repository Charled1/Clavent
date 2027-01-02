package dev.clavent.ui.futures

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyText
import dev.clavent.budget.ui.dash
import dev.clavent.budget.ui.label
import dev.clavent.budget.ui.linePath
import dev.clavent.budget.ui.lineStroke
import dev.clavent.futures.FuturesSetting
import dev.clavent.futures.Luck
import dev.clavent.ui.settings.AskSheet
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpSlider
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.math.ceil
import kotlin.math.roundToInt

/** How a limit moves under the finger: from [low] to [high] in steps of [step]; a value beyond it stretches the way. */
internal enum class LossLimit(
    val setting: FuturesSetting,
    val question: Int,
    val low: Double,
    val high: Double,
    val step: Double,
) {
    DAILY(FuturesSetting.DAILY_LOSS, R.string.vd_ask_day, 1.0, 20.0, 0.5),
    TOTAL(FuturesSetting.DRAWDOWN, R.string.vd_ask_total, 5.0, 60.0, 1.0),
    RISK(FuturesSetting.R6, R.string.vd_ask_risk, 0.1, 10.0, 0.1),
    LEVERAGE(FuturesSetting.LEVERAGE_CEILING, R.string.vd_ask_leverage, 1.0, 50.0, 1.0),
}

/** One limit on what can be lost, alone (ADR-0103). The agent moves it by itself and so may the user; wider asks for the phone's lock. */
@Composable
internal fun LimitSheet(
    limit: LossLimit,
    view: OwnView,
    onDismiss: () -> Unit,
    onSave: (FuturesSetting, Double) -> Unit,
) = AskSheet(stringResource(limit.question), onDismiss) {
    LimitAsk(limit, view) {
        onDismiss()
        onSave(limit.setting, it)
    }
}

/** The number, what it means in the user's money, one slider and one button. */
@Composable
internal fun LimitAsk(
    limit: LossLimit,
    view: OwnView,
    work: CoroutineContext = Dispatchers.Default,
    onSave: (Double) -> Unit,
) {
    val context = LocalContext.current
    val cash = rememberCash()
    val raw = limit.setting.currentValue(view.rules, 0, 0, 0)
    val value = raw.toDouble()
    val now = (value / limit.step).roundToInt()
    var draft by remember(value) { mutableIntStateOf(now) }

    // Whole steps, so a value of the agent between two of them is shown as it is until the finger moves.
    val shown = if (draft == now) value else (draft * limit.step * 10).roundToInt() / 10.0
    Text(
        settingValueText(context, limit.setting, FuturesSetting.canonicalNumber(shown)),
        style = MaterialTheme.typography.displaySmall,
        color = if (draft == now) Cp.colors.labelPrimary else Cp.colors.accentText,
    )
    val equity = view.equity
    when (limit) {
        LossLimit.DAILY, LossLimit.RISK -> if (equity != null) MoneyText(stringResource(R.string.vd_ask_money, cash.usd(equity), cash.usd(equity * shown / 100)))
        LossLimit.LEVERAGE -> MoneyText(stringResource(R.string.vd_ask_leverage_text))
        LossLimit.TOTAL -> Recovery(shown, view.rules.r6RiskPct, view.peak, cash, work)
    }
    val question = stringResource(limit.question)
    Column(Modifier.padding(top = Space.sm).semantics { contentDescription = question }) {
        CpSlider(draft, minOf((limit.low / limit.step).roundToInt(), now)..maxOf((limit.high / limit.step).roundToInt(), now)) { draft = it }
    }
    val change = lastChangeFor(limit.setting, raw, view.changes)
    val who = whoLineText(change, context.resources.configuration.locales[0])
    MoneyNote(listOfNotNull(who, change?.let { ruleChangeReason(context, it) }).joinToString("\n"))
    MoneyNote(stringResource(R.string.vd_ask_wider))
    CpButton(stringResource(R.string.fut_limits_save), { onSave(shown) }, Modifier.fillMaxWidth().padding(top = Space.lg), enabled = draft != now)
}

/** A loss needs a bigger gain to come back from; the curve shows how much bigger at the limit under the finger. */
@Composable
private fun Recovery(
    limit: Double,
    risk: Double,
    peak: Double?,
    cash: Cash,
    work: CoroutineContext,
) {
    val c = Cp.colors
    val back = limit / (100 - limit) * 100
    val ruin by produceState<Double?>(null, limit, risk) { value = withContext(work) { Luck.ruin(risk, limit) } }
    MoneyText(peak?.let { stringResource(R.string.vd_fall_stops, cash.usd(it * (1 - limit / 100))) } ?: stringResource(R.string.vd_fall_stops_plain))
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelMedium.copy(color = c.labelTertiary)
    val strong = MaterialTheme.typography.labelLarge.copy(color = c.labelPrimary)
    val need = stringResource(R.string.vd_fall_back, cash.percent(back))
    val none = stringResource(R.string.vd_fall_none)
    val most = maxOf(FALL_SHOWN, ceil(limit / 10) * 10).coerceAtMost(90.0)
    val far = stringResource(R.string.vd_fall_at, cash.percent(most))
    Canvas(Modifier.fillMaxWidth().padding(top = Space.md).height(140.dp).clearAndSetSemantics { contentDescription = need }) {
        val floor = size.height - 22.dp.toPx()
        val top = 14.dp.toPx()
        val highest = most / (100 - most) * 100

        fun x(v: Double) = axis(v, most, size.width - 4.dp.toPx(), 4.dp.toPx())

        fun y(v: Double) = axis(v / (100 - v) * 100, highest, top, floor)

        fun curve(to: Double) = linePath((0..STEPS).map { i -> (to * i / STEPS).let { Offset(x(it), y(it)) } })
        drawLine(c.borderStrong, Offset(0f, floor), Offset(size.width, floor), 1.dp.toPx())
        drawPath(curve(most), c.borderStrong, style = lineStroke())
        drawPath(curve(limit), c.warn, style = lineStroke())
        drawLine(c.warn, Offset(x(limit), y(limit)), Offset(x(limit), floor), 1.dp.toPx(), pathEffect = dash(3f, 4f))
        drawCircle(c.bgLayer1, 7.dp.toPx(), Offset(x(limit), y(limit)))
        drawCircle(c.labelPrimary, 5.dp.toPx(), Offset(x(limit), y(limit)))
        // Left of the curve there is always room; after a short fall the words start at the edge, above the curve they end at.
        val words = measurer.measure(need, strong, maxLines = 1, softWrap = false).size
        if (x(limit) - 14.dp.toPx() >= words.width) {
            label(measurer, need, strong, Offset(x(limit) - 14.dp.toPx(), y(limit) - 6.dp.toPx()), 1f)
        } else {
            val end = maxOf(limit, words.width / size.width * most)
            label(measurer, need, strong, Offset(0f, y(end) - words.height / 2f - 10.dp.toPx()))
        }
        label(measurer, none, small, Offset(0f, size.height - 8.dp.toPx()))
        label(measurer, far, small, Offset(size.width, size.height - 8.dp.toPx()), 1f)
    }
    ruin?.let { MoneyNote(stringResource(R.string.vd_fall_luck, cash.chance(it))) }
}

private const val STEPS = 40
private const val FALL_SHOWN = 40.0
