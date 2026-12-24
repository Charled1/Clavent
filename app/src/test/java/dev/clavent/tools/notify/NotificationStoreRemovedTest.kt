package dev.clavent.tools.notify

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationStoreRemovedTest {
    private fun n(
        key: String,
        t: Long = 1_000,
    ) = NotificationEntry(key, "com.whatsapp", "Ali", "selam", t)

    @Test fun added_is_posted_until_removed() {
        val s = NotificationStore()
        s.add(n("k1"))
        assertTrue(s.isPosted("k1"))
        s.markRemoved("k1")
        assertFalse(s.isPosted("k1"))
    }

    @Test fun reposting_the_same_key_makes_it_posted_again() {
        val s = NotificationStore()
        s.add(n("k1"))
        s.markRemoved("k1")
        s.add(n("k1", t = 2_000))
        assertTrue(s.isPosted("k1"))
    }

    @Test fun restored_entries_are_not_known_to_be_posted() {
        val s = NotificationStore()
        s.restore(listOf(n("old")))
        assertFalse(s.isPosted("old"))
    }
}
