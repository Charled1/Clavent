package dev.clavent.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HealthTest {
    private val ok = HealthInputs(engineReady = true, accessibility = true, privileged = true, notificationListener = true, batteryUnrestricted = true)

    @Test fun `all ok gives no banner`() {
        assertNull(Health.top(ok))
        assertEquals(emptyList<HealthIssue>(), Health.issues(ok))
    }

    @Test fun `priority engine before accessibility before privileged before listener before battery`() {
        val bad = HealthInputs(engineReady = false, accessibility = false, privileged = false, notificationListener = false, batteryUnrestricted = false)
        assertEquals(
            listOf(HealthIssue.ENGINE, HealthIssue.ACCESSIBILITY, HealthIssue.PRIVILEGED, HealthIssue.LISTENER, HealthIssue.BATTERY),
            Health.issues(bad),
        )
        assertEquals(HealthIssue.ENGINE, Health.top(bad))
    }

    @Test fun `shizuku dropping alone flags privileged only`() {
        assertEquals(HealthIssue.PRIVILEGED, Health.top(ok.copy(privileged = false)))
        assertEquals(listOf(HealthIssue.PRIVILEGED), Health.issues(ok.copy(privileged = false)))
    }

    @Test fun `enabled but unbound accessibility is not an off problem`() {
        val suspended = ok.copy(accessibility = false, a11ySuspended = true)
        assertEquals(emptyList<HealthIssue>(), Health.issues(suspended))
        assertEquals(
            listOf(HealthIssue.ACCESSIBILITY),
            Health.issues(ok.copy(accessibility = false)).filter { it == HealthIssue.ACCESSIBILITY },
        )
    }
}
