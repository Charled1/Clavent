package dev.clavent.bubble

import android.app.KeyguardManager
import android.content.Context
import dev.clavent.ClaventApp
import dev.clavent.policy.ScreenCounters

/**
 * A7: whether a bubble look/do must refuse as locked-unverified. The preview reads the screen
 * directly (no PolicyEngine call in between), so the keyguard state and the owner gate
 * (ADR-0053: an armed lock-screen session waits for the owner) both count. The saved-PIN unlock
 * of ADR-0042 is untouched: it still serves live agent turns through PolicyEngine.
 */
fun lockedUnverifiedForScreenLook(context: Context): Boolean {
    val keyguardLocked = context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
    val ownerGateRefuses =
        (context.applicationContext as? ClaventApp)?.ownerGate?.needsOwner("screen_read") == true
    return screenLookLocked(keyguardLocked, ownerGateRefuses)
}

/**
 * A8: whether the agent currently occupies the background display. Read-only looks still work (they
 * read the user's display and say so); a "Bunu yap" write turn refuses while the lease is held.
 */
fun backgroundWorkRunningNow(context: Context): Boolean {
    val app = context.applicationContext as? ClaventApp ?: return false
    val agent = runCatching { app.agentScreen }.getOrNull() ?: return false
    return app.screenWorkActive.value && bubbleBackgroundWorkRunning(agent.occupied.value, agent.displayId.value)
}

/** A9: attaches the persisted counter store (idempotent; the first attach wins). */
fun attachScreenCounters(context: Context) {
    ScreenCounters.attach(context.filesDir)
}

/** A9: the on-device audit sink for bubble look/do decisions; a no-op until the app is wired. */
fun screenAuditSink(context: Context): (String) -> Unit {
    val audit = runCatching { (context.applicationContext as? ClaventApp)?.audit }.getOrNull()
    return { line -> runCatching { audit?.write(line) } }
}
