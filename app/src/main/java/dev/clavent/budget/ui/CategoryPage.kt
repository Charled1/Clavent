package dev.clavent.budget.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.assistant.SuggestionRules
import dev.clavent.budget.Money
import dev.clavent.country.Home
import dev.clavent.money.CategoryStory
import dev.clavent.money.MoneyView
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpSlider
import dev.clavent.ui.theme.Space

/** One category of this stretch: is it more than usual, on which days, on what, and what a limit would do. */
@Composable
internal fun CategoryPage(
    name: String,
    title: String,
    view: MoneyView,
    look: MoneyLook,
    act: MoneyActions,
    onBack: () -> Unit,
) {
    val story = remember(view, name) { CategoryStory.of(view.entries, name, view.cycle, view.today) }
    val current = view.categories.firstOrNull { SuggestionRules.fold(it.name) == SuggestionRules.fold(name) }?.limit
    val daysLeft = view.cycle.daysLeft(view.today)
    val step = stepOf((maxOf(story.spent, story.usual ?: 0) / MoneyLook.LIRA).toInt())
    val spent = (story.spent / MoneyLook.LIRA).toInt()
    // The slider starts where the money already is: a limit below it would be broken the moment it is set.
    val from = ((spent + step - 1) / step * step).coerceAtLeast(step)
    val usual = (story.spent + story.perDay * daysLeft) / MoneyLook.LIRA
    val to = from + ((maxOf(usual.toInt(), (current ?: 0L).toInt() / 100, from) * 3 / 2 - from) / step).coerceAtLeast(10) * step
    var chosen by rememberSaveable(name) { mutableStateOf<Int?>(null) }
    val limit = (chosen ?: current?.let { (it / MoneyLook.LIRA).toInt() } ?: ((usual.toInt() * 9 / 10 - from) / step * step + from)).coerceIn(from, to)
    MoneyPage(title, onBack) {
        MoneyHeadline(head(story, look))
        MoneyText(where(story, look))
        CategoryChart(story, view.cycle.start, view.cycle.next, limit * MoneyLook.LIRA, look)
        MoneySection(stringResource(R.string.money_limit_title)) {
            MoneyChoice(stringResource(R.string.money_limit_most), look.lira(limit * MoneyLook.LIRA))
            CpSlider(limit, from..to, step) { chosen = it }
            val (perDay, extra) = story.limited(limit * MoneyLook.LIRA, daysLeft)
            MoneyText(
                stringResource(R.string.money_limit_day, look.about(perDay)) + " " +
                    if (extra > MoneyLook.LIRA * 10) stringResource(R.string.money_limit_extra, look.about(extra)) else stringResource(R.string.money_limit_loose),
            )
            Row(Modifier.padding(top = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                CpButton(
                    stringResource(R.string.money_limit_set, look.lira(limit * MoneyLook.LIRA)),
                    { act.limit(name, limit * MoneyLook.LIRA) },
                    enabled = current != limit * MoneyLook.LIRA,
                )
                if (current != null) CpButton(stringResource(R.string.money_limit_drop), { act.limit(name, null) }, primary = false)
            }
        }
        if (story.weekdays.any { it > 0 }) {
            MoneySection(stringResource(R.string.money_weekdays_title), stringResource(R.string.money_weekdays_text)) { WeekdayBars(story.weekdays, story.peak, look) }
        }
        if (story.top.isNotEmpty()) {
            MoneySection(stringResource(R.string.money_top_title)) {
                story.top.forEachIndexed { i, t ->
                    MoneyLine(
                        t.name.ifBlank { stringResource(R.string.money_top_blank) },
                        pluralStringResource(R.plurals.money_times, t.times, t.times),
                        look.lira(t.total),
                        last = i == story.top.lastIndex,
                    )
                }
            }
        }
    }
}

@Composable
private fun head(
    story: CategoryStory,
    look: MoneyLook,
): String {
    val usual = story.usual ?: return stringResource(R.string.money_cat_head, look.lira(story.spent))
    val gap = story.spent - usual
    return when {
        gap > NOTICE -> stringResource(R.string.money_cat_head_more, look.lira(story.spent), look.lira(gap))
        gap < -NOTICE -> stringResource(R.string.money_cat_head_less, look.lira(story.spent), look.lira(-gap))
        else -> stringResource(R.string.money_cat_head_usual, look.lira(story.spent))
    }
}

/** Below ten lira a difference is not worth a headline. */
private val NOTICE: Long get() = (Home.now.pocket / 5) * Money.one

@Composable
private fun where(
    story: CategoryStory,
    look: MoneyLook,
): String {
    val peak = story.peak ?: return stringResource(R.string.money_cat_flat, look.about(story.perDay))
    return stringResource(R.string.money_cat_peak, look.inText(peak), look.about(story.weekdays[peak.ordinal]), look.about(story.perDay))
}
