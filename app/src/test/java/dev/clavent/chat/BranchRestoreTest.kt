package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/** A failed edit/retry (fork) gives the typed text back to the composer instead of losing it. */
class BranchRestoreTest {
    @Test fun `an empty composer gets the typed text back`() {
        assertEquals("merhaba", restoredDraft(current = "", typed = "merhaba"))
    }

    @Test fun `text typed since then is kept, the lost text is added below it`() {
        assertEquals("yeni\n\nmerhaba", restoredDraft(current = "yeni", typed = "merhaba"))
    }

    @Test fun `nothing typed leaves the composer as it is`() {
        assertEquals("yeni", restoredDraft(current = "yeni", typed = "  "))
    }
}
