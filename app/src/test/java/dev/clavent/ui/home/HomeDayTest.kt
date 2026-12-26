package dev.clavent.ui.home

import dev.clavent.automation.AgentTask
import dev.clavent.automation.Trigger
import dev.clavent.tools.calendar.CalEvent
import dev.clavent.ui.chat.ThreadEvent
import dev.clavent.ui.chat.ThreadPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** What the home page says about the day (maketler-8): the headline, the two lanes and the one question. */
class HomeDayTest {
    private val now = ZonedDateTime.of(2026, 12, 23, 9, 14, 0, 0, ZoneOffset.UTC)

    private fun at(
        h: Int,
        m: Int = 0,
    ) = now.toLocalDate().atTime(h, m).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun event(
        title: String,
        from: Long,
        to: Long,
        allDay: Boolean = false,
    ) = CalEvent(title, from, to, allDay, null, 1L)

    private fun reminder(
        time: String,
        text: String = "Call mother",
        enabled: Boolean = true,
    ) = AgentTask(id = time, name = text, prompt = text, trigger = Trigger("daily", time = time), enabled = enabled, remindOnly = true)

    @Test fun `the next appointment ends the free time`() {
        val events = listOf(event("Dentist", at(16, 30), at(17)), event("Team", at(10), at(11)))
        assertEquals(DayState.FreeUntil(LocalTime.of(10, 0), "Team"), dayState(events, emptyList(), now))
    }

    @Test fun `a running appointment wins over the next one, and the one that ends last is named`() {
        val events = listOf(event("Team", at(9), at(10)), event("Workshop", at(8), at(12)), event("Dentist", at(16), at(17)))
        assertEquals(DayState.Busy(LocalTime.of(12, 0), "Workshop"), dayState(events, emptyList(), now))
    }

    @Test fun `an appointment that began yesterday or ends tomorrow is still told in today's hours`() {
        val overnight = event("Night shift", at(9) - DAY, at(10))
        assertEquals(DayState.Busy(LocalTime.of(10, 0), "Night shift"), dayState(listOf(overnight), emptyList(), now))
        assertEquals(0f, dayLane(listOf(overnight), emptyList(), now).single().from)
        val late = event("Trip", at(22), at(6) + DAY)
        assertEquals(24f, dayLane(listOf(late), emptyList(), now).single().to)
    }

    @Test fun `without a next appointment the next reminder is told`() {
        assertEquals(
            DayState.Reminder(LocalTime.of(18, 30), "Call mother"),
            dayState(emptyList(), listOf(reminder("18:30"), reminder("08:00"), reminder("12:00", enabled = false)), now),
        )
    }

    @Test fun `a finished day, an empty day and an unread calendar are three different things`() {
        assertEquals(DayState.Over, dayState(listOf(event("Team", at(8), at(9))), emptyList(), now))
        assertEquals(DayState.Empty, dayState(emptyList(), emptyList(), now))
        assertEquals(DayState.Unknown, dayState(null, emptyList(), now))
        assertEquals("a birthday does not fill the hours", DayState.Empty, dayState(listOf(event("Birthday", at(0), at(23), allDay = true)), emptyList(), now))
    }

    @Test fun `the user's lane holds appointments and reminders in order`() {
        val lane = dayLane(listOf(event("Team", at(10), at(11))), listOf(reminder("18:30"), reminder("08:00")), now)
        assertEquals(listOf(8f, 10f, 18.5f), lane.map { it.from })
        assertEquals(listOf(null, 11f, null), lane.map { it.to })
    }

