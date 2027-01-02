package dev.clavent.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** The habit detector's thresholds: distinct days, time clustering, weekday split, suppression, rate limit. */
class HabitDetectorTest {
    private val zone: ZoneId = ZoneId.of("Europe/Istanbul")
    private val now: ZonedDateTime = ZonedDateTime.of(2026, 12, 14, 12, 0, 0, 0, zone)
    private val today: LocalDate = now.toLocalDate()
    private val pkg = "com.example.mail"

    private fun at(
        date: LocalDate,
        hour: Int,
        minute: Int,
    ): Long = date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun proposal(
        key: String,
        occurrences: Int = 4,
    ) = HabitProposal(
        key = key,
        kind = HabitKind.APP_OPEN,
        subject = pkg,
        time = "08:00",
        weekdaysOnly = true,
        occurrences = occurrences,
        distinctDays = 4,
        sample = pkg,
    )

    @Test fun `an app opened at the same time on four weekdays becomes a proposal`() {
        val events =
            listOf(
                HabitEvent(pkg, at(LocalDate.of(2026, 12, 7), 8, 0)),
                HabitEvent(pkg, at(LocalDate.of(2026, 12, 8), 8, 5)),
                HabitEvent(pkg, at(LocalDate.of(2026, 12, 9), 7, 55)),
                HabitEvent(pkg, at(LocalDate.of(2026, 12, 10), 8, 2)),
                HabitEvent(pkg, at(LocalDate.of(2026, 12, 11), 8, 10)),
            )
        val found =
            HabitDetector.detect(HabitSignals(foreground = events), now)
        assertEquals(1, found.size)
        val p = found.single()
        assertEquals("app:$pkg", p.key)
        assertEquals(HabitKind.APP_OPEN, p.kind)
        assertEquals("08:00", p.time)
        assertTrue(p.weekdaysOnly)
        assertEquals(5, p.occurrences)
        assertEquals(5, p.distinctDays)
    }

    @Test fun `the proposed hour can be read by the task on an Arabic phone`() {
        val before = java.util.Locale.getDefault()
        java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-EG"))
        try {
            val events = (7..11).map { HabitEvent(pkg, at(LocalDate.of(2026, 12, it), 8, 0)) }
            assertEquals("08:00", HabitDetector.detect(HabitSignals(foreground = events), now).single().time)
        } finally {
            java.util.Locale.setDefault(before)
        }
    }

    @Test fun `three days are not enough for an app pattern and scattered times never cluster`() {
        val threeDays =
            listOf(
                HabitEvent(pkg, at(LocalDate.of(2026, 12, 7), 8, 0)),
                HabitEvent(pkg, at(LocalDate.of(2026, 12, 8), 8, 1)),
                HabitEvent(pkg, at(LocalDate.of(2026, 12, 9), 7, 59)),
            )
        assertTrue(HabitDetector.detect(HabitSignals(foreground = threeDays), now).isEmpty())
        val scattered =
            listOf(
                HabitEvent(pkg, at(LocalDate.of(2026, 12, 7), 8, 0)),
                HabitEvent(pkg, at(LocalDate.of(2026, 12, 8), 12, 0)),
                HabitEvent(pkg, at(LocalDate.of(2026, 12, 9), 16, 0)),
                HabitEvent(pkg, at(LocalDate.of(2026, 12, 10), 20, 0)),
            )
        assertTrue(HabitDetector.detect(HabitSignals(foreground = scattered), now).isEmpty())
    }

    @Test fun `a weekend-only app pattern is a daily proposal, not a weekday one`() {
        val events =
            listOf(
                HabitEvent(pkg, at(LocalDate.of(2026, 12, 5), 10, 0)),
                HabitEvent(pkg, at(LocalDate.of(2026, 12, 6), 10, 3)),
                HabitEvent(pkg, at(LocalDate.of(2026, 12, 12), 9, 58)),
                HabitEvent(pkg, at(LocalDate.of(2026, 12, 13), 10, 1)),
            )
        val p = HabitDetector.detect(HabitSignals(foreground = events), now).single()
        assertEquals("10:00", p.time)
        assertTrue(!p.weekdaysOnly)
    }

