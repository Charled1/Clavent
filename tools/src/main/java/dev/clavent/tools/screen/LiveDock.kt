package dev.clavent.tools.screen

import android.graphics.Point
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The strip of a live talk (ADR-0105) stands over the app Clavent works in. Before a touch it steps aside, for a
 * picture it disappears: neither the app nor the model may meet it instead of the screen.
 */
interface LiveDock {
    /** Makes sure the touch at [x], [y] on the user's screen reaches the app. */
    suspend fun makeWay(
        x: Float,
        y: Float,
    )

    suspend fun <T> unseen(block: suspend () -> T): T

    companion object {
        /** Null: no talk is open. */
        @Volatile var current: LiveDock? = null

        /** Where the thread starts on the user's screen: the strip's "now". Null: no thread is drawn. */
        val anchor = MutableStateFlow<Point?>(null)

        suspend fun <T> hidden(block: suspend () -> T): T = current?.unseen(block) ?: block()
    }
}

/**
 * When Clavent itself touched the user's screen. Android reports a touch outside our window without saying whose it was;
 * one that falls into none of these moments was the user's.
 */
class OwnTouches(private val now: () -> Long = SystemClock::uptimeMillis) {
    private var running = 0
    private var endedAt = Long.MIN_VALUE / 2

    @Synchronized
    fun begin() {
        running++
    }

    @Synchronized
    fun end() {
        running--
        endedAt = now()
    }

    /** The news of a touch can arrive a moment after the touch. */
    @Synchronized
    fun mayBeOurs(): Boolean = running > 0 || now() - endedAt <= LATE_MS

    inline fun <T> during(block: () -> T): T {
        begin()
        try {
            return block()
        } finally {
            end()
        }
    }

    companion object {
        const val LATE_MS = 350L
        val shared = OwnTouches()
    }
}
