package dev.clavent.selfadb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SelfAdbLinkTest {
    @Test fun `only ASCII digits are accepted from a pairing code`() {
        assertEquals("123456", sanitizePairingCode("123456"))
        assertEquals("123456", sanitizePairingCode(" 123-456 "))
        // Arabic-Indic digits satisfy Char.isDigit but adbd compares ASCII, so they must not survive.
        assertEquals("", sanitizePairingCode("١٢٣٤٥٦"))
        assertEquals("42", sanitizePairingCode("٤4x2"))
    }

    @Test fun `a code submitted outside PAIRING is ignored`() {
        // The singleton starts UNPAIRED and nothing in this test (or configure) has opened an entry.
        assertFalse(SelfAdbLink.state.value == SelfAdbState.PAIRING)
        assertFalse(SelfAdbLink.submitPairingCode("123456"))
    }
}
