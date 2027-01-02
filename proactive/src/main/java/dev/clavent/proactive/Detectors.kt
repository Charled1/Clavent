package dev.clavent.proactive

import dev.clavent.assistant.SuggestionRules
import dev.clavent.budget.Kind
import dev.clavent.budget.Month
import dev.clavent.budget.Pool
import dev.clavent.tools.notify.NotificationEntry
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

/**
 * Something a detector noticed, before the gate decides where it goes. [subject] (a name, an app) and [numbers] fill the
 * card text; [amounts] are money in kuruş for the budget card; [excerpt] is the outside text the decision model may
 * see (never more than [Detectors.MAX_EXCERPT] characters).
 */
data class Candidate(
    val id: String,
    val kind: String,
    val pkg: String?,
    val subject: String?,
    val numbers: List<String> = emptyList(),
    val amounts: List<Long> = emptyList(),
    val excerpt: String? = null,
    val callNumber: String? = null,
    val replyKey: String? = null,
)

/** The on-device detectors of spec 2026-11-28-proactive-design §5.2: plain functions, no Android, no network. */
object Detectors {
    const val MAX_EXCERPT = 300
    const val UNREAD_MINUTES = 180L
    const val MONTH_SAVING_FROM_DAY = 10
    const val MONTH_SAVING_EVERY_DAYS = 7L
    const val BALANCE_MOVE = 0.05

    val UNREAD_PACKAGES: Set<String> = SuggestionRules.MESSAGING_PACKAGES + "com.instagram.android"
    private val MISSED_WORDS = listOf("cevapsiz", "missed")

    /** Messages from one sender still in the shade [UNREAD_MINUTES] after the first: one card per sender and day. */
    fun unread(
        n: List<NotificationEntry>,
        isPosted: (String) -> Boolean,
        now: Long,
        today: LocalDate,
    ): List<Candidate> =
        n.filter { it.packageName in UNREAD_PACKAGES && it.title.isNotBlank() && isPosted(it.key) }
            .groupBy { it.packageName to it.title }
            .mapNotNull { (k, list) ->
                val waited = (now - list.minOf { it.postTime }) / 60_000
                if (waited < UNREAD_MINUTES) {
                    null
                } else {
                    Candidate(
                        "${Kinds.UNREAD}:${(k.first + "|" + k.second).hashCode()}:$today",
                        Kinds.UNREAD,
                        k.first,
                        k.second,
                        numbers = listOf((waited / 60).toString(), list.size.toString()),
                        excerpt = latestText(list),
                    ).copy(replyKey = latestReplyKey(list))
                }
            }

    /** Today's missed calls, one card per caller (the caller is the notification text, as in [SuggestionRules]). */
    fun missedCalls(
        n: List<NotificationEntry>,
        dialers: Set<String>,
        today: LocalDate,
        zone: ZoneId,
    ): List<Candidate> =
        n.filter {
            it.packageName in dialers && Instant.ofEpochMilli(it.postTime).atZone(zone).toLocalDate() == today &&
                SuggestionRules.fold(it.title + " " + it.text).let { t -> MISSED_WORDS.any { w -> w in t } }
        }.groupBy { it.text.ifBlank { it.title } }
            .map { (caller, list) ->
                val count = list.maxOf { Regex("""\d+""").find(it.title)?.value?.toIntOrNull() ?: 1 }.coerceAtLeast(1)
                Candidate(
                    "${Kinds.MISSED_CALL}:${caller.hashCode()}:$today",
                    Kinds.MISSED_CALL,
                    list.first().packageName,
                    caller,
                    listOf(count.toString()),
                    callNumber = dialableNumber(caller),
                )
            }

    /** The first phone-shaped run in [text] as a dialable number (7-15 digits), or null when there is none. */
    fun dialableNumber(text: String): String? {
        val cleaned =
            Regex("""\+?\d[\d\s().-]*\d""").find(text)?.value?.filter { it.isDigit() || it == '+' } ?: return null
        return cleaned.takeIf { it.count(Char::isDigit) in 7..15 }
    }

