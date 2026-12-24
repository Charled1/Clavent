package dev.clavent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLook
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.ui.settings.LocalOpenSettingsPage
import dev.clavent.ui.settings.SettingsPage
import dev.clavent.ui.settings.compactCount
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import dev.clavent.usage.ModelUse
import dev.clavent.usage.UsageStore
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One day of the drawing; a day without use is there too, so the row is always two whole weeks. */
internal data class UsageDayUi(
    val date: LocalDate,
    val turns: Int,
    val tokens: Long,
)

/** What the usage page says: the days the store keeps, oldest first, the last one today; and who used them. */
internal data class UsagePageUi(
    val days: List<UsageDayUi>,
    val models: List<ModelUse>,
)

/** The usage page over the real store, read off the main thread. */
@Composable
internal fun UsageRoute(
    app: ClaventApp,
    resumed: Int,
) {
    val open = LocalOpenSettingsPage.current
    val ui by produceState<UsagePageUi?>(null, resumed) {
        value =
            withContext(Dispatchers.IO) {
                UsagePageUi(
                    app.usage.lastDays(UsageStore.KEEP_DAYS).map { (day, use) -> UsageDayUi(day, use.first, use.second) },
                    app.usage.models(UsageStore.KEEP_DAYS),
                )
            }
    }
    ui?.let { UsagePage(it) { open(SettingsPage.MODELS) } }
}

/** Usage: what today cost, the last two weeks as fourteen days one can touch, and which model it went to. */
@Composable
internal fun UsagePage(
    ui: UsagePageUi,
    onModels: () -> Unit,
) {
    val today = ui.days.lastOrNull()?.tokens ?: 0
    val turns = ui.days.sumOf { it.turns }
    val used = ui.days.filter { it.turns > 0 }
    Column {
        MoneyHeadline(
            when {
                turns == 0 -> stringResource(R.string.usage_say_never)
                today == 0L -> stringResource(R.string.usage_say_none_today)
                else -> stringResource(R.string.usage_say_today, compactCount(today))
            },
        )
        if (turns == 0) {
            MoneyText(stringResource(R.string.usage_never_text))
        } else {
            val total = ui.days.sumOf { it.tokens }
            val window = pluralStringResource(R.plurals.usage_window, turns, turns, compactCount(total))
            val usual = if (used.size >= USUAL_DAYS) stringResource(R.string.usage_usual, compactCount(total / used.size)) else null
            MoneyText(listOfNotNull(window, usual).joinToString(" "))
            TwoWeeks(ui.days)
            WhichModel(ui.models)
        }
        MoneySection(stringResource(R.string.usage_limits), stringResource(R.string.usage_limits_text)) {
            MoneyGo(stringResource(R.string.usage_limits_go), Modifier, onClick = onModels)
        }
        MoneyNote(stringResource(R.string.usage_note), Modifier.padding(bottom = Space.md))
    }
}

/** Fourteen thin days, today in iris. Until one is touched, the words above are about the busiest. */
@Composable
private fun TwoWeeks(days: List<UsageDayUi>) {
    val c = Cp.colors
    val look = remember { MoneyLook(hidden = false) }
    val most = days.maxOf { it.tokens }.coerceAtLeast(1)
    val busiest = days.indexOfLast { it.tokens == most }
    var touched by rememberSaveable { mutableStateOf<Int?>(null) }
    val chosen = touched ?: busiest
    Column(Modifier.fillMaxWidth().padding(top = Space.xl)) {
        days.getOrNull(chosen)?.let {
            val said = daySaid(it, look)
            Text(
                if (touched == null) stringResource(R.string.usage_busiest, said) else said,
                Modifier.padding(bottom = Space.md),
                style = MaterialTheme.typography.bodyMedium,
                color = c.labelSecondary,
            )
        }
        Row(Modifier.fillMaxWidth().height(CHART), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
            days.forEachIndexed { i, day ->
                val said = daySaid(day, look)
                Box(
                    Modifier.weight(1f).fillMaxHeight()
                        .selectable(i == chosen, remember { MutableInteractionSource() }, indication = null, role = Role.Button) { touched = i }
                        .semantics { contentDescription = said },
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    val color =
                        when {
                            i == days.lastIndex -> c.accent
                            i == chosen -> c.labelSecondary
                            else -> c.borderStrong
                        }
                    val tall = if (day.tokens == 0L) NOTHING else (CHART * (day.tokens.toFloat() / most)).coerceAtLeast(LEAST)
                    Box(Modifier.fillMaxWidth().height(tall).clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)).background(color))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = Space.xs), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(look.day(days.first().date), style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
            Text(stringResource(R.string.usage_today), style = MaterialTheme.typography.bodySmall, color = c.accentText)
        }
    }
}

@Composable
private fun daySaid(
    day: UsageDayUi,
    look: MoneyLook,
): String =
    if (day.turns == 0) {
        stringResource(R.string.usage_day_none, look.weekday(day.date))
    } else {
        pluralStringResource(R.plurals.usage_day, day.turns, day.turns, look.weekday(day.date), compactCount(day.tokens))
    }

/** The same two weeks by model, all on one scale. */
@Composable
private fun WhichModel(models: List<ModelUse>) {
    if (models.isEmpty()) return
    val c = Cp.colors
    val most = models.maxOf { it.tokens }.coerceAtLeast(1)
    MoneySection(stringResource(R.string.usage_models)) {
        models.take(MODELS_SHOWN).forEach { use ->
            Column(Modifier.fillMaxWidth().padding(top = Space.md).semantics(mergeDescendants = true) {}) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.md), verticalAlignment = Alignment.CenterVertically) {
                    Text(use.model, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(pluralStringResource(R.plurals.turns, use.turns, use.turns), style = MaterialTheme.typography.bodySmall, color = c.labelTertiary, maxLines = 1)
                }
                Row(Modifier.fillMaxWidth().padding(top = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        val share = (use.tokens.toFloat() / most).coerceIn(LEAST_SHARE, 1f)
                        Box(Modifier.fillMaxWidth(share).height(12.dp).clip(RoundedCornerShape(3.dp)).background(c.accent))
                    }
                    Text(
                        compactCount(use.tokens),
                        Modifier.widthIn(min = 52.dp).padding(start = Space.sm),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.labelSecondary,
                        textAlign = TextAlign.End,
                        maxLines = 1,
                    )
                }
            }
        }
        val rest = models.drop(MODELS_SHOWN)
        if (rest.isNotEmpty()) MoneyNote(pluralStringResource(R.plurals.usage_other_models, rest.size, rest.size, compactCount(rest.sumOf { it.tokens })))
    }
}

/** Fewer days than this say nothing about what is usual. */
private const val USUAL_DAYS = 3
private const val MODELS_SHOWN = 6
private const val LEAST_SHARE = 0.01f
private val CHART = 120.dp
private val LEAST = 4.dp
private val NOTHING = 2.dp
