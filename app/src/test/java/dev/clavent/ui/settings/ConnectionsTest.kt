package dev.clavent.ui.settings

import dev.clavent.settings.HealthInputs
import dev.clavent.setup.SetupInputs
import dev.clavent.setup.SetupStep
import dev.clavent.setup.ShizukuSetup
import dev.clavent.setup.setupView
import dev.clavent.ui.setup.linkState
import dev.clavent.ui.setup.setupSentence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionsTest {
    private val fine = HealthInputs(engineReady = true, accessibility = true, privileged = true, notificationListener = true, batteryUnrestricted = true)

    @Test fun `nothing is cut while everything answers`() {
        assertEquals(emptyList<Way>(), cutWays(fine))
    }

    @Test fun `what matters most is cut first`() {
        assertEquals(listOf(Way.CHANGE, Way.LIVE), cutWays(fine.copy(privileged = false, batteryUnrestricted = false)))
        assertEquals(Way.THINK, cutWays(HealthInputs(false, false, false, false, false, false)).first())
    }

    @Test fun `accessibility held by another tool is shown cut but offers no fix`() {
        val held = fine.copy(accessibility = false, a11ySuspended = true)
        assertEquals(listOf(Way.TOUCH), cutWays(held))
        assertFalse(fixable(Way.TOUCH, held))
        assertTrue(fixable(Way.TOUCH, held.copy(a11ySuspended = false)))
    }

    @Test fun `the setup draws one way being made and the rest for later`() {
        val view = setupView(SetupInputs(model = true, shizuku = ShizukuSetup.NOT_RUNNING, background = false, accessibility = false), emptySet(), null)
        assertEquals(listOf(LinkState.WORKS, LinkState.NOW, LinkState.LATER), view.steps.map { linkState(it) })
        assertEquals(dev.clavent.R.string.setup_say_shizuku, setupSentence(view))
    }

    @Test fun `with everything skipped the setup lets go without claiming to be ready`() {
        val nothing = SetupInputs(model = false, shizuku = ShizukuSetup.NOT_INSTALLED, background = false, accessibility = false)
        assertEquals(dev.clavent.R.string.setup_say_later, setupSentence(setupView(nothing, SetupStep.entries.toSet(), null)))
        val all = SetupInputs(model = true, shizuku = ShizukuSetup.READY, background = true, accessibility = true)
        assertEquals(dev.clavent.R.string.setup_say_ready, setupSentence(setupView(all, emptySet(), null)))
    }
}
