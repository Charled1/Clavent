package dev.clavent.ui.settings

/** How long a copied connection snippet stays on the clipboard before the timed clear runs. */
internal const val SENSITIVE_CLIPBOARD_CLEAR_MS: Long = 60_000L

/** The clipboard surface the copier needs; the Android implementation lives with the PC connect rows. */
internal interface SensitiveClipboardPort {
    fun readText(): String?

    fun writeSensitive(text: String)

    fun clear()
}

/** A delayed scheduler, so unit tests can fire the clear by hand instead of waiting a minute. */
internal fun interface DelayedScheduler {
    fun schedule(
        delayMs: Long,
        action: () -> Unit,
    ): ScheduledHandle
}

/** Handle to a scheduled action that may still be cancelled before it fires. */
internal fun interface ScheduledHandle {
    fun cancel()
}

/**
 * Copies a token-bearing snippet as sensitive clipboard text and clears it after
 * [SENSITIVE_CLIPBOARD_CLEAR_MS] — but only when the clipboard still holds that exact text, so a
 * later copy by the user (or another app) is never wiped. A newer copy supersedes the pending clear.
 */
internal class SensitiveClipboardCopier(
    private val clipboard: SensitiveClipboardPort,
    private val scheduler: DelayedScheduler,
    private val clearDelayMs: Long = SENSITIVE_CLIPBOARD_CLEAR_MS,
) {
    private var pending: ScheduledHandle? = null
    private var generation = 0

    @Synchronized
    fun copy(text: String) {
        pending?.cancel()
        generation++
        val mine = generation
        clipboard.writeSensitive(text)
        pending = scheduler.schedule(clearDelayMs) { clearIfStillMine(text, mine) }
    }

    @Synchronized
    private fun clearIfStillMine(
        text: String,
        mine: Int,
    ) {
        if (mine == generation && clipboard.readText() == text) {
            clipboard.clear()
        }
        if (mine == generation) {
            pending = null
        }
    }
}
