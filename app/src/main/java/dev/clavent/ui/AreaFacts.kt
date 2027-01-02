package dev.clavent.ui

import dev.clavent.ledger.LedgerEntry
import dev.clavent.social.Post
import dev.clavent.social.PostState
import dev.clavent.tools.calendar.CalEvent
import java.time.Instant

/** One line of an area: what, and when or how much. */
internal data class AreaRow(
    val what: String,
    val side: String,
)

/** The week of posting as the record has it. */
internal data class PostWeek(
    val sent: Int,
    val next: Post?,
    val yours: Int,
)

private const val WEEK_MS = 7 * 86_400_000L
private const val SHOWN = 4

internal fun postWeek(
    posts: List<Post>,
    now: Long,
) = PostWeek(
    posts.count { p -> p.state == PostState.SENT && (p.done ?: p.at) in now - WEEK_MS..now },
    posts.filter { it.state == PostState.WAITING || it.state == PostState.TOLD }.minByOrNull { it.at },
    posts.count { it.state == PostState.READY || it.state == PostState.ASKING },
)

/** What the area's crew did last, newest first; a look that changed nothing is told only when there is nothing else. */
internal fun lastWork(
    entries: List<LedgerEntry>,
    crew: List<String>,
): List<LedgerEntry> {
    val mine = entries.filter { it.who in crew && !it.refused }.sortedByDescending { it.at }
    return mine.filterNot { it.looked }.ifEmpty { mine }.take(SHOWN)
}

/** The day's appointments that are not over yet; one that lasts the whole day has no hour. */
internal fun restOfDay(
    events: List<CalEvent>,
    now: Long,
    clock: (Instant) -> String,
    wholeDay: String,
): List<AreaRow> = events.filter { it.allDay || it.end > now }.sortedBy { it.begin }.take(SHOWN).map { AreaRow(it.title, if (it.allDay) wholeDay else clock(Instant.ofEpochMilli(it.begin))) }
