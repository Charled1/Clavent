package dev.clavent.health

import java.util.concurrent.TimeUnit

/**
 * ADR-0113: while health stays on the phone, the phone itself draws the answer under the agent's reply. The tool's answer
 * names only which card and when, in letters, so that no digit of it can be read as a health number.
 */
object HealthCard {
    /** What to draw: one measurement, or the leading one when the question named none. */
    data class Ref(
        val metric: HealthMetric?,
        val at: Long,
    )

    private const val MARK = "HEALTH_CARD"
    private const val ANY = "all"
    private const val LETTERS = 26
    private val LINE = Regex("""\b$MARK ([a-z_]+[0-9]?) ([a-z]{4,12})\b""")

    /** What the model is told instead of the numbers. */
    fun answer(ref: Ref): String =
        "KEPT_ON_PHONE, $MARK ${ref.metric?.key ?: ANY} ${letters(TimeUnit.MILLISECONDS.toMinutes(ref.at))}: the user keeps " +
            "health numbers on the phone, so you do not get them. The phone draws them for the user on a card under your " +
            "reply in this chat. Say in one short sentence that the answer is on the card; name, guess and judge no value. " +
            "Only the user can open them to you, in Settings (Ayarlar) > Proactive (Proaktif) > What may I look at? " +
            "(Hangi veriye bakayım?) > Health (Sağlık) > With model (Modelle)."

    /** The card a finished step asked for; only this one tool can ask. */
    fun read(
        tool: String,
        result: String?,
    ): Ref? {
        if (tool.substringAfterLast("__") != HealthShare.QUERY || result == null || !result.startsWith("KEPT_ON_PHONE, ")) return null
        val (key, time) = LINE.find(result)?.destructured ?: return null
        val metric = HealthMetric.byKey(key)
        if (metric == null && key != ANY) return null
        return Ref(metric, TimeUnit.MINUTES.toMillis(number(time)))
    }

    private fun letters(n: Long): String = generateSequence(n) { (it / LETTERS).takeIf { rest -> rest > 0 } }.map { 'a' + (it % LETTERS).toInt() }.joinToString("").reversed()

    private fun number(s: String): Long = s.fold(0L) { sum, c -> sum * LETTERS + (c - 'a') }
}