    @Test fun `the agent's lane is counted by what happened, not by what is planned`() {
        val work =
            listOf(
                ThreadEvent(at(7, 30), "Morning", ThreadPhase.DONE),
                ThreadEvent(at(8), "Parcel", ThreadPhase.ATTENTION),
                ThreadEvent(at(9, 10), "Bills", ThreadPhase.RUNNING),
                ThreadEvent(at(11), "Water", ThreadPhase.PLANNED),
                ThreadEvent(at(10), "Parcel", ThreadPhase.PLANNED),
            )
        val told = dayWork(work, ZoneOffset.UTC)
        assertEquals(1, told.done)
        assertEquals(1, told.stuck)
        assertEquals("Bills", told.running)
        assertEquals(LocalTime.of(10, 0) to "Parcel", told.next)
        assertEquals(7.5f, told.marks.first().hour)
        assertEquals(DayWork(), dayWork(emptyList(), ZoneOffset.UTC))
    }

    @Test fun `the axis starts at six unless something happened earlier`() {
        assertEquals(6, axisStart(listOf(7.5f, 10f), 9.2f))
        assertEquals(3, axisStart(listOf(3.4f, 10f), 9.2f))
        assertEquals("the user looks at three in the morning", 3, axisStart(emptyList(), 3.9f))
    }

    @Test fun `the present hour never strikes a lane's name through`() {
        assertEquals("early: right of the line", 28f, laneNameAt(now = 20f, edge = 4f, width = 30f, gap = 8f))
        assertEquals("later: at the edge", 4f, laneNameAt(now = 60f, edge = 4f, width = 30f, gap = 8f))
    }

    @Test fun `names that would run into each other are left out, the earlier one stays`() {
        val spots = laneLabels(listOf(10f to 60f, 50f to 60f, 200f to 80f), width = 260f, gap = 8f)
        assertEquals(listOf(10f, null, 180f), spots)
        assertEquals("a name wider than the line is cut by the drawing, not moved out of it", listOf(0f), laneLabels(listOf(40f to 400f), 260f, 8f))
    }

    @Test fun `one question at a time, the most binding first`() {
        fun ask(kind: AskKind) = HomeAsk("$kind", kind, "$kind", null, "yes")
        val all = AskKind.entries.reversed().map(::ask)
        assertEquals(AskKind.WAITING, firstAsk(all)?.kind)
        assertEquals(AskKind.GOAL, firstAsk(all.filter { it.kind != AskKind.WAITING })?.kind)
        assertNull(firstAsk(emptyList()))
        assertEquals("a suggestion is an offer, not a question", 1, questionCount(listOf(ask(AskKind.GOAL), ask(AskKind.SUGGESTION), ask(AskKind.HINT))))
    }

    @Test fun `Turkish hours take the ending of the last spoken number`() {
        val to =
            mapOf("10:00" to "10:00'a", "09:15" to "09:15'e", "07:20" to "07:20'ye", "18:30" to "18:30'a", "06:00" to "06:00'ya", "08:50" to "08:50'ye", "13:00" to "13:00'e", "00:00" to "00:00'a", "12:40" to "12:40'a", "12:09" to "12:09'a")
        to.forEach { (clock, word) -> assertEquals(word, hourTo(LocalTime.parse(clock), clock, turkish = true)) }
        val on = mapOf("10:00" to "10:00'da", "09:15" to "09:15'te", "07:20" to "07:20'de", "13:00" to "13:00'te", "12:40" to "12:40'ta", "16:00" to "16:00'da", "08:50" to "08:50'de")
        on.forEach { (clock, word) -> assertEquals(word, hourAt(LocalTime.parse(clock), clock, turkish = true)) }
        assertEquals("10:00", hourTo(LocalTime.of(10, 0), "10:00", turkish = false))
    }

    @Test fun `the first six areas are shown and the rest is one tap away`() {
        val on = setOf("budget", "futures", "health", "sports", "tasks", "lists", "memory", "goals")
        val shown = homeAreas(on)
        assertEquals(listOf("budget", "futures", "health", "sports", "goals", "tasks"), shown)
        assertTrue(homeAreas(emptySet()).isEmpty())
    }

    private companion object {
        const val DAY = 86_400_000L
    }
}
