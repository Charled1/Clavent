package dev.clavent.tools.calendar

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ErrorCode
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.failed
import java.time.Instant
import java.time.ZoneId

/**
 * When the user is free, and nothing else: another area (a match, a trip) may plan around the calendar without hearing
 * what stands in it.
 */
class CalendarFreeTool(
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    /** What is answered without calendar access; the phone asks for it with a card in the chat. */
    private val noAccess: suspend () -> ToolResult = { ToolResult("The calendar cannot be read, so it is not known whether the user is free.", Effect.NEEDS_USER) },
    /** The events between two moments; null without calendar access. */
    private val between: (Instant, Instant) -> List<CalEvent>?,
) : SimpleTool(
        "calendar_free",
        "calendar",
        Risk.READ,
        "Tells whether the user is free between two moments: only the taken times, never titles, places or people. Use it to fit " +
            "a match, a trip or a reminder into the day. from, to: yyyy-MM-dd HH:mm, or yyyy-MM-dd for whole days; at most $MOST_DAYS days.\n" +
            "Policy: read runs directly.",
        {
            string("from", "yyyy-MM-dd HH:mm or yyyy-MM-dd", required = true)
            string("to", "Same format; a day without an hour is taken to its end", required = true)
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val z = zone()
        val from = calendarMoment(args.reqStr("from"), late = false, z)
        val to = calendarMoment(args.reqStr("to"), late = true, z)
        if (from == null || to == null || to <= from) return failed(ErrorCode.INVALID_ARGUMENT, "from and to are yyyy-MM-dd HH:mm or yyyy-MM-dd, and to is later")
        if (to - from > MOST_DAYS * DAY_MS) return failed(ErrorCode.INVALID_ARGUMENT, "at most $MOST_DAYS days at a time")
        val events =
            between(Instant.ofEpochMilli(from), Instant.ofEpochMilli(to))
                ?: return noAccess()
        val busy = CalendarClash.busy(events, from, to)
        return ToolResult(if (busy.isEmpty()) "FREE the whole time." else "BUSY: ${CalendarClash.words(busy, z)}. Free otherwise.", Effect.NO_CHANGE)
    }

    private companion object {
        const val MOST_DAYS = 31
        const val DAY_MS = 86_400_000L
    }
}
