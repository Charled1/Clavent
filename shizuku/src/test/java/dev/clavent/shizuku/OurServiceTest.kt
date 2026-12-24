package dev.clavent.shizuku

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The enabled-list can hold one service in two spellings; both must be recognized or the binding churns. */
class OurServiceTest {
    private val component = "dev.clavent/dev.clavent.tools.screen.PhoneAccessibilityService"

    @Test fun `both spellings of our service are recognized`() {
        assertTrue(isOurService("dev.clavent/dev.clavent.tools.screen.PhoneAccessibilityService", component))
        assertTrue(isOurService("dev.clavent/.tools.screen.PhoneAccessibilityService", component))
    }

    @Test fun `other services are left alone`() {
        assertFalse(isOurService("io.github.jackwener.dsh/.service.DshAccessibilityService", component))
        assertFalse(isOurService("dev.clavent/dev.clavent.SomeOtherService", component))
        assertFalse(isOurService("dev.clavent.tools.screen.PhoneAccessibilityService", component)) // no package prefix: not an entry
    }
}
