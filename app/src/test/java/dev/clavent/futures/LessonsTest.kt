package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class LessonsTest {
    private val now = Instant.parse("2026-11-26T12:00:00Z").toEpochMilli()
    private val day = 24 * 60 * 60_000L

    private fun lesson(
        id: String,
        kind: Kind = Kind.PAPER,
        symbol: String = "BTCUSDT",
        setup: String = "trend devamı",
        tags: List<String> = emptyList(),
        createdAt: Long = now,
    ) = Lesson(id, "trade-$id", kind, symbol, setup, "lesson", "why", tags, createdAt, "market")

    @Test fun `lesson ranking prefers same symbol and setup and decays with age`() {
        val exact = lesson("exact", tags = listOf("momentum"))
        val symbolOnly = lesson("symbol", setup = "reversal")
        val oldExact = lesson("old", tags = listOf("momentum"), createdAt = now - 120 * day)
        val unrelated = lesson("other", symbol = "ETHUSDT", setup = "range", createdAt = now - 180 * day)
        val ranked = Lessons.rank(listOf(unrelated, oldExact, symbolOnly, exact), "BTCUSDT", "trend devamı", setOf("momentum"), now)
        assertEquals("exact", ranked.first().id)
        assertTrue(ranked.indexOf(exact) < ranked.indexOf(oldExact))
        assertTrue(ranked.indexOf(symbolOnly) < ranked.indexOf(unrelated))
    }

    @Test fun `real lessons outrank equal paper lessons`() {
        val paper = lesson("paper", kind = Kind.PAPER)
        val real = lesson("real", kind = Kind.REAL)
        val ranked = Lessons.rank(listOf(paper, real), "BTCUSDT", "trend devamı", emptySet(), now)
        assertEquals("real", ranked.first().id)
    }

    @Test fun `rank respects the requested limit`() {
        val all = listOf(lesson("a"), lesson("b"), lesson("c"))
        assertEquals(setOf("a", "b", "c"), Lessons.rank(all, "BTCUSDT", "trend devamı", emptySet(), now, limit = 3).map { it.id }.toSet())
        assertEquals(2, Lessons.rank(all, "BTCUSDT", "trend devamı", emptySet(), now, limit = 2).size)
        assertEquals(0, Lessons.rank(all, "BTCUSDT", "trend devamı", emptySet(), now, limit = 0).size)
    }
}
