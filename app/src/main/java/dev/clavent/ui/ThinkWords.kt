package dev.clavent.ui

import androidx.annotation.StringRes
import dev.clavent.R

/**
 * One thinking level in the user's words: [word] stands in the sentence [say], [way] is the choice, and [short] the
 * name in the chat's menu.
 */
internal class ThinkWord(
    @param:StringRes val say: Int,
    @param:StringRes val word: Int,
    @param:StringRes val way: Int,
    @param:StringRes val short: Int,
)

private val OWN = ThinkWord(R.string.model_say_effort_own, R.string.model_effort_own, R.string.model_think_own, R.string.chat_default)
private val OFF = ThinkWord(R.string.model_say_effort_mode, R.string.model_effort_off, R.string.model_think_off, R.string.effort_off)

private fun long(
    @StringRes word: Int,
    @StringRes way: Int,
    @StringRes short: Int,
) = ThinkWord(R.string.model_say_effort, word, way, short)

private val WORDS =
    mapOf(
        "" to OWN,
        "none" to OFF,
        "disabled" to OFF,
        "enabled" to ThinkWord(R.string.model_say_effort_mode, R.string.model_effort_on, R.string.model_think_on, R.string.effort_on),
        "adaptive" to ThinkWord(R.string.model_say_effort_mode, R.string.model_effort_adaptive, R.string.model_think_adaptive, R.string.effort_adaptive),
        "minimal" to long(R.string.model_effort_minimal, R.string.model_think_minimal, R.string.effort_minimal),
        "low" to long(R.string.model_effort_low, R.string.model_think_low, R.string.effort_low),
        "medium" to long(R.string.model_effort_medium, R.string.model_think_medium, R.string.effort_medium),
        "high" to long(R.string.model_effort_high, R.string.model_think_high, R.string.effort_high),
        "xhigh" to long(R.string.model_effort_xhigh, R.string.model_think_xhigh, R.string.effort_xhigh),
        "max" to long(R.string.model_effort_max, R.string.model_think_max, R.string.effort_max),
        "ultra" to long(R.string.model_effort_ultra, R.string.model_think_ultra, R.string.effort_ultra),
    )

/** The words for [effort], or null for a level the engine invented since. */
internal fun thinkWord(effort: String): ThinkWord? = WORDS[effort]