    /** Bills and campaigns posted since [since]: one card per app (bill) or per app and title (campaign) and day. */
    private val deadline = Regex("""\b(urgent|deadline|due today|action required|acil|bug\u00fcn son|son tarih)\b""", RegexOption.IGNORE_CASE)
    private val request = Regex("""\b(review|submit|respond|reply|complete|approve|yan\u0131tla|incele|tamamla|onayla|g\u00f6nder)\b""", RegexOption.IGNORE_CASE)
    private val privateText = Regex("""\d{4,}|password|verification|pin code|otp|parola|do\u011frulama""", RegexOption.IGNORE_CASE)

    fun notificationCandidates(
        n: List<NotificationEntry>,
        since: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<Candidate> =
        n.filter { it.postTime >= since }.sortedByDescending { it.postTime }.mapNotNull { e ->
            val day = Instant.ofEpochMilli(e.postTime).atZone(zone).toLocalDate()
            val excerpt = "${e.title} — ${e.text}".take(MAX_EXCERPT)
            when {
                SuggestionRules.isBill(e.title, e.text) -> Candidate("${Kinds.BILL}:${e.packageName}:$day", Kinds.BILL, e.packageName, e.title, excerpt = excerpt)
                SuggestionRules.isCampaign(e.title, e.text) ->
                    Candidate("${Kinds.CAMPAIGN}:${e.packageName}:${e.title.hashCode()}:$day", Kinds.CAMPAIGN, e.packageName, e.title, excerpt = excerpt)
                e.key.isNotBlank() && deadline.containsMatchIn(excerpt) && request.containsMatchIn(excerpt) &&
                    !privateText.containsMatchIn(e.title + " " + e.text) -> {
                    // Stable across reposts. The feed stores neither the key nor the notification contents.
                    val key =
                        java.security.MessageDigest.getInstance("SHA-256")
                            .digest((e.packageName + "|" + e.key).toByteArray()).take(12).joinToString("") { "%02x".format(it) }
                    Candidate("${Kinds.FOLLOW_UP}:$key", Kinds.FOLLOW_UP, e.packageName, null)
                }
                else -> null
            }
        }.distinctBy { it.id }

    /**
     * From the [MONTH_SAVING_FROM_DAY]th, at most every [MONTH_SAVING_EVERY_DAYS] days: spent so far and the month-end saving
     * at this pace (the month's spendable from the pool − daily average × days in month + the saving share). [amounts] = [spent, projected].
     */
    fun monthSaving(
        m: Month,
        today: LocalDate,
        lastShown: LocalDate?,
        pool: Pool?,
    ): Candidate? {
        if (today.dayOfMonth < MONTH_SAVING_FROM_DAY) return null
        if (lastShown != null && ChronoUnit.DAYS.between(lastShown, today) < MONTH_SAVING_EVERY_DAYS) return null
        if (pool == null || !pool.known) return null
        val variable = m.entries.filter { it.kind == Kind.VARIABLE }
        val spent = variable.filter { !it.date.isAfter(today) }.sumOf { it.amount }
        val before = variable.filter { it.date < today }.sumOf { it.amount }
        val perDay = spent / today.dayOfMonth
        val projected = pool.spendable + before - perDay * m.ym.lengthOfMonth() + pool.savingShare
        return Candidate("${Kinds.MONTH_SAVING}:$today", Kinds.MONTH_SAVING, null, null, amounts = listOf(spent, projected))
    }

    /** The real futures balance moved more than [BALANCE_MOVE] since the last card; null without a baseline. */
    fun realBalance(
        equity: Double?,
        lastNotified: Double?,
        today: LocalDate,
    ): Candidate? {
        if (equity == null || lastNotified == null || lastNotified <= 0.0) return null
        val move = (equity - lastNotified) / lastNotified
        if (abs(move) <= BALANCE_MOVE) return null
        return Candidate(
            "${Kinds.REAL_BALANCE}:$today",
            Kinds.REAL_BALANCE,
            null,
            null,
            listOf(String.format(Locale.ROOT, "%.2f", equity), String.format(Locale.ROOT, "%+.1f", move * 100)),
        )
    }

    /** The newest message text of a sender group, capped for the card and the decision model. */
    private fun latestText(list: List<NotificationEntry>): String = list.maxBy { it.postTime }.text.take(MAX_EXCERPT)

    /** The newest message's reply key, when it can still be answered (a reply draft, Stitch 46). */
    private fun latestReplyKey(list: List<NotificationEntry>): String? = list.maxBy { it.postTime }.takeIf { it.replyable }?.key?.takeIf { it.isNotBlank() }
}
