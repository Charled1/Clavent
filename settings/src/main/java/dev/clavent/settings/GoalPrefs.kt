package dev.clavent.settings

import android.content.SharedPreferences
import dev.clavent.goals.FreeKind
import dev.clavent.goals.TurnLimits
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Settings, Hedefler (ADR-0106). Read at every use, so a change counts at once. PolicyEngine and Hardline stand above all of it. */
class GoalPrefs(private val prefs: SharedPreferences) {
    private val _menu = MutableStateFlow(prefs.getBoolean(MENU, true))

    /** Hedefler has its own row in the menu; otherwise it is opened from Proaktif. */
    val menu: StateFlow<Boolean> = _menu

    fun setMenu(on: Boolean) {
        _menu.value = on
        prefs.edit().putBoolean(MENU, on).apply()
    }

    private val _free =
        MutableStateFlow(prefs.getStringSet(FREE, null)?.mapNotNull(FreeKind::byKey)?.toSet() ?: FreeKind.entries.toSet())

    /** What goals may do without asking. Sending, paying and deleting are no part of it and cannot be switched on. */
    val free: StateFlow<Set<FreeKind>> = _free

    fun setFree(
        kind: FreeKind,
        on: Boolean,
    ) {
        _free.value = if (on) _free.value + kind else _free.value - kind
        prefs.edit().putStringSet(FREE, _free.value.map { it.key }.toSet()).apply()
    }

    private val _perDay = MutableStateFlow(prefs.getInt(DAY, TurnLimits.PER_DAY).coerceIn(TurnLimits.DAY_RANGE))

    /** Work turns a day for all goals together; 0 stops them working by themselves. */
    val perDay: StateFlow<Int> = _perDay

    fun setPerDay(n: Int) {
        _perDay.value = n.coerceIn(TurnLimits.DAY_RANGE)
        prefs.edit().putInt(DAY, _perDay.value).apply()
    }

    private val _perGoal = MutableStateFlow(prefs.getInt(GOAL, TurnLimits.PER_GOAL).coerceIn(TurnLimits.GOAL_RANGE))
    val perGoal: StateFlow<Int> = _perGoal

    fun setPerGoal(n: Int) {
        _perGoal.value = n.coerceIn(TurnLimits.GOAL_RANGE)
        prefs.edit().putInt(GOAL, _perGoal.value).apply()
    }

    val limits: TurnLimits get() = TurnLimits(_perDay.value, _perGoal.value)

    private val _askUnderFull = MutableStateFlow(prefs.getBoolean(ASK, true))

    /** A goal's questions still come while full approval is on. When off, the goal goes the way that needs no answer. */
    val askUnderFull: StateFlow<Boolean> = _askUnderFull

    fun setAskUnderFull(on: Boolean) {
        _askUnderFull.value = on
        prefs.edit().putBoolean(ASK, on).apply()
    }

    private val _healthNumbers = MutableStateFlow(prefs.getBoolean(HEALTH, false))

    /** The model gets the count of a health goal; otherwise only "on track" or "behind". */
    val healthNumbers: StateFlow<Boolean> = _healthNumbers

    fun setHealthNumbers(on: Boolean) {
        _healthNumbers.value = on
        prefs.edit().putBoolean(HEALTH, on).apply()
    }

    private companion object {
        const val MENU = "goalsMenu"
        const val FREE = "goalsFree"
        const val HEALTH = "goalsHealthNumbers"
        const val DAY = "goalsPerDay"
        const val GOAL = "goalsPerGoal"
        const val ASK = "goalsAskUnderFull"
    }
}
