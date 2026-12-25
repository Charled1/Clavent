package dev.clavent.budget.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.Kind
import dev.clavent.budget.Money
import dev.clavent.money.Decision
import dev.clavent.money.Decisions
import dev.clavent.money.LifeMonth
import dev.clavent.money.MoneyView
import dev.clavent.money.Way
import dev.clavent.money.WayView
import dev.clavent.money.life
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.math.roundToLong

/** What the user chose on the decision page. */
internal class Chosen(
    val name: String,
    val price: Long,
    val way: Way,
    val instalments: Int,
    val each: Long,
    val on: LocalDate?,
)

/** One big purchase three ways; the page computes, the user chooses. */
@Composable
internal fun DecisionPage(
    view: MoneyView,
    look: MoneyLook,
    onChoose: (Chosen) -> Unit,
    onBack: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var typed by rememberSaveable { mutableStateOf("") }
    var parts by rememberSaveable { mutableStateOf(6) }
    var each by rememberSaveable { mutableStateOf("") }
    var picked by rememberSaveable { mutableStateOf<Way?>(null) }
    val sum = Money.parse(typed)?.takeIf { it > 0 }
    // Without a monthly price the instalments cost what the thing costs.
    val month = Money.parse(each)?.takeIf { it > 0 } ?: sum?.let { it / parts }
    val life = remember(view) { view.life() }
    val asked = if (sum == null || month == null) null else Triple(sum, parts, month)
    val decision by produceState<Decision?>(null, life, asked) {
        if (asked == null) {
            value = null
            return@produceState
        }
        // Three ways of four hundred runs: wait until the typing stops.
        delay(SETTLE_MS)
        value = withContext(Dispatchers.Default) { Decisions.of(asked.first, asked.second, asked.third * asked.second, life, view.today) }
    }
    MoneyPage(name.trim().ifEmpty { stringResource(R.string.money_big_title) }, onBack) {
        val d = decision.takeIf { asked != null }
        val way = d?.let { all -> all.ways.firstOrNull { it.way == picked } ?: all.best ?: all.ways.minBy { it.risk } }
        if (d == null || way == null) {
            MoneyHeadline(stringResource(R.string.money_big_ask))
            MoneyText(stringResource(if (view.habit == null) R.string.money_big_learning else R.string.money_big_hint))
        } else {
            DecisionResult(d, way, parts, look) { picked = it }
        }
        Ask(name, { name = it }, typed, { typed = it }, parts, { parts = it }, each, { each = it })
        if (d != null && way != null && !(way.way == Way.WAIT && way.on == null)) {
            CpButton(
                stringResource(
                    when (way.way) {
                        Way.CASH -> R.string.money_way_cash_do
                        Way.INSTALMENTS -> R.string.money_way_parts_do
                        Way.WAIT -> R.string.money_way_wait_do
                    },
                ),
                { onChoose(Chosen(name.trim(), d.price, way.way, parts, way.perMonth, way.on)) },
                Modifier.padding(top = Space.lg),
            )
        }
        Counted(life, view, look)
    }
}

private const val SETTLE_MS = 300L

/** The answer: what this way does to the user, the three lines, and the three ways to pick from. */
@Composable
internal fun DecisionResult(
    d: Decision,
    way: WayView,
    parts: Int,
    look: MoneyLook,
    onPick: (Way) -> Unit,
) {
    MoneyHeadline(verdict(way, parts))
    MoneyText(reason(way, d, look))
    Ways(d, way, parts, look, onPick)
}

@Composable
private fun Ask(
    name: String,
    onName: (String) -> Unit,
    price: String,
    onPrice: (String) -> Unit,
    parts: Int,
    onParts: (Int) -> Unit,
    each: String,
    onEach: (String) -> Unit,
) {
    val digits = KeyboardOptions(keyboardType = KeyboardType.Decimal)
    Column(Modifier.fillMaxWidth().padding(top = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        OutlinedTextField(name, onName, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.money_big_name)) }, singleLine = true)
        OutlinedTextField(
            price,
            { onPrice(Money.quickInputFilter(it)) },
            Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.money_big_price)) },
            singleLine = true,
            keyboardOptions = digits,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            listOf(3, 6, 9, 12).forEach { n -> CpFilterChip(parts == n, { onParts(n) }, stringResource(R.string.money_big_parts, n)) }
        }
        OutlinedTextField(each, { onEach(Money.quickInputFilter(it)) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.money_big_each)) }, singleLine = true, keyboardOptions = digits)
    }
}

