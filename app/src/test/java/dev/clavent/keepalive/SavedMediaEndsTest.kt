package dev.clavent.keepalive

import dev.clavent.futures.FuturesSettingsTest
import dev.clavent.tools.media.MediaEnd
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The addresses the agent learned stay after a restart (ADR-0114). */
class SavedMediaEndsTest {
    private val prefs = FuturesSettingsTest.FakePrefs()
    private val end =
        MediaEnd(
            provider = "acme",
            kind = "image",
            models = listOf("paint-*"),
            url = "https://api.acme.ai/make",
            body = Json.parseToJsonElement("""{"text":"{prompt}","model":"{model}"}""").jsonObject,
            result = "out",
        )

    @Test fun `saved ends are there after a restart and the newest replaces the old one`() {
        val proven = mutableListOf<MediaEnd>()
        SavedMediaEnds(prefs) { proven += it }.apply {
            save(end)
            save(end.copy(url = "https://api.acme.ai/v2/make", provenAt = 5))
        }
        assertEquals("https://api.acme.ai/v2/make", SavedMediaEnds(prefs).all().single().url)
        assertEquals("only a proven one is reported", 1, proven.size)
    }

    @Test fun `one is removed by its name or by a model it serves`() {
        val store = SavedMediaEnds(prefs)
        store.save(end)
        assertFalse(store.remove("acme", "video", "paint-1"))
        assertTrue(store.remove("acme", "image", "paint-1"))
        store.save(end)
        assertTrue(store.remove("acme", "image", "paint-*"))
        assertTrue(SavedMediaEnds(prefs).all().isEmpty())
    }

    @Test fun `an unreadable value is an empty list`() {
        prefs.values["ends"] = "carrier-pigeon"
        assertTrue(SavedMediaEnds(prefs).all().isEmpty())
    }
}
