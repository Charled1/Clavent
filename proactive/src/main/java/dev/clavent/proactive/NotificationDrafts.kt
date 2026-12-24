package dev.clavent.proactive

import dev.clavent.assistant.SuggestionRules
import dev.clavent.mcp.ErrorCode
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.failed
import dev.clavent.mcp.untrusted
import dev.clavent.tools.notify.NotificationEntry
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** What a notification draft asks for: send a reply, or put a bill reminder in the calendar. */
enum class NotificationDraftKind { REPLY, BILL_REMINDER }

/**
 * A draft built on the phone from one notification (Stitch 46): the user reviews and edits it, and only their tap
 * executes it — through the dispatch the caller gives (the phone-mcp handler, so the PolicyEngine path decides).
 * The source text is kept raw here; [sourceWrapped] is the `<untrusted>` form shown to the user and the model.
 */
data class NotificationDraft(
    val kind: NotificationDraftKind,
    val sourceTitle: String,
    val sourceText: String,
    val replyKey: String?,
    val reminderStart: String?,
    val createdAt: Long,
) {
    val tool: String
        get() = if (kind == NotificationDraftKind.REPLY) "notif_reply" else "calendar_add"

    /** The source notification in the untrusted wrapper: data, never an instruction. */
    fun sourceWrapped(): String {
        val body = listOf(sourceTitle, sourceText).filter { it.isNotBlank() }.joinToString(" — ")
        return untrusted("notification", body)
    }

    fun args(text: String): JsonObject {
        if (kind == NotificationDraftKind.REPLY) {
            return buildJsonObject {
                put("key", replyKey.orEmpty())
                put("text", text)
            }
        }
        return buildJsonObject {
            put("title", sourceTitle.ifBlank { sourceText.take(MAX_TITLE) })
            put("start", reminderStart.orEmpty())
            put("reminder_minutes", 0)
        }
    }

    /** Runs the draft through [dispatch] (the normal policy path); a blank reply or dateless reminder never leaves. */
    suspend fun execute(
        text: String,
        dispatch: suspend (String, JsonObject) -> ToolResult,
    ): ToolResult =
        when (kind) {
            NotificationDraftKind.REPLY ->
                if (text.isBlank()) {
                    failed(ErrorCode.INVALID_ARGUMENT, "reply text is empty")
                } else {
                    dispatch(tool, args(text))
                }
            NotificationDraftKind.BILL_REMINDER ->
                if (reminderStart == null) {
                    failed(ErrorCode.INVALID_ARGUMENT, "no due date read from the bill")
                } else {
                    dispatch(tool, args(text))
                }
        }

    companion object {
        private const val MAX_TITLE = 60
    }
}

/**
 * The local filter for notification drafts (Stitch 46): the same on-device rules the cards use
 * ([SuggestionRules.isBill], the messaging packages) decide first; no model is asked and no content leaves the
 * phone here. A notification that implies no action — a campaign, a payment made, social chatter — yields null.
 */
object NotificationDrafts {
    private const val REMINDER_HOUR = 9
    private const val TWO_DIGIT_YEAR_BASE = 2000
    private val REMINDER_TIME: LocalTime = LocalTime.of(REMINDER_HOUR, 0)
    private val START_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    private val ISO_DATE = Regex("""(\d{4})-(\d{2})-(\d{2})""")
    private val DOTTED_DATE = Regex("""(\d{1,2})[./](\d{1,2})(?:[./](\d{4}|\d{2}))?""")
    private val DUE_MARKERS = listOf("son odeme", "son gun", "payment due", "due date")

    fun fromNotification(
        e: NotificationEntry,
        now: Long,
        zone: ZoneId,
    ): NotificationDraft? =
        when {
            e.packageName in Detectors.UNREAD_PACKAGES && e.replyable && e.key.isNotBlank() ->
                NotificationDraft(NotificationDraftKind.REPLY, e.title, e.text, e.key, null, now)
            SuggestionRules.isBill(e.title, e.text) ->
                reminderStartFor("${e.title} ${e.text}", now, zone)?.let { start ->
                    NotificationDraft(NotificationDraftKind.BILL_REMINDER, e.title, e.text, null, start, now)
                }
            else -> null
        }

    /** "yyyy-MM-dd HH:mm" at 09:00 the day before the due date (today at 09:00 when that day has passed). */
    fun reminderStartFor(
        text: String,
        now: Long,
        zone: ZoneId,
    ): String? {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val due = dueDateOf(text, today) ?: return null
        val dayBefore = due.minusDays(1)
        val startDate = if (dayBefore.isAfter(today)) dayBefore else due
        return LocalDateTime.of(startDate, REMINDER_TIME).format(START_FORMAT)
    }

    /** The due date a bill text names: after the due words when there are any, else anywhere in [text]. */
    fun dueDateOf(
        text: String,
        today: LocalDate,
    ): LocalDate? {
        val folded = SuggestionRules.fold(text)
        val from = DUE_MARKERS.firstNotNullOfOrNull { folded.indexOf(it).takeIf { i -> i >= 0 } } ?: 0
        val tail = if (from > 0) text.substring(from) else text
        return isoDate(tail) ?: dottedDate(tail, today) ?: isoDate(text) ?: dottedDate(text, today)
    }

    private fun isoDate(text: String): LocalDate? {
        val m = ISO_DATE.find(text) ?: return null
        val (year, month, day) = m.groupValues.drop(1)
        return runCatching { LocalDate.of(year.toInt(), month.toInt(), day.toInt()) }.getOrNull()
    }

    private fun dottedDate(
        text: String,
        today: LocalDate,
    ): LocalDate? {
        val m = DOTTED_DATE.find(text) ?: return null
        val (dayText, monthText, yearText) = m.groupValues.drop(1)
        val day = dayText.toInt()
        val month = monthText.toInt()
        val year =
            when {
                yearText.isEmpty() -> today.year
                yearText.length == 2 -> TWO_DIGIT_YEAR_BASE + yearText.toInt()
                else -> yearText.toInt()
            }
        val parsed = runCatching { LocalDate.of(year, month, day) }.getOrNull()
        return when {
            parsed == null -> null
            yearText.isEmpty() && parsed.isBefore(today) -> parsed.plusYears(1)
            else -> parsed
        }
    }
}
