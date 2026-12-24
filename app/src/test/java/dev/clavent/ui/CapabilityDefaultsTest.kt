package dev.clavent.ui

import dev.clavent.engine.Capability
import dev.clavent.engine.ProviderSpec
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilityDefaultsTest {
    private fun spec(url: String) = ProviderSpec("p", "P", url, ProviderSpec.API_CHAT, listOf("chat"))

    @Test fun openAiNamesAreOfferedOnlyByOpenAi() {
        val google = spec("https://generativelanguage.googleapis.com/v1beta/openai")
        val openAi = spec("https://api.openai.com/v1")
        Capability.entries.forEach { capability ->
            assertFalse(offersCapabilityModel(google, capability, capability.defaultModel, emptyList()))
            assertTrue(offersCapabilityModel(openAi, capability, capability.defaultModel, emptyList()))
        }
    }

    @Test fun listedModelsAreOfferedEverywhere() {
        val google = spec("https://generativelanguage.googleapis.com/v1beta/openai")
        val listed = listOf("gemini-embedding-001")
        assertTrue(offersCapabilityModel(google, Capability.EMBEDDING, "gemini-embedding-001", listed))
        assertFalse(offersCapabilityModel(google, Capability.EMBEDDING, "other", listed))
    }
}

class AssignedRoutesTest {
    @Test fun stalePicksShowAsThePhonePath() {
        val primary = dev.clavent.engine.DshRoute("opengo", "chat")
        val picks =
            dev.clavent.engine.CapabilityPicks(
                speechToText = dev.clavent.engine.CapabilityPick("opengo", "whisper-1"),
                embedding = dev.clavent.engine.CapabilityPick("opengo", "gemini-embedding-2"),
            )
        val routes = assignedRoutes(primary, null, picks) { _, pick -> pick.model != "whisper-1" }
        assertFalse(dev.clavent.engine.ModelFeature.STT in routes)
        assertTrue(routes[dev.clavent.engine.ModelFeature.EMBEDDING]?.model == "gemini-embedding-2")
    }
}
