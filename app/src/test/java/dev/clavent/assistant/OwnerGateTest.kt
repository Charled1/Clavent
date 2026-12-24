package dev.clavent.assistant

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0053 (lock screen A): a session opened on the lock screen does nothing personal until the owner proves it. */
class OwnerGateTest {
    private var locked = true
    private var prompts = 0

    private fun gate(timeoutMs: Long = 2_000) = OwnerGate(locked = { locked }, prompt = { prompts++ }, timeoutMs = timeoutMs)

    @Test fun `locked and opened on the lock screen - a non-info tool needs the owner`() {
        val g = gate().apply { arm() }
        assertTrue(g.needsOwner("screen_tap"))
        assertTrue(g.needsOwner("Bash"))
    }

    @Test fun `info tools never need the owner`() {
        val g = gate().apply { arm() }
        assertFalse(g.needsOwner("calendar_events"))
    }

    @Test fun `an unlocked phone never asks`() {
        locked = false
        assertFalse(gate().apply { arm() }.needsOwner("screen_tap"))
    }

    @Test fun `a session not opened on the lock screen never asks`() {
        assertFalse(gate().needsOwner("screen_tap"))
    }

    @Test fun `the owner's fingerprint lets the call through and disarms the gate`() =
        runBlocking {
            val g = gate().apply { arm() }
            val answer = async { g.allow("screen_tap") }
            while (!g.asking.value) yield()
            assertEquals(1, prompts)
            g.ownerPresent()
            assertTrue(answer.await())
            assertFalse(g.armed)
        }

    @Test fun `a cancelled fingerprint refuses and the gate stays armed`() =
        runBlocking {
            val g = gate().apply { arm() }
            val answer = async { g.allow("screen_tap") }
            while (!g.asking.value) yield()
            g.declined()
            assertFalse(answer.await())
            assertTrue(g.armed)
            assertFalse(g.asking.value)
        }

    @Test fun `nobody answering refuses`() =
        runBlocking {
            assertFalse(gate(timeoutMs = 50).apply { arm() }.allow("screen_tap"))
        }

    @Test fun `a locked session's messages carry a note not to share personal things`() {
        val g = gate()
        assertEquals(null, g.lockedNote())
        g.arm()
        val note = g.lockedNote()!!
        assertTrue(note.startsWith("[Bağlam:") && note.endsWith("]\n"))
        locked = false
        assertEquals(null, g.lockedNote())
    }

    @Test fun `while armed the saved PIN never opens the lock`() {
        val g = gate()
        assertTrue(g.mayAutoUnlock())
        g.arm()
        assertFalse(g.mayAutoUnlock())
        g.disarm()
        assertTrue(g.mayAutoUnlock())
    }
}
