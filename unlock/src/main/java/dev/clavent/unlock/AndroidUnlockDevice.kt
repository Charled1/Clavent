package dev.clavent.unlock

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import dev.clavent.shizuku.ShizukuShell
import dev.clavent.shizuku.ShizukuState
import dev.clavent.tools.screen.UiNode
import kotlinx.coroutines.delay

/** The phone side of [ScreenUnlocker] (ADR-0042): system API first, then Shizuku, then accessibility. Logs nothing. */
class AndroidUnlockDevice(
    private val context: Context,
    // G2/A1 seam: the app adapts its accessibility service to UnlockAccessibility.
    private val a11y: () -> UnlockAccessibility?,
) : UnlockDevice {
    private val keyguard = context.getSystemService(KeyguardManager::class.java)

    @Volatile private var wake: PowerManager.WakeLock? = null

    /** What the last typing did, for [diagnostics]: no digits and no count. */
    @Volatile private var input = "none"

    @Volatile private var byGesture = false

    override fun isLocked() = keyguard.isKeyguardLocked

    override fun isSecure() = keyguard.isKeyguardSecure

    @Suppress("DEPRECATION") // SCREEN_BRIGHT + ACQUIRE_CAUSES_WAKEUP is the system way to turn the screen on from a service.
    override suspend fun wake() {
        input = "none"
        RelockWatcher.shared.agentAction()
        // A second wake() must not orphan the first lock (it would burn its full timeout): release it first.
        release()
        wake =
            context.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "clavent:unlock")
                .apply { acquire(WAKE_MS) }
        delay(SETTLE_MS)
    }

    override suspend fun awaitBouncer(timeoutMs: Long): Boolean {
        val service = a11y()
        // Without accessibility the PIN pad cannot be seen; `wm dismiss-keyguard` shows it on a secure lock, so go on.
        if (service == null) return shizukuReady().also { delay(SETTLE_MS) }
        return poll(timeoutMs) { padVisible(service) }
    }

    private fun padVisible(service: UnlockAccessibility): Boolean {
        val nodes = service.keyguardNodes().map { it.first }
        return PinPadPlan.plan(nodes, "0123456789") != PinPadAction.None
    }

    override suspend fun swipeUp(): Boolean {
        val service = a11y() ?: return false
        RelockWatcher.shared.agentAction()
        val m = context.resources.displayMetrics
        val x = m.widthPixels / 2f
        return service.swipe(x, m.heightPixels * 0.85f, x, m.heightPixels * 0.30f, SWIPE_MS, Display.DEFAULT_DISPLAY)
    }

    override fun shizukuReady() = ShizukuShell.refresh() == ShizukuState.READY

    override suspend fun shell(cmd: String): Boolean {
        RelockWatcher.shared.agentAction()
        return runCatching { ShizukuShell.exec(cmd, SHELL_MS).code == 0 }.getOrDefault(false)
    }

    override suspend fun typeA11y(pin: String): Boolean {
        val service = a11y() ?: return false
        RelockWatcher.shared.agentAction()
        val nodes = service.keyguardNodes()
        return when (val plan = PinPadPlan.plan(nodes.map { it.first }, pin)) {
            is PinPadAction.SetText -> {
                val field = nodes[plan.index].second
                val set =
                    field.performAction(
                        AccessibilityNodeInfo.ACTION_SET_TEXT,
                        Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, pin) },
                    )
                input = "set_text=$set"
                if (set && Build.VERSION.SDK_INT >= 30) {
                    field.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                }
                set
            }
            is PinPadAction.Taps -> {
                var gestures = false
                for (i in plan.keys) {
                    if (!press(service, nodes[i])) {
                        input = "key_refused"
                        return false
                    }
                    gestures = gestures || byGesture
                    delay(KEY_GAP_MS)
                }
                input = "taps gestures=$gestures"
                // HyperOS confirms by itself at the last digit: the pad may be gone, and Enter must not land elsewhere.
                delay(AUTO_CONFIRM_MS)
                if (keyguard.isKeyguardLocked) plan.enter?.let { press(service, nodes[it]) }
                true
            }
            PinPadAction.None -> false
        }
    }

    /** Clicks a key; a key that refuses the click is tapped where it is drawn. */
    private suspend fun press(
        service: UnlockAccessibility,
        key: Pair<UiNode, AccessibilityNodeInfo>,
    ): Boolean {
        val (ui, info) = key
        byGesture = !info.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        if (!byGesture) return true
        return service.tap((ui.left + ui.right) / 2f, (ui.top + ui.bottom) / 2f, false, Display.DEFAULT_DISPLAY)
    }

    override fun diagnostics(): String {
        val on = context.getSystemService(PowerManager::class.java).isInteractive
        val state = "input=$input screen_on=$on locked=${keyguard.isKeyguardLocked}"
        val service = a11y() ?: return "$state a11y=off"
        return "$state a11y=on " + PinPadPlan.report(service.keyguardNodes().map { it.first })
    }

    override suspend fun awaitUnlocked(timeoutMs: Long) = poll(timeoutMs) { !keyguard.isKeyguardLocked }

    override fun release() {
        wake?.let { runCatching { if (it.isHeld) it.release() } }
        wake = null
    }

    private suspend fun poll(
        timeoutMs: Long,
        ok: () -> Boolean,
    ): Boolean {
        val end = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            if (ok()) return true
            if (SystemClock.elapsedRealtime() >= end) return false
            delay(POLL_MS)
        }
    }

    companion object {
        private const val WAKE_MS = 15_000L
        private const val SETTLE_MS = 400L
        private const val SWIPE_MS = 300L
        private const val SHELL_MS = 5_000L
        private const val KEY_GAP_MS = 80L
        private const val AUTO_CONFIRM_MS = 250L
        private const val POLL_MS = 100L
    }
}
