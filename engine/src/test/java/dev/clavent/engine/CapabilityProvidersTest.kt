package dev.clavent.engine

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ROADMAP 3b-3 (capability providers): speech, reading aloud and memory search each resolve to the
 * provider the user picked — or to the on-phone local path, which is the default and the fallback
 * whenever a remote pick is missing, unusable or fails.
 */
class CapabilityProvidersTest {
    private val pick = CapabilityPick("prov-a", "model-a")

    @Test fun `no pick resolves to the local path`() {
        assertEquals(CapabilityRoute.Local, resolveCapability(null) { true })
        assertEquals(CapabilityRoute.Local, resolveCapability(CapabilityPick("", "model-a")) { true })
        assertEquals(CapabilityRoute.Local, resolveCapability(CapabilityPick("prov-a", " ")) { true })
    }

    @Test fun `a usable pick resolves to that provider`() {
        assertEquals(CapabilityRoute.Remote(pick), resolveCapability(pick) { true })
    }

    @Test fun `an unusable pick falls back to the local path`() {
        assertEquals(CapabilityRoute.Local, resolveCapability(pick) { false })
    }

    @Test fun `cleaning trims a pick and drops blanks`() {
        assertEquals(pick, cleanCapabilityPick(CapabilityPick(" prov-a ", " model-a ")))
        assertNull(cleanCapabilityPick(null))
        assertNull(cleanCapabilityPick(CapabilityPick(" ", "model-a")))
        assertNull(cleanCapabilityPick(CapabilityPick("prov-a", "")))
    }

    @Test fun `each capability has an on-phone default model suggestion`() {
        assertEquals("whisper-1", Capability.SPEECH_TO_TEXT.defaultModel)
        assertEquals("tts-1", Capability.TEXT_TO_SPEECH.defaultModel)
        assertEquals("text-embedding-3-small", Capability.EMBEDDING.defaultModel)
    }

    @Test fun `a remote success never runs the local path`() =
        runBlocking {
            var localRan = false
            val out =
                withCapabilityFallback(CapabilityRoute.Remote(pick), remote = { "remote" }, local = {
                    localRan = true
                    "local"
                })
            assertEquals("remote", out)
            assertEquals(false, localRan)
        }

    @Test fun `a remote failure falls back to the local path`() =
        runBlocking {
            val nullOut =
                withCapabilityFallback<String>(CapabilityRoute.Remote(pick), remote = { null }, local = { "local" })
            assertEquals("local", nullOut)
            val thrownOut =
                withCapabilityFallback(
                    CapabilityRoute.Remote(pick),
                    remote = { error("provider down") },
                    local = { "local" },
                )
            assertEquals("local", thrownOut)
        }

    @Test fun `the local route runs only the local path`() =
        runBlocking {
            var remoteRan = false
            val out =
                withCapabilityFallback(CapabilityRoute.Local, remote = {
                    remoteRan = true
                    "remote"
                }, local = { "local" })
            assertEquals("local", out)
            assertEquals(false, remoteRan)
        }

    @Test fun `picks round-trip through the codec and back`() {
        val picks =
            CapabilityPicks(
                speechToText = CapabilityPick("prov-a", "whisper-1"),
                embedding = CapabilityPick("prov-b", "text-embedding-3-small"),
            )
        val restored = CapabilityPicksCodec.decode(CapabilityPicksCodec.encode(picks))
        assertEquals(picks, restored)
        assertEquals(CapabilityPick("prov-a", "whisper-1"), restored.pick(Capability.SPEECH_TO_TEXT))
        assertNull(restored.pick(Capability.TEXT_TO_SPEECH))
        assertEquals(CapabilityPick("prov-b", "text-embedding-3-small"), restored.pick(Capability.EMBEDDING))
    }

    @Test fun `an unreadable or blank saved pick falls back to on-phone defaults`() {
        assertEquals(CapabilityPicks(), CapabilityPicksCodec.decode(null))
        assertEquals(CapabilityPicks(), CapabilityPicksCodec.decode(""))
        assertEquals(CapabilityPicks(), CapabilityPicksCodec.decode("carrier-pigeon"))
        assertEquals(CapabilityPicks(), CapabilityPicksCodec.decode("""{"speechToText":{"provider":" "}}"""))
    }

    @Test fun `saved picks are cleaned on the way in`() {
        val restored =
            CapabilityPicksCodec.decode(
                """{"textToSpeech":{"provider":" prov-x ","model":" tts-1 "}}""",
            )
        assertEquals(CapabilityPick("prov-x", "tts-1"), restored.pick(Capability.TEXT_TO_SPEECH))
        assertTrue(restored.pick(Capability.SPEECH_TO_TEXT) == null)
    }

    @Test fun `image generation has a default model suggestion and picks round-trip`() {
        assertEquals("gpt-image-1", Capability.IMAGE.defaultModel)
        val picks =
            CapabilityPicks(
                image = CapabilityPick("prov-img", "gpt-image-1"),
            )
        val restored = CapabilityPicksCodec.decode(CapabilityPicksCodec.encode(picks))
        assertEquals(picks, restored)
        assertEquals(CapabilityPick("prov-img", "gpt-image-1"), restored.pick(Capability.IMAGE))
        assertNull(restored.pick(Capability.SPEECH_TO_TEXT))
    }

    @Test fun `saved picks without an image entry decode to no image pick`() {
        val restored =
            CapabilityPicksCodec.decode(
                """{"speechToText":{"provider":"prov-a","model":"whisper-1"}}""",
            )
        assertEquals(CapabilityPick("prov-a", "whisper-1"), restored.pick(Capability.SPEECH_TO_TEXT))
        assertNull(restored.pick(Capability.IMAGE))
        val withImage = restored.with(Capability.IMAGE, CapabilityPick("prov-img", "gpt-image-1"))
        assertEquals(CapabilityPick("prov-img", "gpt-image-1"), withImage.pick(Capability.IMAGE))
        assertNull(withImage.with(Capability.IMAGE, null).pick(Capability.IMAGE))
    }

    @Test fun `a video pick is stored beside the picture pick`() {
        val picks = CapabilityPicks().with(Capability.IMAGE, pick).with(Capability.VIDEO, CapabilityPick(" grok ", "film "))
        val back = CapabilityPicksCodec.decode(CapabilityPicksCodec.encode(picks))
        assertEquals(CapabilityPick("grok", "film"), back.pick(Capability.VIDEO))
        assertEquals(pick, back.pick(Capability.IMAGE))
    }
}
