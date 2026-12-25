package dev.clavent.ui

import dev.clavent.engine.Capability
import dev.clavent.engine.DshRoute
import dev.clavent.engine.ModelFeature
import dev.clavent.engine.ModelProfile
import dev.clavent.engine.Support
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class Capability41Test {
    private val vision = ModelFeature.VISION

    private fun candidate(
        model: String,
        profile: ModelProfile = ModelProfile(),
    ) = ProfileModel(DshRoute("p", model), "Provider", "https://example.org/v1", profile)

    @Test fun splitAndRecommend() {
        val unknown = candidate("custom")
        val blocked = candidate("gpt-4o", ModelProfile(overrides = mapOf(vision to false)))
        val family = candidate("gemini-pro")
        val tested = candidate("tested", ModelProfile(probes = mapOf(vision to true)))
        val all = listOf(unknown, blocked, family, tested)
        val sections = profileSections(all, vision)
        assertEquals(listOf(unknown), sections[Support.UNKNOWN])
        assertEquals(listOf(blocked), sections[Support.NO])
        assertEquals(listOf(tested, family), sections[Support.YES])
        assertEquals(tested.route, recommendations(all)[PickerTarget.Vision])
        assertFalse(PickerTarget.Vision in recommendations(listOf(unknown, blocked)))
    }

    @Test fun profileRowsHideSilentSpeech() {
        val chat = candidate("custom")
        val rows = profileFeatures(chat)
        assertFalse(ModelFeature.STT in rows)
        assertFalse(ModelFeature.TTS in rows)
        assertEquals(
            listOf(
                ModelFeature.CHAT,
                ModelFeature.TOOLS,
                vision,
                ModelFeature.EMBEDDING,
                ModelFeature.REASONING,
                ModelFeature.IMAGE,
                ModelFeature.VIDEO,
            ),
            rows,
        )
        val speech =
            candidate("whisper-1", ModelProfile(advertised = mapOf(ModelFeature.STT to true), specialist = true))
        assertEquals(ModelFeature.STT, profileFeatures(speech).last())
    }

    @Test fun requiresToolsAndCompatibleApi() {
        val chatOnly = candidate("chat", ModelProfile(advertised = mapOf(ModelFeature.CHAT to true)))
        val embedding = candidate("text-embedding-3-small")
        val picksWithoutSupport = recommendations(listOf(chatOnly, embedding.copy(chatApi = false)))
        assertEquals(emptyMap<PickerTarget, DshRoute>(), picksWithoutSupport)
        val mini = candidate("gpt-4o-mini")
        val picks = recommendations(listOf(candidate("gpt-4o"), mini, embedding))
        assertEquals(mini.route, picks[PickerTarget.Light])
        assertEquals("gpt-4o", picks[PickerTarget.Main]?.model)
        assertEquals(embedding.route, picks[PickerTarget.CapabilityKind(Capability.EMBEDDING)])
    }
}
