package dev.clavent.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotifyPolicyTest {
    private fun rule(
        id: String,
        kind: SuggestionKind,
    ) = Suggestion.Rule(id, kind, "s")

    private val bill = rule("bill:a:d", SuggestionKind.BILL)
    private val bill2 = rule("bill:b:d", SuggestionKind.BILL)
    private val missed = rule("missed:1:d", SuggestionKind.MISSED_CALL)

    private fun pick(
        current: List<Suggestion>,
        sent: Set<String> = emptySet(),
        dismissed: Set<String> = emptySet(),
        showing: Boolean = false,
        enabled: Boolean = true,
    ) = NotifyPolicy.pick(current, sent, { it in dismissed }, showing, enabled)

    @Test fun repeatedLaterActionsShiftOnlyThatHourAndNeverOverridePreferences() {
        val day = java.time.LocalDate.of(2026, 12, 20)
        val days = (1L..3L).map { day.minusDays(it).toString() }.toSet()
        val hours = mapOf(SuggestionTiming.key(bill.kind, 8) to days)

        fun picks(
            hour: Int,
            quiet: Boolean = false,
            enabled: Boolean = true,
        ) = NotifyPolicy.pick(
            listOf(bill).filterNot {
                SuggestionTiming.deferred(hours[SuggestionTiming.key(it.kind, hour)].orEmpty(), day)
            },
            emptySet(),
            { false },
            false,
            enabled && !quiet,
        )
        assertTrue(picks(8).isEmpty())
        assertEquals(listOf(bill), picks(9))
        assertTrue(picks(9, quiet = true).isEmpty())
        assertTrue(picks(9, enabled = false).isEmpty())
        assertTrue(!SuggestionTiming.deferred(days, day.plusDays(15)))
    }

    @Test fun only_urgent_kinds() {
        val others =
            listOf(
                rule("morning:d", SuggestionKind.MORNING),
                rule("messages:x:d", SuggestionKind.MESSAGES),
                rule("day:d", SuggestionKind.DAY_SUMMARY),
                rule("automation:first", SuggestionKind.FIRST_AUTOMATION),
                Suggestion.Claude("claude:1", "t", "a", "p"),
            )
        assertEquals(listOf(bill), pick(others + bill))
    }

    @Test fun max_two_per_day() {
        assertEquals(2, pick(listOf(bill, bill2, missed)).size)
        assertEquals(1, pick(listOf(bill, bill2, missed), sent = setOf("x")).size)
        assertTrue(pick(listOf(bill, bill2, missed), sent = setOf("x", "y")).isEmpty())
    }

    @Test fun never_twice() = assertEquals(listOf(bill2), pick(listOf(bill, bill2), sent = setOf(bill.id)))

    @Test fun skips_dismissed() = assertEquals(listOf(missed), pick(listOf(bill, missed), dismissed = setOf(bill.id)))

    @Test fun silent_when_showing_or_off() {
        assertTrue(pick(listOf(bill), showing = true).isEmpty())
        assertTrue(pick(listOf(bill), enabled = false).isEmpty())
    }

    @Test fun notification_line_is_generic() {
        assertEquals(
            WidgetLine.Res(R.string.widget_sugg_bill),
            NotifyPolicy.notificationLine(Suggestion.Rule("bill:x:d", SuggestionKind.BILL, "Enerjisa — 412 TL")),
        )
        assertEquals(
            WidgetLine.Res(R.string.widget_sugg_missed),
            NotifyPolicy.notificationLine(Suggestion.Rule("missed:1:d", SuggestionKind.MISSED_CALL, "Annem")),
        )
    }

    @Test fun seen_while_showing_never_notified() {
        assertEquals(
            setOf(bill.id, missed.id),
            NotifyPolicy.seenNow(listOf(bill, missed, rule("morning:d", SuggestionKind.MORNING)), appShowing = true),
        )
        assertTrue(NotifyPolicy.seenNow(listOf(bill), appShowing = false).isEmpty())
        assertEquals(
            listOf(missed),
            NotifyPolicy.pick(listOf(bill, missed), emptySet(), { false }, false, true, seenToday = setOf(bill.id)),
        )
    }

    @Test fun failed_send_does_not_use_quota() {
        assertTrue(NotifyPolicy.countsTowardQuota(sentOk = true, notificationsEnabled = true))
        assertTrue(!NotifyPolicy.countsTowardQuota(sentOk = false, notificationsEnabled = true))
        assertTrue(!NotifyPolicy.countsTowardQuota(sentOk = true, notificationsEnabled = false))
    }
}
