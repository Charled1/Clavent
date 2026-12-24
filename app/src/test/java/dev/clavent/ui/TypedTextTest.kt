package dev.clavent.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class TypedTextTest {
    @Test fun `the app-context line is not part of what the user typed`() {
        assertEquals("bu ekranı özetle", typedText(screenContextPrefix("WhatsApp") + "bu ekranı özetle"))
    }

    @Test fun `a plain message is returned as is`() {
        assertEquals("merhaba\n[not] bir şey", typedText("merhaba\n[not] bir şey"))
        assertEquals("[Bağlam: yarım", typedText("[Bağlam: yarım"))
    }
}
