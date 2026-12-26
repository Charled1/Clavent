package dev.clavent.setup

import dev.clavent.shizuku.ShizukuState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupStepsTest {
    private fun inputs(
        vararg missing: SetupStep,
        accessibility: Boolean = SetupStep.SHIZUKU !in missing,
    ) = SetupInputs(
        model = SetupStep.MODEL !in missing,
        shizuku = if (SetupStep.SHIZUKU in missing) ShizukuSetup.NOT_INSTALLED else ShizukuSetup.READY,
        background = SetupStep.BACKGROUND !in missing,
        accessibility = accessibility,
    )

    @Test fun `everything done shows start chat`() {
        val v = setupView(inputs(), emptySet(), null)
        assertTrue(v.allDone)
        assertEquals(3, v.doneCount)
        assertEquals(3, v.total)
        assertNull(v.open)
        assertEquals(SetupAction.START_CHAT, v.primary)
    }

    @Test fun `first missing step is open`() {
        val v = setupView(inputs(SetupStep.SHIZUKU, SetupStep.BACKGROUND), emptySet(), null)
        assertEquals(SetupStep.SHIZUKU, v.open)
        assertEquals(1, v.doneCount)
        assertEquals(SetupAction.CONTINUE, v.primary)
    }

    @Test fun `continue skips to the next missing step`() {
        val v = setupView(inputs(SetupStep.SHIZUKU, SetupStep.BACKGROUND), setOf(SetupStep.SHIZUKU), null)
        assertEquals(SetupStep.BACKGROUND, v.open)
        assertEquals(SetupAction.FINISH, v.primary)
        val s = v.steps.first { it.step == SetupStep.SHIZUKU }
        assertTrue(s.skipped && !s.open && !s.done)
    }

    @Test fun `all remaining skipped leaves nothing open and finishes`() {
        val v = setupView(inputs(SetupStep.BACKGROUND), setOf(SetupStep.BACKGROUND), null)
        assertNull(v.open)
        assertEquals(SetupAction.FINISH, v.primary)
    }

    @Test fun `tapping a skipped step reopens it`() {
        val v = setupView(inputs(SetupStep.SHIZUKU, SetupStep.BACKGROUND), setOf(SetupStep.SHIZUKU), SetupStep.SHIZUKU)
        assertEquals(SetupStep.SHIZUKU, v.open)
    }

    @Test fun `focused step that became done is ignored`() {
        val v = setupView(inputs(SetupStep.BACKGROUND), emptySet(), SetupStep.SHIZUKU)
        assertEquals(SetupStep.BACKGROUND, v.open)
    }

    @Test fun `done step is never marked skipped`() {
        val v = setupView(inputs(SetupStep.BACKGROUND), setOf(SetupStep.MODEL), null)
        assertFalse(v.steps.first { it.step == SetupStep.MODEL }.skipped)
    }

    @Test fun `shizuku is done only when ready`() {
        ShizukuSetup.entries.filter { it != ShizukuSetup.READY }.forEach {
            assertFalse(it.name, inputs().copy(shizuku = it).done(SetupStep.SHIZUKU))
        }
        assertTrue(inputs().done(SetupStep.SHIZUKU))
    }

    @Test fun `shizukuSetup maps not installed first`() {
        assertEquals(ShizukuSetup.NOT_INSTALLED, shizukuSetup(false, ShizukuState.READY))
        assertEquals(ShizukuSetup.NO_PERMISSION, shizukuSetup(true, ShizukuState.NO_PERMISSION))
        assertEquals(ShizukuSetup.NOT_RUNNING, shizukuSetup(true, ShizukuState.NOT_RUNNING))
        assertEquals(ShizukuSetup.UNSUPPORTED, shizukuSetup(true, ShizukuState.UNSUPPORTED))
        assertEquals(ShizukuSetup.READY, shizukuSetup(true, ShizukuState.READY))
    }

    @Test fun `tasarim 5 the wizard has three steps model shizuku background`() {
        assertEquals(listOf(SetupStep.MODEL, SetupStep.SHIZUKU, SetupStep.BACKGROUND), SetupStep.entries)
    }

    @Test fun `ready shizuku without accessibility consent is missing but never blocks`() {
        // Accessibility not granted yet: the Shizuku step stays missing and open...
        val missing = setupView(inputs(accessibility = false), emptySet(), null)
        assertEquals(SetupStep.SHIZUKU, missing.open)
        assertEquals(2, missing.doneCount)
        assertFalse(missing.steps.first { it.step == SetupStep.SHIZUKU }.done)
        // ...but the user can still leave the wizard (chat works without screen reading),
        // and skipping the step shows it as skipped rather than done.
        assertEquals(SetupAction.FINISH, missing.primary)
        val skipped = setupView(inputs(SetupStep.BACKGROUND, accessibility = false), setOf(SetupStep.SHIZUKU), null)
        assertEquals(SetupStep.BACKGROUND, skipped.open)
        val s = skipped.steps.first { it.step == SetupStep.SHIZUKU }
        assertTrue(s.skipped && !s.done)
    }

    @Test fun `accessibility granted completes the shizuku step`() {
        assertFalse(inputs(accessibility = false).done(SetupStep.SHIZUKU))
        assertTrue(inputs(accessibility = false).copy(accessibility = true).done(SetupStep.SHIZUKU))
        assertTrue(setupView(inputs(), emptySet(), null).allDone)
    }

    @Test fun `accessibility is enabled only with consent and a ready shizuku`() {
        assertFalse(shouldEnableAccessibility(consent = false, shizukuReady = true, serviceBound = false))
        assertFalse(shouldEnableAccessibility(consent = true, shizukuReady = false, serviceBound = false))
        assertFalse(shouldEnableAccessibility(consent = true, shizukuReady = true, serviceBound = true))
        assertTrue(shouldEnableAccessibility(consent = true, shizukuReady = true, serviceBound = false))
    }

    @Test fun `steps are labelled required or recommended`() {
        assertEquals(StepRequirement.REQUIRED, stepRequirement(SetupStep.MODEL))
        assertEquals(StepRequirement.REQUIRED, stepRequirement(SetupStep.SHIZUKU))
        assertEquals(StepRequirement.RECOMMENDED, stepRequirement(SetupStep.BACKGROUND))
    }

    @Test fun `shizuku checklist ticks itself as the phone gets there`() {
        val none = shizukuChecklist(installed = false, devOptions = false, wirelessDebug = false, setup = ShizukuSetup.NOT_INSTALLED)
        assertEquals(ShizukuCheck.entries, none.map { it.first })
        assertTrue(none.none { it.second })
        val half = shizukuChecklist(installed = true, devOptions = true, wirelessDebug = false, setup = ShizukuSetup.NOT_RUNNING)
        assertEquals(listOf(true, true, false, false), half.map { it.second })
        // Once Shizuku runs, the earlier switches no longer matter (wireless debugging may be off again).
        val ready = shizukuChecklist(installed = true, devOptions = false, wirelessDebug = false, setup = ShizukuSetup.READY)
        assertTrue(ready.all { it.second })
        val noPerm = shizukuChecklist(installed = true, devOptions = true, wirelessDebug = true, setup = ShizukuSetup.NO_PERMISSION)
        assertEquals(listOf(true, true, true, false), noPerm.map { it.second })
    }

    /** A Huawei tablet asked for a switch its menu does not have (2026-12-26). */
    @Test
    fun `without wireless debugging the wizard sends you to the cable`() {
        assertTrue(hasWirelessDebugging("Xiaomi", 36))
        assertFalse(hasWirelessDebugging("HUAWEI", 31))
        assertFalse(hasWirelessDebugging("Google", 29))
    }
}
