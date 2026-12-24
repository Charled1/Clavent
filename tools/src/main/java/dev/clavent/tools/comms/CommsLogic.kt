package dev.clavent.tools.comms

import dev.clavent.tools.screen.TextFinder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

enum class SmsBox { INBOX, SENT }

/**
 * How many provider rows one read scans at most (ADR-0044); the row limit itself travels in the query
 * args, never in the sort order.
 */
const val SMS_SCAN_LIMIT = 500
const val CALL_LOG_SCAN_LIMIT = 500

/**
 * One ContentResolver query, pure: since API 30 a "LIMIT n" inside the sort-order string is rejected
 * ("Invalid token LIMIT"), so the limit is a separate field the caller passes as QUERY_ARG_LIMIT.
 */
data class ContentQuery(
    val selection: String?,
    val selectionArgs: List<String>,
    val sortOrder: String,
    val limit: Int,
)

/**
 * Newest-first query over [dateColumn]; [limit] caps the scanned rows and is never written into the
 * sort order.
 */
fun newestContentQuery(
    dateColumn: String,
    selection: String?,
    selectionArgs: List<String>,
    limit: Int,
): ContentQuery {
    require(limit > 0) { "limit must be positive" }
    return ContentQuery(selection, selectionArgs, "$dateColumn DESC", limit)
}

/** One SMS as the provider gives it (ADR-0044). */
data class SmsRow(val id: Long, val address: String, val body: String, val date: Long, val box: SmsBox, val read: Boolean)

/** Same number written two ways ("+90 555…", "0555…"): compared by the last ten digits; a name sender (GARANTI) as text. */
internal fun senderMatches(
    address: String,
    from: String,
): Boolean {
    val a = address.filter(Char::isDigit)
    val f = from.filter(Char::isDigit)
    return if (f.length >= 7 && a.length >= 7) a.takeLast(10).endsWith(f.takeLast(10)) else TextFinder.fold(address).contains(TextFinder.fold(from))
}

fun filterSms(
    rows: List<SmsRow>,
    query: String?,
    from: String?,
    box: SmsBox?,
    sinceMs: Long,
    limit: Int,
): List<SmsRow> {
    val q = query?.let(TextFinder::fold)?.takeIf { it.isNotEmpty() }
    return rows.asSequence()
        .filter { it.date >= sinceMs && (box == null || it.box == box) }
        .filter { from == null || senderMatches(it.address, from) }
        .filter { q == null || TextFinder.fold(it.body).contains(q) || TextFinder.fold(it.address).contains(q) }
        .sortedByDescending { it.date }
        .take(limit)
        .toList()
}

/** CallLog.Calls.TYPE → a word the model reads. */
fun callType(type: Int): String =
    when (type) {
        1 -> "incoming"
        2 -> "outgoing"
        3 -> "missed"
        4 -> "voicemail"
        5 -> "rejected"
        6 -> "blocked"
        else -> "other"
    }

/** A calendar event the agent asked for, already validated; all-day events are UTC midnights as the provider wants. */
/**
 * A change to an existing event (calendar_update): fields left null keep their value; a new start without an end keeps
 * the event's length; switching to or from all-day re-reads start (and end) in that form.
 */
object EventChange {
    fun of(
        old: EventDraft,
        title: String?,
        start: String?,
        end: String?,
        allDay: Boolean?,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Result<EventDraft> =
        runCatching {
            val newTitle = title?.trim()?.also { require(it.isNotEmpty()) { "title is empty" } } ?: old.title
            val whole = allDay ?: old.allDay
            if (start == null && end == null && whole == old.allDay) return@runCatching old.copy(title = newTitle)
            if (start == null) {
                require(whole == old.allDay) { "give start when switching all_day" }
                val e =
                    if (whole) {
                        LocalDate.parse(end!!.trim().take(10)).plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
                    } else {
                        LocalDateTime.parse(end!!.trim(), DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")).atZone(zone).toInstant().toEpochMilli()
                    }
                require(e > old.startMs) { "end must be after start" }
                return@runCatching old.copy(title = newTitle, endMs = e)
            }
            val moved = EventDraft.parse(newTitle, start, end, whole, zone).getOrThrow()
            if (end != null || whole != old.allDay || whole) moved else moved.copy(endMs = moved.startMs + (old.endMs - old.startMs))
        }
}

data class EventDraft(val title: String, val startMs: Long, val endMs: Long, val allDay: Boolean, val timeZone: String) {
    companion object {
        private val AT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

        fun parse(
            title: String,
            start: String,
            end: String?,
            allDay: Boolean,
            zone: ZoneId = ZoneId.systemDefault(),
        ): Result<EventDraft> =
            runCatching {
                require(title.isNotBlank()) { "title is empty" }
                if (allDay) {
                    val s = LocalDate.parse(start.trim().take(10))
                    val e = end?.let { LocalDate.parse(it.trim().take(10)) }?.plusDays(1) ?: s.plusDays(1)
                    require(e.isAfter(s)) { "end is before start" }
                    EventDraft(title.trim(), s.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), e.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), true, "UTC")
                } else {
                    val s = LocalDateTime.parse(start.trim(), AT).atZone(zone).toInstant().toEpochMilli()
                    val e = end?.let { LocalDateTime.parse(it.trim(), AT).atZone(zone).toInstant().toEpochMilli() } ?: (s + 3_600_000)
                    require(e > s) { "end must be after start" }
                    EventDraft(title.trim(), s, e, false, zone.id)
                }
            }
    }
}
