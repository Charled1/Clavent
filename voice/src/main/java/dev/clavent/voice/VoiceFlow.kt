package dev.clavent.voice

/**
 * Tasarım 5 · ses. A spoken message waits [SEND_MS] (a ring fills; a tap holds it for editing) and then sends itself.
 * Hands-free talk reads the reply aloud and opens the microphone again; it ends on "tamam Clavent"
 * (or the old "tamam Orion"), after [HANDS_FREE_SILENCE_MS] with nothing heard, or on a tap (user ruling: all three).
 */
object VoiceFlow {
    const val SEND_MS = 1_500L
    const val HANDS_FREE_SILENCE_MS = 10_000L

    data class Heard(
        val text: String,
        val ended: Boolean,
    )

    private val STOP = Regex("""(?:^|\s)tamam[\s,]+(?:orion|[ck]la\s?vent)[\s.!,]*$""", RegexOption.IGNORE_CASE)

    fun ring(elapsedMs: Long): Float = (elapsedMs.toFloat() / SEND_MS).coerceIn(0f, 1f)

    /** What to send from one spoken take, and whether it closed the hands-free talk. */
    fun heard(spoken: String): Heard {
        val t = spoken.trim()
        val m = STOP.find(t) ?: return Heard(t, false)
        return Heard(t.substring(0, m.range.first).trim(), true)
    }

    fun silenceEnds(listeningForMs: Long): Boolean = listeningForMs >= HANDS_FREE_SILENCE_MS
}
