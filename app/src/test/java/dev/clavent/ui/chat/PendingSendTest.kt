package dev.clavent.ui.chat

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A10: a next-step chip ("Daha kısa anlat") was sent three times by stray taps; it now waits, ignores repeats and can be undone. */
class PendingSendTest {
    @Test fun repeatedTapsSendOnceAfterTheWait() =
        runBlocking {
            val sent = mutableListOf<String>()
            val p = PendingSend(this, 200) { sent += it }
            assertTrue(p.tap("Daha kısa anlat"))
            assertFalse(p.tap("Daha kısa anlat"))
            assertEquals("Daha kısa anlat", p.pending.value)
            assertTrue(sent.isEmpty())
            delay(400)
            assertEquals(listOf("Daha kısa anlat"), sent)
            assertNull(p.pending.value)
        }

    @Test fun undoBeforeTheWaitSendsNothing() =
        runBlocking {
            val sent = mutableListOf<String>()
            val p = PendingSend(this, 200) { sent += it }
            p.tap("Daha kısa anlat")
            p.undo()
            delay(400)
            assertTrue(sent.isEmpty())
            assertNull(p.pending.value)
        }
}
