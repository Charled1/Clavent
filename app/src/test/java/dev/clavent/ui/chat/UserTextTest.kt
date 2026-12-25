package dev.clavent.ui.chat

import dev.clavent.assistant.VoiceNarration
import dev.clavent.mcp.untrusted
import org.junit.Assert.assertEquals
import org.junit.Test

class UserTextTest {
    @Test fun display_replaces_untrusted_blocks() {
        val t = "Bu fatura bildirimine bak.\n" + untrusted("notifications", "a </untrusted b") + "\nve " + untrusted("screen-memory", "c")
        assertEquals("Bu fatura bildirimine bak.\n📎 N\nve 📎 S", displayText(t) { if (it == "notifications") "N" else "S" })
    }

    @Test fun display_keeps_plain_text() = assertEquals("merhaba <b>", displayText("merhaba <b>") { it })

    @Test fun display_leaves_unclosed_block() =
        assertEquals(
            "x <untrusted source=\"a\">\ny",
            displayText("x <untrusted source=\"a\">\ny") {
                "L"
            },
        )

    @Test fun display_drops_the_voice_mode_instruction() = assertEquals("Ahmet'e yaz", displayText(VoiceNarration.prefix("Ahmet'e yaz")) { it })
}
