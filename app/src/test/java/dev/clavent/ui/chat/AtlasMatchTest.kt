package dev.clavent.ui.chat

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertEquals
import org.junit.Test

/** The app a typed text names, in Turkish or without its letters. */
class AtlasMatchTest {
    private val labels =
        listOf(
            "Mesajlar",
            "Fotoğraflar",
            "Takvim",
            "Hesap",
            "Hesap Makinesi",
            "Işıklar",
            "Ev",
        )

    @Test fun theEmojiComesFromTheNameThenFromTheKind() {
        assertEquals("📅", AtlasMatch.emoji("Google Takvim", -1))
        assertEquals("📅", AtlasMatch.emoji("Calendar", -1))
        assertEquals("🎵", AtlasMatch.emoji("Some player", ApplicationInfo.CATEGORY_AUDIO))
        assertEquals("✨", AtlasMatch.emoji("Something", -1))
    }

    @Test fun typedAppNameLightsThatApp() {
        assertEquals(1, AtlasMatch.find("Fotoğraflar'da dünden bir kare bul", labels))
        assertEquals(0, AtlasMatch.find("mesaj yazmak istiyorum", labels))
        assertEquals(0, AtlasMatch.find("Mesajlar", labels))
        assertEquals(2, AtlasMatch.find("takvimime bak", labels))
    }

    @Test fun longestMatchWinsAndTiesGoToTheFirstApp() {
        assertEquals(4, AtlasMatch.find("hesap makinesi ile %18 kdv", labels))
        assertEquals(3, AtlasMatch.find("hesap aç", labels))
    }

    @Test fun turkishCasingIsHandled() {
        assertEquals(5, AtlasMatch.find("IŞIK aç", labels))
        assertEquals(5, AtlasMatch.find("ısıklar söndü", labels))
        assertEquals("ışık", AtlasMatch.trLower("IŞIK"))
        assertEquals("istanbul", AtlasMatch.trLower("İSTANBUL"))
    }

    @Test fun asciiFoldedTypingStillMatches() {
        assertEquals(1, AtlasMatch.find("fotograf ara", labels))
        assertEquals(5, AtlasMatch.find("isiklar", labels))
        assertEquals("fotograflar", AtlasMatch.fold("FOTOĞRAFLAR"))
    }

    @Test fun noMatchGivesNoPrimaryNode() {
        assertEquals(-1, AtlasMatch.find("", labels))
        assertEquals(-1, AtlasMatch.find("   ", labels))
        assertEquals(-1, AtlasMatch.find("bilinmeyen bir şey yaz", labels))
        assertEquals(-1, AtlasMatch.find("mesaj", emptyList()))
    }

    @Test fun prototypeAliasesIncludeIntentsAndFoldedTurkish() {
        assertEquals(2, AtlasMatch.find("toplantımı göster", labels))
        assertEquals(4, AtlasMatch.find("KDV bul", labels))
        assertEquals(1, AtlasMatch.find("yarın yagmur var mı", listOf("Maps", "Hava Durumu")))
        assertEquals(1, AtlasMatch.find("Wi-Fi aç", listOf("Takvim", "Ayarlar")))
    }
}
