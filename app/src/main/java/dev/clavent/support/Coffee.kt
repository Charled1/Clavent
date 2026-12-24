package dev.clavent.support

import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

/** "Kahve ısmarla" (ADR-0118): where the coffee is bought and when the chat may mention it. Nothing is ever locked behind it. */
object Coffee {
    const val URL = "https://buymeacoffee.com/claventoffh"

    /**
     * Fingerprint of the code in the page's thank-you message. One code for everybody: it can be passed on, so it is a
     * small hurdle and no proof of payment.
     */
    private const val CODE_SHA256 = "993214e9cd2621e8702487f2ad91c20b2b21cfa1706bf6bd1d7f3dec73553966"

    /** Case, spaces, dashes and the Turkish i do not matter. */
    fun accepts(
        typed: String,
        fingerprint: String = CODE_SHA256,
    ): Boolean {
        val plain = typed.replace('ı', 'i').replace('İ', 'I').uppercase(Locale.ROOT).filter { it in 'A'..'Z' || it in '0'..'9' }
        val digest = MessageDigest.getInstance("SHA-256").digest("clavent-coffee:$plain".toByteArray())
        return digest.joinToString("") { "%02x".format(Locale.ROOT, it) } == fingerprint
    }

    val WEEK_MS: Long = TimeUnit.DAYS.toMillis(7)

    /** The card's next turn. Unset (0) means the first week has not begun, so a new user is left alone for a week. */
    fun nextFrom(now: Long): Long = now + WEEK_MS

    /**
     * Only on an empty chat after the tour, once its week is over. A clock set back must not hide it for years or show
     * it early: a turn more than a week away counts as unset.
     */
    fun show(
        given: Boolean,
        nextAt: Long,
        now: Long,
        emptyChat: Boolean,
        tourDone: Boolean,
    ): Boolean = !given && emptyChat && tourDone && nextAt in 1..now

    fun needsStart(
        nextAt: Long,
        now: Long,
    ): Boolean = nextAt <= 0 || nextAt > now + WEEK_MS
}
