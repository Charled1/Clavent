package dev.clavent.mcp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * R25 (loop guard): a phone tool that hangs is cut off after [limitMs] of its own run time. Time the tool spends
 * waiting on the user's approval card ([ToolContext.requestApproval]) is not counted, so a card the user reads
 * slowly never cuts a call. [run] returns null when the limit cut the call.
 */
class RunDeadline(
    private val limitMs: Long,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val started = now()
    private var waiting = 0
    private var waitStart = 0L
    private var waited = 0L

    @Synchronized
    private fun activeMs(): Long = now() - started - waited - (if (waiting > 0) now() - waitStart else 0)

    @Synchronized
    private fun isWaiting() = waiting > 0

    /** The tool's context, with its approval waits taken off the clock. */
    fun wrap(ctx: ToolContext): ToolContext =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ): Boolean {
                synchronized(this@RunDeadline) { if (waiting++ == 0) waitStart = now() }
                try {
                    return ctx.requestApproval(title, detail)
                } finally {
                    synchronized(this@RunDeadline) { if (--waiting == 0) waited += now() - waitStart }
                }
            }
        }

    suspend fun <T> run(block: suspend () -> T): T? =
        coroutineScope {
            var cut = false
            val work = async { block() }
            val watch =
                launch {
                    while (true) {
                        val left = limitMs - activeMs()
                        if (left <= 0 && !isWaiting()) {
                            cut = true
                            work.cancel(CancellationException("run limit"))
                            break
                        }
                        delay(if (isWaiting()) WAIT_POLL_MS else left.coerceIn(1, WAIT_POLL_MS * 10))
                    }
                }
            try {
                work.await()
            } catch (e: CancellationException) {
                if (!cut) throw e
                null
            } finally {
                watch.cancel()
            }
        }

    companion object {
        /** A phone tool's own run time, approval waits excluded. */
        const val LIMIT_MS = 180_000L

        /** The longest wait a phone tool may be asked for (the notification wait, 30 min). */
        const val MAX_WAIT_MS = 1_800_000L

        /** Added to a wait the call asks for itself. */
        const val MARGIN_MS = 30_000L
        private const val WAIT_POLL_MS = 100L

        /** A call that asks to wait ("timeoutMs", "durationMs") gets that wait plus [MARGIN_MS]; others [default]. */
        fun limitFor(
            args: JsonObject,
            default: Long,
        ): Long {
            val asked = listOf("timeoutMs", "durationMs").mapNotNull { (args[it] as? JsonPrimitive)?.longOrNull }.maxOrNull()
            return if (asked == null) default else maxOf(default, asked.coerceAtMost(MAX_WAIT_MS) + MARGIN_MS)
        }
    }
}
