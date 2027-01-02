package dev.clavent.decision

import android.content.SharedPreferences
import dev.clavent.tools.screen.ChainScore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Counts the chain's touches on this phone. More wrong ones than the bar allows and it switches the chain off. */
class ChainLedger(
    private val prefs: SharedPreferences,
    private val off: () -> Unit,
) {
    private val _score = MutableStateFlow(ChainScore(prefs.getInt(TOUCHES, 0), prefs.getInt(WRONG, 0)))
    val score: StateFlow<ChainScore> = _score

    @Synchronized fun touched(right: Boolean) {
        val next = _score.value.plus(right)
        if (next.failed) off()
        // The next trial starts from zero, or its first touch would end it again.
        keep(if (next.failed) ChainScore() else next)
    }

    private fun keep(s: ChainScore) {
        _score.value = s
        prefs.edit().putInt(TOUCHES, s.touches).putInt(WRONG, s.wrong).apply()
    }

    private companion object {
        const val TOUCHES = "chainTouches"
        const val WRONG = "chainWrong"
    }
}
