package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.goals.FreeKind
import dev.clavent.goals.TurnLimits
import dev.clavent.settings.GoalPrefs
import dev.clavent.ui.theme.LocalSettingsFocus

/** Settings, Hedefler: what the user decided about goals (2026-12-23) can be changed here and counts at once. */
@Composable
internal fun GoalSettingsPage(app: ClaventApp) = GoalSettingsRows(app.settings.goals)

private enum class GoalWord { DAY, GOAL }

/** How often the goals may work in one sentence, what they may do without asking, and the rest as switches. */
@Composable
internal fun GoalSettingsRows(set: GoalPrefs) {
    val menu by set.menu.collectAsState()
    val free by set.free.collectAsState()
    val numbers by set.healthNumbers.collectAsState()
    val perDay by set.perDay.collectAsState()
    val perGoal by set.perGoal.collectAsState()
    val ask by set.askUnderFull.collectAsState()
    Column {
        GoalTurns(perDay, perGoal, set::setPerDay, set::setPerGoal)
        PlainSection(stringResource(R.string.goals_set_free), stringResource(R.string.goals_set_free_note)) {
            FreeKind.entries.forEach { kind ->
                PlainSwitch(
                    stringResource(TITLES.getValue(kind)),
                    stringResource(TEXTS.getValue(kind)),
                    kind in free,
                    last = kind == FreeKind.entries.last(),
                ) { set.setFree(kind, it) }
            }
        }
        PlainSection(stringResource(R.string.goals_set_rest)) {
            PlainSwitch(stringResource(R.string.goals_set_ask), stringResource(R.string.goals_set_ask_text), ask, onChange = set::setAskUnderFull)
            PlainSwitch(stringResource(R.string.goals_set_health), stringResource(R.string.goals_set_health_text), numbers, onChange = set::setHealthNumbers)
            PlainSwitch(stringResource(R.string.goals_set_menu), stringResource(R.string.goals_set_menu_text), menu, last = true, onChange = set::setMenu)
        }
    }
}

/** How many times a day the goals may work, in all and for one goal; each number opens its slider right below. */
@Composable
private fun GoalTurns(
    perDay: Int,
    perGoal: Int,
    onDay: (Int) -> Unit,
    onGoal: (Int) -> Unit,
) {
    val dayTitle = stringResource(R.string.goals_set_day)
    val goalTitle = stringResource(R.string.goals_set_goal)
    val sought = LocalSettingsFocus.current
    var open by remember {
        mutableStateOf(
            when (sought) {
                dayTitle -> GoalWord.DAY
                goalTitle -> GoalWord.GOAL
                else -> null
            },
        )
    }

    fun toggle(word: GoalWord) {
        open = if (open == word) null else word
    }
    val day =
        if (perDay == 0) {
            said(stringResource(R.string.goals_said_none), stringResource(R.string.goals_word_none)) { toggle(GoalWord.DAY) }
        } else {
            said(stringResource(R.string.goals_said_day), pluralStringResource(R.plurals.goals_times, perDay, perDay)) { toggle(GoalWord.DAY) }
        }
    val goal = said(stringResource(R.string.goals_said_goal), pluralStringResource(R.plurals.goals_times, perGoal, perGoal)) { toggle(GoalWord.GOAL) }
    PageSaid(if (perDay == 0) listOf(day) else listOf(day, goal))
    if (open == GoalWord.DAY) {
        PlainSlider(
            dayTitle,
            perDay,
            TurnLimits.DAY_RANGE,
            detail = stringResource(if (perDay == 0) R.string.goals_set_day_none else R.string.goals_set_day_text),
            last = true,
            onValue = onDay,
        )
    }
    // With no turns at all the sentence has no place for the second number, so its slider stands by the first.
    if (open == GoalWord.GOAL || (perDay == 0 && open != null)) {
        PlainSlider(goalTitle, perGoal, TurnLimits.GOAL_RANGE, detail = stringResource(R.string.goals_set_goal_text), last = true, onValue = onGoal)
    }
}

private val TITLES =
    mapOf(
        FreeKind.READ to R.string.goals_set_read,
        FreeKind.REMIND to R.string.goals_set_remind,
        FreeKind.CALENDAR to R.string.goals_set_calendar,
        FreeKind.DRAFT to R.string.goals_set_draft,
    )

private val TEXTS =
    mapOf(
        FreeKind.READ to R.string.goals_set_read_text,
        FreeKind.REMIND to R.string.goals_set_remind_text,
        FreeKind.CALENDAR to R.string.goals_set_calendar_text,
        FreeKind.DRAFT to R.string.goals_set_draft_text,
    )
