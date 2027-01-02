package dev.clavent.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A setting comes by itself when the user passed over the same kind twice, and only once. */
class SettingMomentsTest {
    @get:Rule val tmp = TemporaryFolder()

    private var clock = 1_000L

    private fun card(
        id: String,
        kind: String = "uyku",
    ) = ProactiveCard(id = id, source = CardSource.entries.first(), prompt = null, kind = kind, title = "Bu gece erken yat", body = "", createdAt = clock++, route = Route.FEED)

    @Test fun `twice passed asks once, keeping starts the count again, stopping ends it`() {
        val feed = ProactiveFeed(tmp.root) { clock }
        repeat(6) { feed.add(card("a$it")) }
        feed.dismiss("a0", explicit = true)
        assertNull(feed.tired())
        feed.dismiss("a1")
        assertNull("housekeeping is no answer", feed.tired())
        feed.dismiss("a2", explicit = true)
        assertEquals("uyku", feed.tired()?.kind)
        feed.keep("uyku")
        assertNull(feed.tired())
        feed.dismiss("a3", explicit = true)
        feed.dismiss("a4", explicit = true)
        assertEquals("uyku", ProactiveFeed(tmp.root) { clock }.tired()?.kind)
        feed.mute("uyku")
        assertNull(feed.tired())
    }
}
