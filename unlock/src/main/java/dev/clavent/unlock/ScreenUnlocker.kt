package dev.clavent.unlock

import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.CoroutineContext

enum class UnlockOutcome { UNLOCKED, NOT_ATTEMPTED, WRONG_PIN, DISABLED }

/** What unlocking needs from the phone; the Android side is [AndroidUnlockDevice]. */
interface UnlockDevice {
    fun isLocked(): Boolean

    fun isSecure(): Boolean

    /** Turns the screen on. Showing the PIN pad is a separate step ([ScreenUnlocker]). */
    suspend fun wake()

    suspend fun awaitBouncer(timeoutMs: Long): Boolean

    suspend fun swipeUp(): Boolean

    fun shizukuReady(): Boolean

    /** Runs a shell command through Shizuku; true on exit code 0. Never logged. */
    suspend fun shell(cmd: String): Boolean

    /** Enters [pin] on the lock screen through the accessibility service; false when it could not. */
    suspend fun typeA11y(pin: String): Boolean

    suspend fun awaitUnlocked(timeoutMs: Long): Boolean

    /** Technical state of the lock screen for a failure line: no screen text, never the PIN. */
    fun diagnostics(): String

    fun release()
}

/**
 * Opens the lock screen with the user's saved PIN (ADR-0042). Only the policy engine calls it, for a live chat turn or
 * task ([isAgentCall]); the model cannot. One PIN attempt per lock: a typed PIN that does not unlock turns the feature off.
 */
class ScreenUnlocker(
    private val device: UnlockDevice,
    private val enabled: () -> Boolean,
    private val pin: () -> String?,
    private val onWrongPin: () -> Unit,
    private val onUnlocked: () -> Unit,
    private val audit: (String) -> Unit,
) {
    private val mutex = Mutex()
    private val steps = mutableListOf<String>()

    suspend fun unlock(): UnlockOutcome =
        mutex.withLock {
            if (!enabled()) return@withLock UnlockOutcome.DISABLED
            val secret = pin()?.takeIf { it.isNotBlank() } ?: return@withLock UnlockOutcome.DISABLED
            if (!device.isLocked()) return@withLock UnlockOutcome.UNLOCKED
            steps.clear()
            try {
                attempt(secret)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The policy check is not guarded: a failure here must become "ask the user", never a crashed call.
                steps += e.javaClass.simpleName
                failed("error", UnlockOutcome.NOT_ATTEMPTED)
            } finally {
                device.release()
            }
        }

    private suspend fun attempt(secret: String): UnlockOutcome {
        device.wake()
        // No show-when-locked activity with requestDismissKeyguard: on HyperOS it occludes the lock screen and the PIN pad
        // closes half a second after it opened (phone log 2026-11-29). `wm dismiss-keyguard` asks for the same bouncer
        // without a window of ours on top; without Shizuku the one swipe the user described does it.
        val shizuku = device.shizukuReady()
        steps += "shizuku=$shizuku"
        var swiped = false

        suspend fun swipe() {
            swiped = true
            steps += "swipe=${device.swipeUp()}"
        }

        suspend fun bouncer() = device.awaitBouncer(BOUNCER_MS).also { steps += "bouncer=$it" }
        if (shizuku) steps += "dismiss=${device.shell(DISMISS)}" else swipe()
        if (!device.isSecure()) {
            if (device.awaitUnlocked(VERIFY_MS)) return ok("none")
            if (!swiped) {
                swipe()
                if (device.awaitUnlocked(VERIFY_MS)) return ok("none")
            }
            return failed("no_bouncer", UnlockOutcome.NOT_ATTEMPTED)
        }
        if (!bouncer()) {
            if (swiped) return failed("no_bouncer", UnlockOutcome.NOT_ATTEMPTED)
            swipe()
            if (!bouncer()) return failed("no_bouncer", UnlockOutcome.NOT_ATTEMPTED)
        }
        // Accessibility only: HyperOS logs every injected key event with its keycode (MiuiInputKeyEventLog, phone log
        // 2026-11-29), so Shizuku `input text` would write the PIN to logcat. Clicks on the pad keys inject no key events.
        if (!device.typeA11y(secret)) return failed("no_input", UnlockOutcome.NOT_ATTEMPTED)
        if (device.awaitUnlocked(VERIFY_MS)) return ok("a11y")
        onWrongPin()
        return failed("wrong_pin", UnlockOutcome.WRONG_PIN)
    }

    private fun ok(method: String): UnlockOutcome {
        onUnlocked()
        audit("screen_unlock ok method=$method")
        return UnlockOutcome.UNLOCKED
    }

    private fun failed(
        reason: String,
        outcome: UnlockOutcome,
    ): UnlockOutcome {
        val seen = runCatching { device.diagnostics() }.getOrDefault("diag_error")
        val detail = (steps.joinToString(" ") + "; " + seen).replace("|", "/").replace("\n", " ")
        audit("screen_unlock failed reason=$reason detail=$detail")
        return outcome
    }

    companion object {
        const val BOUNCER_MS = 2_000L
        const val VERIFY_MS = 3_000L
        const val DISMISS = "wm dismiss-keyguard"
    }
}

/** A phone-mcp call that belongs to a chat turn or a task run: the only callers that may unlock. */
fun isAgentCall(ctx: CoroutineContext): Boolean = ctx[TaskCalls.ChatTurn] != null || ctx[TaskCalls.Grant] != null

/** An unlocker audit line → the Settings status "<epochMs>|ok|<method>" or "<epochMs>|failed|<reason>|<detail>"; never the PIN. */
fun unlockStatus(
    line: String,
    now: Long,
): String? {
    val m = Regex("^screen_unlock (ok|failed) (?:method|reason)=([a-z_]+)(?: detail=(.+))?").find(line) ?: return null
    val detail = m.groupValues[3].let { if (it.isEmpty()) "" else "|$it" }
    return "$now|${m.groupValues[1]}|${m.groupValues[2]}$detail"
}

/** SecretStore name of the device PIN/password for the screen unlock (ADR-0042). */
const val UNLOCK_PIN = "device_unlock_pin"
