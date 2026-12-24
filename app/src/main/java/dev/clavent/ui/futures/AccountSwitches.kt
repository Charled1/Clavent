package dev.clavent.ui.futures

import android.content.Context
import androidx.activity.ComponentActivity
import dev.clavent.R
import dev.clavent.futures.BinanceFutures
import dev.clavent.futures.FuturesEnv
import dev.clavent.futures.FuturesSetting
import dev.clavent.futures.FuturesSettings
import dev.clavent.futures.KeyCheck
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The switches only the user has, each behind the phone's own lock; Settings and the Vadeli page share them. */

/** Lets the app open real trades by itself on the account in use now. Turning it off needs nothing. */
internal suspend fun turnOnAutoEntry(
    activity: ComponentActivity,
    settings: FuturesSettings,
    client: BinanceFutures,
) {
    val (id, demo) = withContext(Dispatchers.IO) { client.withSnapshot { scoped, current -> current to scoped.isTestnet } }
    val detail = activity.getString(if (demo) R.string.futures_auto_demo else R.string.futures_auto_real)
    if (!ConfirmGate.confirm(activity, activity.getString(R.string.futures_auto_entry), detail)) return
    withContext(Dispatchers.IO) {
        client.withSnapshot { _, current -> if (id == current) settings.setAutoEntry(id, confirmed = true) }
    }
}

/** Leaves the practice account for the real one; null when it is done, otherwise why it was not. */
internal suspend fun switchToReal(
    context: Context,
    activity: ComponentActivity?,
    settings: FuturesSettings,
    client: BinanceFutures,
): String? {
    // Every way this can stop says why (it used to stay silently on Demo).
    val failure =
        if (activity == null) {
            ConfirmGate.NO_ACTIVITY
        } else {
            ConfirmGate.confirmCode(activity, context.getString(R.string.futures_confirm_real))
        }
    if (failure != null) {
        val text = confirmFailureText(failure)
        return if (text == R.string.futures_confirm_failed) context.getString(text, failure) else context.getString(text)
    }
    val key =
        settings.credentials(FuturesEnv.REAL)
            ?: return context.getString(R.string.futures_real_key_blocked, context.getString(R.string.futures_key_status_none))
    // The pre-check uses the REAL key, whichever environment is active now.
    val status = withContext(Dispatchers.IO) { runCatching { client.keyStatus(REAL_URL, key) }.getOrNull() }
    if (status?.check != KeyCheck.Ok) {
        val why = context.getString(status?.let(::keyCheckText) ?: R.string.futures_key_check_failed)
        return context.getString(R.string.futures_real_key_blocked, why)
    }
    settings.setUseTestnet(false, true)
    return null
}

/** Saves one of the limits on what can be lost: tighter at once, wider only after the phone's own lock. */
internal suspend fun saveLossLimit(
    context: Context,
    activity: ComponentActivity?,
    settings: FuturesSettings,
    setting: FuturesSetting,
    value: Double,
) {
    val wider = value > settings.currentSettingValue(setting).toDouble()
    val title = context.getString(R.string.futures_confirm_threshold)
    if (wider && (activity == null || !ConfirmGate.confirm(activity, title))) return
    withContext(Dispatchers.IO) {
        val key = setting.ruleKey
        if (key != null) settings.setThreshold(key, value, wider) else settings.setLossRule(setting, value, wider)
    }
}
