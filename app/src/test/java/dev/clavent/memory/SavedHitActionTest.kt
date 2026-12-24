package dev.clavent.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Tapping a search hit on the Memory page opens what it found. */
class SavedHitActionTest {
    private fun hit(
        kind: SavedKind,
        id: String?,
    ) = SavedHit(kind, "t", "s", null, id)

    @Test fun `a memory opens its editor and a list opens on the lists screen`() {
        assertEquals(HitAction.OpenMemory("m1"), hitAction(hit(SavedKind.MEMORY, "m1")))
        assertEquals(HitAction.OpenList("l1"), hitAction(hit(SavedKind.LIST, "l1")))
    }

    @Test fun `screens and summaries expand in place`() {
        assertEquals(HitAction.Expand, hitAction(hit(SavedKind.SCREEN, null)))
        assertEquals(HitAction.Expand, hitAction(hit(SavedKind.SUMMARY, null)))
        assertEquals(HitAction.Expand, hitAction(hit(SavedKind.LIST, null)))
    }

    @Test fun `a list to open is handed over once`() {
        val open = PendingOpen()
        open.offer("l1")
        assertEquals("l1", open.take())
        assertNull(open.take())
    }
}
