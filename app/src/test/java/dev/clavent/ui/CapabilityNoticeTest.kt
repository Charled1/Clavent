package dev.clavent.ui

import dev.clavent.engine.CapabilityFailure
import dev.clavent.engine.CapabilityResult
import dev.clavent.engine.DshRoute
import dev.clavent.engine.ModelCheckFailure
import dev.clavent.engine.ModelCheckResult
import dev.clavent.engine.ModelFeature
import dev.clavent.engine.ModelProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilityNoticeTest {
    private val endpoint = "https://example.org/v1"

    private fun candidate(model: String) = ProfileModel(DshRoute("p", model), "Provider", endpoint, ModelProfile())

    @Test fun visionNoticeNamesOnlyTheAssignedModel() {
        val flash = candidate("deepseek-v4.1-flash")
        val assigned = DshRoute("p", "hydrogen")
        assertNull(profileNotice(listOf(flash), assigned, ModelFeature.VISION))
        assertEquals(flash, profileNotice(listOf(flash), flash.route, ModelFeature.VISION))
    }

    @Test fun visionNoticeSuggestsACandidateOnlyWhenNothingIsAssigned() {
        val flash = candidate("deepseek-v4.1-flash")
        assertEquals(flash, profileNotice(listOf(flash), null, ModelFeature.VISION))
        assertNull(profileNotice(listOf(flash), null, ModelFeature.EMBEDDING))
    }

    @Test fun missingEndpointMeansTheModelLacksTheCapability() {
        assertTrue(CapabilityResult.Failed(CapabilityFailure.HTTP, 404).unsupported())
        assertTrue(CapabilityResult.Failed(CapabilityFailure.HTTP, 400).unsupported())
        assertTrue(CapabilityResult.Failed(CapabilityFailure.UNSUPPORTED).unsupported())
        assertFalse(CapabilityResult.Failed(CapabilityFailure.HTTP, 500).unsupported())
        assertFalse(CapabilityResult.Failed(CapabilityFailure.AUTH, 401).unsupported())
        assertFalse(CapabilityResult.Failed(CapabilityFailure.QUOTA, 429).unsupported())
        assertTrue(ModelCheckResult.Failed(ModelCheckFailure.HTTP, 404).unsupported())
        assertFalse(ModelCheckResult.Failed(ModelCheckFailure.NETWORK).unsupported())
    }
}
