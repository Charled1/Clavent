package dev.clavent.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SuggestionLearningTest {
    private val today = LocalDate.of(2026, 11, 14)

    @Test fun sameHourDismissalsAllowLaterRefresh() {
        var json: String? = null
        for (day in 3L downTo 1L) json = SuggestionLearning.record(json, "tip", LearnEvent.DISMISSED, today.minusDays(day), 9)
        assertEquals(setOf("tip"), SuggestionLearning.restingAt(json, today, 9))
        assertTrue(SuggestionLearning.restingAt(json, today, 10).isEmpty())
    }

    private fun events(vararg e: Triple<String, LearnEvent, LocalDate>): String? = e.fold(null as String?) { json, (type, ev, day) -> SuggestionLearning.record(json, type, ev, day) }

    private fun dismiss(
        daysAgo: Long,
        type: String = "MESSAGES",
    ) = Triple(type, LearnEvent.DISMISSED, today.minusDays(daysAgo))

    @Test fun three_dismissals_no_use_suppresses() = assertEquals(setOf("MESSAGES"), SuggestionLearning.suppressed(events(dismiss(3), dismiss(2), dismiss(1)), today))

    @Test fun a_use_resets() =
        assertTrue(
            SuggestionLearning.suppressed(
                events(dismiss(3), dismiss(2), dismiss(2), Triple("MESSAGES", LearnEvent.USED, today.minusDays(1))),
                today,
            ).isEmpty(),
        )

    @Test fun old_dismissals_dont_count() = assertTrue(SuggestionLearning.suppressed(events(dismiss(10), dismiss(9), dismiss(8)), today).isEmpty())

    @Test fun suppression_ends_after_7_days() =
        // Three dismissals within a week, the last one 7 days ago: the week of rest is over.
        assertTrue(SuggestionLearning.suppressed(events(dismiss(9), dismiss(8), dismiss(7)), today).isEmpty())

    @Test fun suppression_lasts_week_after_last_dismissal() = assertEquals(setOf("MESSAGES"), SuggestionLearning.suppressed(events(dismiss(8), dismiss(7), dismiss(6)), today))

    @Test fun bill_and_missed_never_learned() {
        assertNull(SuggestionLearning.typeOf(Suggestion.Rule("bill:x:d", SuggestionKind.BILL, "x")))
        assertNull(SuggestionLearning.typeOf(Suggestion.Rule("missed:1:d", SuggestionKind.MISSED_CALL, "x")))
        assertEquals("MESSAGES", SuggestionLearning.typeOf(Suggestion.Rule("messages:a:d", SuggestionKind.MESSAGES, "a")))
        assertEquals("claude", SuggestionLearning.typeOf(Suggestion.Claude("c1", "t", "a", "p")))
    }

    @Test fun shown_counted_once_per_day() {
        val json = events(Triple("MORNING", LearnEvent.SHOWN, today), Triple("MORNING", LearnEvent.SHOWN, today))
        assertEquals(1, SuggestionLearning.count(json, "MORNING", LearnEvent.SHOWN))
    }

    @Test fun events_older_than_14_days_dropped() {
        val json = events(dismiss(20), Triple("MESSAGES", LearnEvent.SHOWN, today))
        assertEquals(0, SuggestionLearning.count(json, "MESSAGES", LearnEvent.DISMISSED))
    }

    @Test fun corrupt_json_is_empty() = assertTrue(SuggestionLearning.suppressed("{bozuk", today).isEmpty())
}
