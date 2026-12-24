package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** User 2026-12-05: lessons from the instant-fill days are fake; Clavent may delete them (virtual only, never real history). */
class LessonPurgeTest {
    private fun pos(
        id: String,
        kind: Kind,
        openedAt: Long,
        ctx: String? = "c1",
    ) = Position(id, kind, null, "BTCUSDT", Side.LONG, 100.0, 1.0, 95.0, 110.0, openedAt, openedAt, contextId = ctx)

    private fun lesson(
        id: String,
        tradeId: String,
        ctx: String? = "c1",
    ) = Lesson(id, tradeId, Kind.PAPER, "BTCUSDT", "trend", "text", "why", emptyList(), 0L, "", ctx)

    private val positions =
        listOf(
            pos("paper-in", Kind.PAPER, 2_000),
            pos("exp-in", Kind.EXPERIMENT, 2_500),
            pos("shadow-in", Kind.SHADOW, 2_500),
            pos("real-in", Kind.REAL, 2_500),
            pos("paper-before", Kind.PAPER, 500),
            pos("paper-other-account", Kind.PAPER, 2_000, ctx = "c2"),
        )
    private val lessons =
        listOf(
            lesson("l1", "paper-in"),
            lesson("l2", "exp-in"),
            lesson("l3", "real-in"),
            lesson("l4", "paper-before"),
            lesson("l5", "shadow-in"),
        )

    @Test fun `virtual trades in the window and their lessons - real, shadow, older and other accounts stay`() {
        val purge = LessonPurge.plan(positions, lessons, "c1", 1_000, 3_000, LessonPurge.DEFAULT_KINDS, emptySet())
        assertEquals(setOf("paper-in", "exp-in"), purge.positionIds)
        assertEquals(setOf("l1", "l2"), purge.lessonIds)
    }

    @Test fun `shadows only when asked`() {
        val purge = LessonPurge.plan(positions, lessons, "c1", 1_000, 3_000, setOf(Kind.SHADOW), emptySet())
        assertEquals(setOf("shadow-in"), purge.positionIds)
        assertEquals(setOf("l5"), purge.lessonIds)
    }

    @Test fun `single lessons by id, trades untouched`() {
        val purge = LessonPurge.plan(positions, lessons, "c1", null, null, LessonPurge.DEFAULT_KINDS, setOf("l4", "nope"))
        assertTrue(purge.positionIds.isEmpty())
        assertEquals(setOf("l4"), purge.lessonIds)
    }

    @Test fun `real trades are refused`() {
        val error = runCatching { LessonPurge.plan(positions, lessons, "c1", 1_000, 3_000, setOf(Kind.REAL), emptySet()) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }

    @Test fun `the store forgets positions and lessons`() {
        val store = InMemoryFuturesStore()
        positions.forEach(store::savePosition)
        lessons.forEach(store::saveLesson)
        store.deletePositions(setOf("paper-in"))
        store.deleteLessons(setOf("l1"))
        assertTrue(store.positions().none { it.id == "paper-in" })
        assertTrue(store.lessons().none { it.id == "l1" })
        assertEquals(4, store.lessons().size)
    }
}
