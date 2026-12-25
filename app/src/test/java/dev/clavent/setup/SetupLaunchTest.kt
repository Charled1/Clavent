package dev.clavent.setup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupLaunchTest {
    @Test fun `fresh install with something missing shows wizard`() {
        assertTrue(SetupLaunch.shouldShowOnLaunch(wizardDone = false, externalRequest = false, anyMissing = true))
    }

    @Test fun `nothing missing never shows`() {
        assertFalse(SetupLaunch.shouldShowOnLaunch(wizardDone = false, externalRequest = false, anyMissing = false))
    }

    @Test fun `dismissed never shows again`() {
        assertFalse(SetupLaunch.shouldShowOnLaunch(wizardDone = true, externalRequest = false, anyMissing = true))
    }

    @Test fun `external request skips the wizard`() {
        assertFalse(SetupLaunch.shouldShowOnLaunch(wizardDone = false, externalRequest = true, anyMissing = true))
    }

    @Test fun `existing install is seeded by key or chats`() {
        assertTrue(SetupLaunch.seedAsDone(hasKey = true) { false })
        assertTrue(SetupLaunch.seedAsDone(hasKey = false) { true })
        assertFalse(SetupLaunch.seedAsDone(hasKey = false) { false })
    }

    @Test fun `chat logs are not touched when a key already proves use`() {
        var looked = false
        assertTrue(
            SetupLaunch.seedAsDone(hasKey = true) {
                looked = true
                true
            },
        )
        assertFalse("chat logs read on the launch path although a key exists", looked)
    }

    @Test fun `shizuku installed detection`() {
        assertTrue(SetupLinks.isShizukuInstalled { it == "moe.shizuku.privileged.api" })
        assertFalse(SetupLinks.isShizukuInstalled { false })
    }
}