@Composable
private fun verdict(
    way: WayView,
    parts: Int,
): String =
    when (way.way) {
        Way.CASH -> if (way.risk > Decision.SAFE) stringResource(R.string.money_way_cash_bad) else stringResource(R.string.money_way_cash_good)
        Way.INSTALMENTS -> stringResource(if (way.risk > Decision.SAFE) R.string.money_way_parts_bad else R.string.money_way_parts_good, parts)
        Way.WAIT -> stringResource(if (way.on == null) R.string.money_way_wait_never else R.string.money_way_wait_good)
    }

@Composable
private fun reason(
    way: WayView,
    d: Decision,
    look: MoneyLook,
): String {
    val low = way.points.minByOrNull { it.low }
    val tight = low?.let { stringResource(R.string.money_decision_tight, look.day(it.day), look.about(it.low), look.about(it.high)) }
    val more = (way.total - d.price).takeIf { it > 0 }?.let { stringResource(R.string.money_way_more, look.lira(it)) }
    val on = way.on?.takeIf { way.way == Way.WAIT }?.let { stringResource(R.string.money_way_wait_on, look.day(it)) }
    return listOfNotNull(on, more, tight).joinToString(" ")
}

@Composable
private fun Ways(
    d: Decision,
    chosen: WayView,
    parts: Int,
    look: MoneyLook,
    onPick: (Way) -> Unit,
) {
    val c = Cp.colors
    val colors: List<Color> = listOf(c.warn, c.accentText, c.success)
    DecisionChart(d, chosen, colors, look)
    Column(Modifier.fillMaxWidth().padding(top = Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        d.ways.forEachIndexed { i, w ->
            val on = w.way == chosen.way
            val (title, detail) =
                when (w.way) {
                    Way.CASH -> stringResource(R.string.money_way_cash) to look.lira(w.total)
                    Way.INSTALMENTS -> stringResource(R.string.money_way_parts, parts) to stringResource(R.string.money_way_parts_sum, look.lira(w.perMonth), look.lira(w.total))
                    Way.WAIT -> stringResource(R.string.money_way_wait) to (w.on?.let { look.day(it) } ?: stringResource(R.string.money_way_wait_never))
                }
            Row(
                Modifier.fillMaxWidth().clip(Radius.lg).background(if (on) c.bgLayer2 else Color.Transparent)
                    .border(if (on) 2.dp else 1.dp, if (on) c.accent else c.border, Radius.lg)
                    .selectable(on, role = Role.RadioButton) { onPick(w.way) }.heightIn(min = 64.dp).padding(horizontal = Space.lg, vertical = Space.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.md),
            ) {
                Box(Modifier.width(18.dp).height(3.dp).clip(Radius.sm).background(colors[i]))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(stringResource(R.string.money_percent, w.risk), style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
                    Text(stringResource(R.string.money_risk_word), style = MaterialTheme.typography.bodySmall, color = c.labelTertiary, textAlign = TextAlign.End)
                }
            }
        }
    }
}

/** The numbers the three lines stand on, so a wrong one can be seen. */
@Composable
private fun Counted(
    life: LifeMonth,
    view: MoneyView,
    look: MoneyLook,
) {
    val bills = life.recurring.filter { it.active && it.kind == Kind.FIXED }.sumOf { it.amount } + (life.card?.second ?: 0)
    MoneySection(stringResource(R.string.money_counted_title)) {
        MoneyLine(
            stringResource(R.string.money_counted_pay),
            when {
                view.cycle.payday == null -> null
                life.payday > 0 -> stringResource(R.string.money_counted_pay_day, life.payday)
                life.payday == -1 -> stringResource(R.string.money_counted_pay_last)
                else -> stringResource(R.string.money_counted_pay_end, -life.payday)
            },
            look.lira(life.salary),
        )
        MoneyLine(stringResource(R.string.money_counted_bills), amount = look.lira(bills))
        MoneyLine(stringResource(R.string.money_counted_days), stringResource(R.string.money_counted_days_text), view.habit?.let { look.about((it * MONTH_DAYS).roundToLong()) } ?: "")
        MoneyLine(stringResource(R.string.money_counted_saving), amount = look.lira(life.saving), last = true)
    }
}

private const val MONTH_DAYS = 30.4
