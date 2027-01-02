package dev.clavent.proactive

import dev.clavent.tools.notify.NotificationEntry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FollowUpTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun duplicatesAndDismissalsStayOutOfTheFeed() {
        val entry = NotificationEntry("private-key", "org.work", "Urgent", "Please review the report", 10)
        val hits =
            Detectors.notificationCandidates(
                listOf(
                    entry,
                    entry.copy(postTime = 15),
                    entry.copy(key = "low", title = "News"),
                    entry.copy(key = "code", text = "Respond with 982374"),
                ),
                0,
            )
        val hit = hits.single()
        assertEquals(Kinds.FOLLOW_UP, hit.kind)
        assertNull(hit.excerpt)
        assertFalse("private-key" in hit.id)
        val feed = ProactiveFeed(tmp.root) { 20L }
        val card = ProactiveCard(hit.id, CardSource.RULE, hit.kind, "Review", "", null, 15L, Route.FEED)
        assertTrue(feed.add(card))
        feed.dismiss(hit.id, explicit = true)
        assertFalse(ProactiveFeed(tmp.root) { 21L }.add(card))
    }
}