    @Test fun `a repeated chat request on three days becomes a proposal with its own text`() {
        val chats =
            listOf(
                HabitEvent("Fatura kontrol et", at(LocalDate.of(2026, 12, 7), 9, 0)),
                HabitEvent("fatura  kontrol et", at(LocalDate.of(2026, 12, 9), 9, 10)),
                HabitEvent("FATURA KONTROL ET", at(LocalDate.of(2026, 12, 11), 8, 50)),
            )
        val found = HabitDetector.detect(HabitSignals(chats = chats), now)
        assertEquals(1, found.size)
        assertEquals(HabitKind.CHAT_REQUEST, found.single().kind)
        assertEquals("09:00", found.single().time)
        assertEquals(3, found.single().distinctDays)
        val twoDays = chats.take(2)
        assertTrue(HabitDetector.detect(HabitSignals(chats = twoDays), now).isEmpty())
    }

    @Test fun `audit lines parse to tool runs and a repeated tool becomes a proposal`() {
        fun line(
            date: LocalDate,
            hour: Int,
            minute: Int,
        ): String {
            val instant = Instant.ofEpochMilli(at(date, hour, minute))
            return "$instant dsh session=s1 tool=budget_status ALLOW via=user detail=durum"
        }

        val lines =
            listOf(
                line(LocalDate.of(2026, 12, 7), 10, 0),
                line(LocalDate.of(2026, 12, 8), 10, 5),
                line(LocalDate.of(2026, 12, 9), 9, 55),
                line(LocalDate.of(2026, 12, 10), 10, 2),
                "not a log line at all",
                "2026-12-10T07:00:00Z some free text without a tool",
            )
        val events = HabitDetector.parseAuditTools(lines)
        assertEquals(4, events.size)
        assertTrue(events.all { it.key == "budget_status" })
        val found = HabitDetector.detect(HabitSignals(auditLines = lines), now)
        assertEquals(1, found.size)
        assertEquals(HabitKind.TOOL_RUN, found.single().kind)
        assertEquals("tool:budget_status", found.single().key)
    }

    @Test fun `an existing task already covering the pattern suppresses it`() {
        val events =
            (7..10).map { HabitEvent(pkg, at(LocalDate.of(2026, 12, it), 8, 0)) }
        assertTrue(
            HabitDetector.detect(
                HabitSignals(foreground = events, existingPackages = setOf(pkg)),
                now,
            ).isEmpty(),
        )
        val chats =
            listOf(
                HabitEvent("Fatura kontrol et", at(LocalDate.of(2026, 12, 7), 9, 0)),
                HabitEvent("Fatura kontrol et", at(LocalDate.of(2026, 12, 9), 9, 0)),
                HabitEvent("Fatura kontrol et", at(LocalDate.of(2026, 12, 11), 9, 0)),
            )
        assertTrue(
            HabitDetector.detect(
                HabitSignals(chats = chats, existingPrompts = listOf("Her sabah fatura kontrol et lütfen")),
                now,
            ).isEmpty(),
        )
    }

    @Test fun `pickNew honours the one-a-day limit, snoozes, never and accepted`() {
        val first = proposal("app:a", occurrences = 9)
        val second = proposal("app:b", occurrences = 5)
        val shownToday = HabitMemory(lastShownDate = today.toString())
        assertNull(HabitDetector.pickNew(listOf(first, second), shownToday, today))
        val snoozed = HabitMemoryCodec.snoozed(HabitMemory(), first.key, today)
        assertEquals(second, HabitDetector.pickNew(listOf(first, second), snoozed, today))
        assertEquals(second, HabitDetector.pickNew(listOf(first, second), snoozed, today.plusDays(1)))
        assertEquals(first, HabitDetector.pickNew(listOf(first, second), snoozed, today.plusDays(7)))
        val never = HabitMemoryCodec.never(HabitMemory(), first.key)
        assertEquals(second, HabitDetector.pickNew(listOf(first, second), never, today))
        val accepted = HabitMemoryCodec.accepted(HabitMemory(neverKeys = setOf(first.key)), second.key)
        assertNull(HabitDetector.pickNew(listOf(first, second), accepted, today))
    }

    @Test fun `memory updates stamp, snooze a week and forget expired snoozes`() {
        val shown = HabitMemoryCodec.shown(HabitMemory(), today)
        assertEquals(today.toString(), shown.lastShownDate)
        val snoozed = HabitMemoryCodec.snoozed(shown, "app:a", today)
        assertEquals(today.plusDays(7).toString(), snoozed.snoozedUntil["app:a"])
        val pruned = HabitMemoryCodec.shown(snoozed, today.plusDays(8))
        assertTrue(pruned.snoozedUntil.isEmpty())
        val roundTrip = HabitMemoryCodec.decode(HabitMemoryCodec.encode(snoozed))
        assertEquals(snoozed, roundTrip)
        assertEquals(HabitMemory(), HabitMemoryCodec.decode("not json"))
        assertEquals(HabitMemory(), HabitMemoryCodec.decode(null))
    }
}
