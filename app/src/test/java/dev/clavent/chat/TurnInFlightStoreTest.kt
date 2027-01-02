package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The turn-in-flight record: written when a turn starts, cleared when it ends, survives a process death. */
class TurnInFlightStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun deferSurvivesRestartAndCompletionClearsIt() {
        val store = TurnInFlightStore(dir())
        store.mark("chat", "m", 123)
        assertTrue(store.defer("chat", 456))
        assertEquals(456L, TurnInFlightStore(dir()).find("chat")?.deferredUntil)
        store.clear("chat")
        assertNull(store.find("chat"))
        assertTrue(!store.defer("chat", 789))
    }

    @Test fun remindersShowOnceAndRespectDeferralsAcrossRestart() {
        val store = TurnInFlightStore(dir())
        for (id in listOf("done", "busy", "later", "open", "open")) store.mark(id, "m", 100)
        store.clear("done")
        store.defer("later", 500)
        val reopened = TurnInFlightStore(dir())
        assertEquals(setOf("open"), reopened.due(499, setOf("busy")))
        assertEquals(setOf("open", "later"), reopened.due(500, setOf("busy")))
    }

    private fun dir() = File(tmp.root, "turn-in-flight")

    @Test fun markSurvivesARestartForTheRightChatOnly() {
        val store = TurnInFlightStore(dir())
        store.mark("chat-a", "m1", 1234L)
        store.mark("chat-b", null, 5678L)

        val after = TurnInFlightStore(dir()) // the app was restarted: nothing in memory
        assertEquals(TurnInFlight("chat-a", "m1", 1234L), after.find("chat-a"))
        assertEquals(TurnInFlight("chat-b", null, 5678L), after.find("chat-b"))
        assertNull(after.find("chat-c"))
        assertEquals(setOf("chat-a", "chat-b"), after.leftover().map { it.sessionId }.toSet())
    }

    @Test fun clearRemovesOnlyThatChatsRecord() {
        val store = TurnInFlightStore(dir())
        store.mark("chat-a", "m1", 1L)
        store.mark("chat-b", "m2", 2L)

        store.clear("chat-a")
        assertNull(store.find("chat-a"))
        assertEquals(TurnInFlight("chat-b", "m2", 2L), store.find("chat-b"))

        store.clear("chat-a") // clearing twice is a no-op
        store.clear("never-marked")
        assertEquals(listOf("chat-b"), store.leftover().map { it.sessionId })
    }

    @Test fun markOverwritesTheSameChatsRecord() {
        val store = TurnInFlightStore(dir())
        store.mark("chat-a", null, 10L)
        store.mark("chat-a", "m9", 20L)
        assertEquals(TurnInFlight("chat-a", "m9", 20L), store.find("chat-a"))
        assertEquals(1, store.leftover().size)
    }

    @Test fun invalidSessionIdsAreNeverStored() {
        val store = TurnInFlightStore(dir())
        store.mark("", "m1", 1L)
        store.mark(".", "m1", 1L)
        store.mark("..", "m1", 1L)
        store.mark("../escape", "m1", 1L)
        store.mark("a/b", "m1", 1L)
        assertTrue(store.leftover().isEmpty())
        assertNull(store.find("../escape"))
        assertTrue("nothing escaped the store dir", !File(tmp.root, "escape.turn").exists())
    }

    @Test fun corruptRecordIsIgnoredNotFatal() {
        val store = TurnInFlightStore(dir())
        store.mark("chat-a", "m1", 1L)
        File(dir(), "chat-a.turn").writeText("not-a-number\nm1\n")

        assertNull(store.find("chat-a"))
        assertTrue(store.leftover().isEmpty())
    }

    @Test fun recordNeverContainsMessageText() {
        val store = TurnInFlightStore(dir())
        store.mark("chat-a", "m1", 42L)
        val stored = File(dir(), "chat-a.turn").readText()
        assertTrue(stored.contains("42"))
        assertTrue(stored.contains("m1"))
        assertEquals(2, stored.lines().count { it.isNotBlank() })
    }
}
