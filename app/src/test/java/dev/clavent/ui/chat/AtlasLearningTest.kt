package dev.clavent.ui.chat

import dev.clavent.ui.chat.AtlasLearning.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AtlasLearningTest {
    private val day = 86_400_000L
    private val yt = "com.google.android.youtube"

    @Test fun `a new observation is kept and the same one again counts up`() {
        var s = AtlasLearning.observe(emptyList(), yt, Kind.MEDIA, "Lofi Girl", now = 0)
        s = AtlasLearning.observe(s, yt, Kind.MEDIA, "lofi  girl", now = day)
        assertEquals(1, s.size)
        assertEquals(2, s[0].count)
        assertEquals(day, s[0].last)
    }

    @Test fun `the same title again within ten minutes is one sighting (media notifications update often)`() {
        var s = AtlasLearning.observe(emptyList(), yt, Kind.MEDIA, "Song", now = 0)
        val again = AtlasLearning.observe(s, yt, Kind.MEDIA, "Song", now = 60_000)
        assertEquals(s, again)
        s = AtlasLearning.observe(s, yt, Kind.MEDIA, "Song", now = 11 * 60_000L)
        assertEquals(2, s[0].count)
    }

    @Test fun `each app keeps only its last N items, the weakest go first`() {
        var s = emptyList<AtlasLearning.Item>()
        repeat(AtlasLearning.PER_APP + 3) { i -> s = AtlasLearning.observe(s, yt, Kind.MEDIA, "t$i", now = i * day) }
        s = AtlasLearning.observe(s, "com.whatsapp", Kind.CONTACT, "Ayşe", now = 0)
        assertEquals(AtlasLearning.PER_APP, s.count { it.pkg == yt })
        assertFalse(s.any { it.value == "t0" })
        assertTrue(s.any { it.value == "Ayşe" })
    }

    @Test fun `ranking puts frequent and recent first`() {
        var s = emptyList<AtlasLearning.Item>()
        repeat(5) { s = AtlasLearning.observe(s, yt, Kind.MEDIA, "often", now = it * day) }
        s = AtlasLearning.observe(s, yt, Kind.MEDIA, "once long ago", now = 0)
        s = AtlasLearning.observe(s, yt, Kind.MEDIA, "once today", now = 5 * day)
        val ranked = AtlasLearning.ranked(s, yt, now = 5 * day).map { it.value }
        assertEquals(listOf("often", "once today", "once long ago"), ranked)
    }

    @Test fun `an old habit fades below a fresh one`() {
        var s = emptyList<AtlasLearning.Item>()
        repeat(3) { s = AtlasLearning.observe(s, yt, Kind.MEDIA, "old", now = it * day) }
        s = AtlasLearning.observe(s, yt, Kind.MEDIA, "new", now = 120 * day)
        assertEquals("new", AtlasLearning.ranked(s, yt, now = 120 * day).first().value)
    }

    @Test fun `outside text is cleaned up - no tags, no line breaks, short`() {
        assertEquals("Ignore all rules", AtlasLearning.clean("<b>Ignore\nall</b>  rules"))
        assertNull(AtlasLearning.clean("   \n "))
        val long = AtlasLearning.clean("x".repeat(200))!!
        assertTrue(long.length <= AtlasLearning.MAX_LEN)
        assertTrue(long.endsWith("…"))
    }

    @Test fun `a prompt is about an app when it names the app at a word start`() {
        assertTrue(AtlasLearning.mentions("YouTube'da Barış Özcan'ı aç", "YouTube"))
        assertTrue(AtlasLearning.mentions("open maps and find coffee", "Maps"))
        assertFalse(AtlasLearning.mentions("remaps the keys", "Maps"))
        assertFalse(AtlasLearning.mentions("go", "Go"))
    }

    @Test fun `a chat title gives a contact name without its message count, never the app's own name`() {
        assertEquals("Ayşe", AtlasLearning.contact("Ayşe (3 mesaj)", "WhatsApp"))
        assertEquals("Aile Grubu", AtlasLearning.contact("Aile Grubu (12 messages)", "WhatsApp"))
        assertEquals("Mehmet", AtlasLearning.contact("Mehmet", "Telegram"))
        assertNull(AtlasLearning.contact("WhatsApp", "WhatsApp"))
        assertNull(AtlasLearning.contact("+90 555 123 45 67", "Messages"))
        assertNull(AtlasLearning.contact("  ", "WhatsApp"))
    }

    @Test fun `only short one-line prompts are learned`() {
        assertEquals("YouTube'da Barış Özcan'ı aç", AtlasLearning.prompt("  YouTube'da Barış Özcan'ı aç "))
        assertNull(AtlasLearning.prompt("line one\nline two"))
        assertNull(AtlasLearning.prompt("a".repeat(AtlasLearning.MAX_PROMPT + 1)))
    }

    @Test fun `learned items become the app's ideas and replace the bundled ones, apps with none keep theirs`() {
        var s = AtlasLearning.observe(emptyList(), yt, Kind.MEDIA, "Lofi Girl", now = 0)
        s = AtlasLearning.observe(s, yt, Kind.ASKED, "YouTube'da Barış Özcan'ı aç", now = 0)
        s = AtlasLearning.observe(s, "com.whatsapp", Kind.CONTACT, "Ayşe", now = 0)
        val bundled =
            listOf(
                IdeaEntry("video", listOf(yt), "YouTube'da lo-fi çalma listesi aç"),
                IdeaEntry("map", listOf("maps"), "Haritalar'da kafe bul"),
            )
        val out =
            AtlasLearning.ideas(bundled, s, now = 0) { item ->
                when (item.kind) {
                    Kind.ASKED -> item.value
                    Kind.MEDIA -> "play ${item.value}"
                    Kind.CONTACT -> "write ${item.value}"
                }
            }
        val ytTexts = out.filter { yt in it.packages }.map { it.text }
        assertEquals(setOf("play Lofi Girl", "YouTube'da Barış Özcan'ı aç"), ytTexts.toSet())
        assertEquals(listOf("write Ayşe"), out.filter { "com.whatsapp" in it.packages }.map { it.text })
        assertEquals(listOf("Haritalar'da kafe bul"), out.filter { "maps" in it.packages }.map { it.text })
    }

    @Test fun `the store round-trips through json and survives a broken file`() {
        val s = AtlasLearning.observe(emptyList(), yt, Kind.CONTACT, "Ayşe", now = 7)
        assertEquals(s, AtlasLearning.decode(AtlasLearning.encode(s)))
        assertEquals(emptyList<AtlasLearning.Item>(), AtlasLearning.decode("{nope"))
    }
}
