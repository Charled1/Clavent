package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LessonTextTest {
    private val now = 1_700_000_000_000L
    private val day = 24 * 60 * 60_000L

    @Test fun `cleaner removes uuids and ISO timestamps and rounds long floats`() {
        val raw =
            "paper-1443bd02-7c1e-4f2a-9b0d-0123456789ab closed 2026-12-05T19:58:00Z " +
                "pnl -15.863924999999982 r -1.0447000000000002 at 10.3649000001"
        val cleaned = LessonText.clean(raw)
        assertFalse(cleaned, cleaned.contains("1443bd02"))
        assertFalse(cleaned, cleaned.contains("2026-12-05T"))
        assertFalse(cleaned, cleaned.contains("15.8639"))
        assertTrue(cleaned, cleaned.contains("-15.86"))
        assertTrue(cleaned, cleaned.contains("-1.04"))
        assertTrue(cleaned, cleaned.contains("10.36"))
    }

    @Test fun `cleaner keeps small prices and a stored summary shortens the display text`() {
        assertTrue(LessonText.clean("price 0.0000123400001").contains("0.00001234"))
        val lesson =
            Lesson(
                "l1", "t1", Kind.PAPER, "BTCUSDT", "trend",
                "raw paper-1443bd02-7c1e-4f2a-9b0d-0123456789ab note at 2026-12-05T10:00:00Z pnl -15.863924999999982",
                "why", emptyList(), now, "m",
            )
        val displayed = lesson.displaySummary()
        assertFalse(displayed, displayed.contains("1443bd02"))
        assertTrue(displayed, displayed.contains("-15.86"))
        val summarized = lesson.copy(summary = "Stop BTC trendinde erken kesildi.")
        assertEquals("Stop BTC trendinde erken kesildi.", summarized.displaySummary())
    }

    private fun position(
        id: String,
        setup: String,
        closedAt: Long,
    ) = Position(
        id = id, kind = Kind.PAPER, proposalId = null, symbol = "BTCUSDT", side = Side.LONG,
        entry = 100.0, qty = 1.0, stop = 95.0, tp = 110.0, openedAt = closedAt, lastCandleTime = closedAt,
        closedAt = closedAt, exit = 110.0, exitReason = ExitReason.TP, pnl = 10.0, r = 1.0, setup = setup,
    )

    @Test fun `evidence counts related trades, their span and confidence`() {
        val lessonAt = now + 14 * day
        val positions =
            listOf(
                position("t1", "trend", now),
                position("t2", "trend", now + 7 * day),
                position("t3", "trend", now + 14 * day),
                position("other", "range", now + 14 * day),
                position("future", "trend", now + 21 * day),
            )
        val lesson =
            Lesson("l1", "t3", Kind.PAPER, "BTCUSDT", "trend", "x", "y", emptyList(), lessonAt, "m")
        val evidence = Lessons.evidence(lesson, positions)
        assertEquals(3, evidence.trades)
        assertEquals(14, evidence.spanDays)
        assertEquals(LessonConfidence.LOW, evidence.confidence)
        val many = positions + (0 until 8).map { position("m$it", "trend", now + it * day) }
        assertEquals(LessonConfidence.HIGH, Lessons.evidence(lesson, many).confidence)
        val five = positions + (0 until 2).map { position("f$it", "trend", now + it * day) }
        assertEquals(LessonConfidence.MEDIUM, Lessons.evidence(lesson, five).confidence)
    }

    @Test fun `usage counts proposals and rule cards once per proposal`() {
        val proposal =
            Proposal(
                "p1", Source.CHAT, "BTCUSDT", Side.LONG, 100.0, 95.0, 110.0, 94.0, "trend", "r",
                emptyList(), emptyMap(), listOf("l1", "l1", "l2"), now, now + 1_000,
                GateResult(true, emptyList(), emptyList(), emptyList(), null), ProposalStatus.OPEN,
            )
        val card = Card.Demote("c1", "L3", lessonsUsed = listOf("l1"))
        val counts = LessonUsage.counts(listOf(proposal), listOf(card))
        assertEquals(2, counts["l1"])
        assertEquals(1, counts["l2"])
        assertEquals(null, counts["l3"])
    }
}
