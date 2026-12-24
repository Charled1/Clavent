package dev.clavent.engine

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelProfileTest {
    private val vision = ModelFeature.VISION

    @Test fun evidenceAndCache() {
        val profile = ModelProfile(advertised = mapOf(vision to false), contextTokens = 8192)
        assertEquals(Support.NO, profile.resolve("gemini-pro", vision).state)
        assertEquals(Evidence.KNOWN_FAMILY, ModelProfile().resolve("gemini-pro", vision).source)
        val tested = profile.copy(probes = mapOf(vision to true))
        assertEquals(Evidence.LIVE_PROBE, tested.resolve("other", vision).source)
        val manual = tested.copy(overrides = mapOf(vision to false))
        val restored = Json.decodeFromString<ModelProfile>(Json.encodeToString(manual))
        assertEquals(manual, restored)
        assertEquals(Finding(Support.NO, Evidence.USER_OVERRIDE), restored.resolve("other", vision))
        assertEquals(Support.UNKNOWN, ModelProfile().resolve("other", vision).state)
    }

    @Test fun endpointPath() {
        assertFalse(nonStandardPath("https://example.org/v1/"))
        assertTrue(nonStandardPath("https://example.org/api/v1"))
    }

    @Test fun listingKeepsSpecialistsOutsideChat() {
        val text =
            """{"data":[{"id":"vector","type":"embedding"},""" +
                """{"id":"x","context_length":8192,"input_modalities":["text"]}]}"""
        val result = ModelDiscovery().listing(Json.parseToJsonElement(text) as kotlinx.serialization.json.JsonObject)
        assertEquals(listOf("x"), result.models)
        assertEquals(8192, result.profiles["x"]?.contextTokens)
        assertEquals(true, result.profiles["vector"]?.advertised?.get(ModelFeature.EMBEDDING))
    }

    @Test fun visionUsesSyntheticInput() {
        listOf(ProviderSpec.API_CHAT, ProviderSpec.API_ANTHROPIC, ProviderSpec.API_RESPONSES).forEach {
            val body = Json.parseToJsonElement(visionBody(it, "test\"id"))
            assertTrue(body.toString().contains("iVBOR"))
        }
    }

    @Test fun picturesAndVideosAreToldApart() {
        fun says(
            model: String,
            feature: ModelFeature,
        ) = ModelProfile().resolve(model, feature).state
        listOf("gpt-image-2", "black-forest-labs/flux.1-schnell", "gemini-nano-banana-3", "seedream-5", "grok-imagine-image").forEach {
            assertEquals(it, Support.YES, says(it, ModelFeature.IMAGE))
            assertEquals(it, Support.NO, says(it, ModelFeature.VIDEO))
        }
        listOf("sora-2", "google/veo-3.1-fast", "grok-imagine-video", "wan-2.6-image-to-video").forEach {
            assertEquals(it, Support.YES, says(it, ModelFeature.VIDEO))
            assertEquals(it, Support.NO, says(it, ModelFeature.IMAGE))
        }
        listOf("gpt-5.5", "claude-opus-5", "deepseek-chat").forEach {
            assertEquals(it, Support.NO, says(it, ModelFeature.IMAGE))
            assertEquals(it, Support.NO, says(it, ModelFeature.VIDEO))
        }
        assertEquals(Support.UNKNOWN, says("something-new", ModelFeature.IMAGE))
    }

    @Test fun whatTheProviderSaysAModelGivesBackDecides() {
        fun profile(text: String) =
            ModelDiscovery().listing(Json.parseToJsonElement("""{"data":[$text]}""") as kotlinx.serialization.json.JsonObject)
        val both = profile("""{"id":"both","architecture":{"output_modalities":["text","image"]}}""")
        assertEquals(Support.YES, both.profiles.getValue("both").resolve("both", ModelFeature.IMAGE).state)
        assertEquals(listOf("both"), both.models)
        val film = profile("""{"id":"m1","output_modalities":["video"]}""").profiles.getValue("m1")
        assertEquals(Support.YES, film.resolve("m1", ModelFeature.VIDEO).state)
        assertEquals(Support.NO, film.resolve("m1", ModelFeature.IMAGE).state)
        assertTrue(film.specialist)
        val zen = profile("""{"id":"m2","type":"video"}""").profiles.getValue("m2")
        assertEquals(Support.YES, zen.resolve("m2", ModelFeature.VIDEO).state)
    }
}
