package dev.clavent.proactive

import org.junit.Assert.assertEquals
import org.junit.Test

class ProactiveWhyTest {
    private val createdAt = 1_700_000_000_000L

    private fun card(
        source: CardSource,
        route: Route,
    ) = ProactiveCard("c1", source, Kinds.UNREAD, "t", "b", null, createdAt, route)

    @Test fun `a rule card kept in the feed only explains detector, feed and time`() {
        val lines = ProactiveWhy.lines(card(CardSource.RULE, Route.FEED))
        assertEquals(
            listOf(WhyFact.LOCAL_DETECTOR, WhyFact.FEED_ONLY, WhyFact.CREATED),
            lines.map { it.fact },
        )
        assertEquals(listOf(createdAt, createdAt, createdAt), lines.map { it.createdAtMs })
    }

    @Test fun `a task card that was notified explains task, notification and time`() {
        val lines = ProactiveWhy.lines(card(CardSource.TASK, Route.NOTIFY))
        assertEquals(
            listOf(WhyFact.SCHEDULED_TASK, WhyFact.NOTIFIED, WhyFact.CREATED),
            lines.map { it.fact },
        )
    }

    @Test fun `a dropped card carries no delivery line`() {
        val lines = ProactiveWhy.lines(card(CardSource.RULE, Route.DROP))
        assertEquals(
            listOf(WhyFact.LOCAL_DETECTOR, WhyFact.CREATED),
            lines.map { it.fact },
        )
    }
}
