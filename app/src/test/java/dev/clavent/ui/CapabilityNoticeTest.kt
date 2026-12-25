package dev.clavent.ui

import dev.clavent.engine.CapabilityFailure
import dev.clavent.engine.CapabilityResult
import dev.clavent.engine.ModelCheckFailure
import dev.clavent.engine.ModelCheckResult
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilityNoticeTest {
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
