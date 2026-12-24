package dev.clavent.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProactiveFeedTest {
    @get:Rule val tmp = TemporaryFolder()

    private val day = 24 * 60 * 60 * 1000L
    private var now = 100 * day

    private fun feed() = ProactiveFeed(tmp.root) { now }

    private fun card(
        id: String,
        at: Long = now,
        route: Route = Route.FEED,
        kind: String = Kinds.UNREAD,
    ) = ProactiveCard(id, CardSource.RULE, kind, "t", "b", null, at, route)

    @Test fun same_id_is_added_once() {
        val f = feed()
        assertTrue(f.add(card("a")))
        assertFalse(f.add(card("a")))
        assertEquals(1, f.cards.value.size)
    }

    @Test fun drop_route_is_never_stored() {
        val f = feed()
        assertFalse(f.add(card("a", route = Route.DROP)))
        assertTrue(f.cards.value.isEmpty())
    }

    @Test fun newest_first_and_at_most_200() {
        val f = feed()
        (0 until 201).forEach { f.add(card("c$it", at = now - day + it)) }
        assertEquals(200, f.cards.value.size)
        assertEquals("c200", f.cards.value.first().id)
        assertFalse(f.has("c0"))
    }

    @Test fun cards_older_than_14_days_drop_on_load() {
        feed().apply {
            add(card("old", at = now - 15 * day))
            add(card("new", at = now - day))
        }
        assertEquals(listOf("new"), feed().cards.value.map { it.id })
    }

    @Test fun dismissed_card_hides_but_is_remembered() {
        val f = feed()
        f.add(card("a"))
        f.dismiss("a")
        assertTrue(f.cards.value.isEmpty())
        assertTrue(f.has("a"))
        assertFalse(feed().add(card("a")))
    }

    @Test fun mute_survives_a_new_instance() {
        feed().mute(Kinds.CAMPAIGN)
        assertEquals(setOf(Kinds.CAMPAIGN), feed().muted())
        feed().unmute(Kinds.CAMPAIGN)
        assertTrue(feed().muted().isEmpty())
    }

    @Test fun unseen_count_clears_when_seen() {
        val f = feed()
        f.add(card("a"))
        f.add(card("b"))
        assertEquals(2, f.unseenCount())
        f.markAllSeen()
        assertEquals(0, f.unseenCount())
    }

    @Test fun corrupt_file_starts_empty_and_keeps_a_backup() {
        File(tmp.root, "feed.json").writeText("{not json")
        assertTrue(feed().cards.value.isEmpty())
        assertTrue(File(tmp.root, "feed.json.bak").exists())
    }
}
