package dev.clavent.ui.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.edit
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.notify.QuietHours
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.searchAnchor

/** The quiet hours as the settings show and change them; kept where [QuietHours] reads them. */
internal class QuietNights(
    private val prefs: SharedPreferences,
) {
    var value by mutableStateOf(read())
        private set

    fun set(night: QuietNight) {
        prefs.edit {
            putBoolean(QuietHours.KEY_ENABLED, night.on)
            putString(QuietHours.KEY_FROM, night.from)
            putString(QuietHours.KEY_TO, night.to)
        }
        value = night
    }

    private fun read(): QuietNight {
        val from = prefs.getString(QuietHours.KEY_FROM, null)
        val to = prefs.getString(QuietHours.KEY_TO, null)
        val stored = if (prefs.contains(QuietHours.KEY_ENABLED)) prefs.getBoolean(QuietHours.KEY_ENABLED, false) else null
        return QuietNight(QuietHours.enabled(stored, from, to), quietTimeOrDefault(from, DEFAULT_FROM), quietTimeOrDefault(to, DEFAULT_TO))
    }
}

/** Read again on every [resumed]. */
@Composable
internal fun rememberQuietNight(resumed: Int): QuietNights {
    val context = LocalContext.current
    return remember(resumed) { QuietNights(context.getSharedPreferences(QuietHours.PREFS, Context.MODE_PRIVATE)) }
}

/** The quiet hours' own choice, open under the words that name them: when they start and end, or none at all. */
@Composable
internal fun QuietHoursChoice(nights: QuietNights) {
    val night = nights.value
    val change = stringResource(R.string.home_change)
    // Which end is being picked: true = start, false = end, null = none.
    var picking by remember { mutableStateOf<Boolean?>(null) }
    Column(Modifier.padding(bottom = Space.md).searchAnchor(stringResource(R.string.quiet_hours))) {
        if (night.on) {
            MoneyLine(stringResource(R.string.quiet_from), amount = night.from, action = change, onAction = { picking = true }, last = true)
            MoneyLine(stringResource(R.string.quiet_to), amount = night.to, action = change, onAction = { picking = false }, last = true)
            MoneyGo(stringResource(R.string.home_quiet_off), Modifier) { nights.set(night.copy(on = false)) }
        } else {
            MoneyGo(stringResource(R.string.home_quiet_on, night.from, night.to), Modifier) { nights.set(night.copy(on = true)) }
        }
        MoneyNote(stringResource(R.string.notify_quiet_scope))
        MoneyNote(
            stringResource(R.string.notify_quiet_approvals),
            Modifier.searchAnchor(stringResource(R.string.notify_quiet_approvals)),
        )
    }
    picking?.let { start ->
        StitchTimeDialog(
            if (start) night.from else night.to,
            if (start) DEFAULT_FROM else DEFAULT_TO,
            onDismiss = { picking = null },
        ) { time ->
            nights.set(if (start) night.copy(from = time) else night.copy(to = time))
            picking = null
        }
    }
}

/** The quiet hours as one sentence: the span, or that there is none; its word opens [QuietHoursChoice]. */
@Composable
internal fun quietSaid(
    night: QuietNight,
    onWord: () -> Unit,
): Said =
    if (night.on) {
        said(stringResource(R.string.home_say_quiet), stringResource(R.string.home_word_quiet, night.from, night.to), onWord)
    } else {
        said(stringResource(R.string.home_say_loud), stringResource(R.string.home_word_loud), onWord)
    }
