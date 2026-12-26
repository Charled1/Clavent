package dev.clavent.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** PLAN §14 K2/Y9: the "always asks" contract must survive auto-approve, and a window must be bounded. */
class AutoPolicyTest {
    private val now = 1_000_000L

    @Test fun `card-required tools are never auto-approved`() {
        for (tool in AutoPolicy.CARD_REQUIRED) assertFalse(
            "auto-approve covered $tool",
            AutoPolicy.approves(tool, autoActive = true, fullActive = false),
        )
    }

    @Test fun `allow-listed tools pass through only while auto-approve is on`() {
        for (tool in AutoPolicy.AUTO_OK) assertTrue(
            "auto-approve missed $tool",
            AutoPolicy.approves(tool, autoActive = true, fullActive = false),
        )
        assertFalse(AutoPolicy.approves("approve", autoActive = false, fullActive = false))
    }

    /** The inversion (ADR-0065): a tool nobody classified must ask, never run silently (new-PhoneTool safety). */
    @Test fun `an unclassified tool is never auto-approved`() {
        assertFalse(AutoPolicy.approves("brand_new_tool", autoActive = true, fullActive = false))
        assertFalse(AutoPolicy.approves("mcp__phone__brand_new_tool", autoActive = true, fullActive = false))
    }

    @Test fun `the two classification sets are disjoint`() {
        assertTrue(
            "overlap: ${AutoPolicy.AUTO_OK intersect AutoPolicy.CARD_REQUIRED}",
            (AutoPolicy.AUTO_OK intersect AutoPolicy.CARD_REQUIRED).isEmpty(),
        )
    }

    @Test fun `off stays off and always becomes one window`() {
        assertEquals(0L, AutoPolicy.cap(0L, now))
        assertEquals(now + AutoPolicy.MAX_AUTO_MS, AutoPolicy.cap(Long.MAX_VALUE, now))
    }

    @Test fun `longer windows are capped, shorter ones kept, expired ones not resurrected`() {
        assertEquals(now + AutoPolicy.MAX_AUTO_MS, AutoPolicy.cap(now + 10 * AutoPolicy.MAX_AUTO_MS, now))
        assertEquals(now + 60_000L, AutoPolicy.cap(now + 60_000L, now))
        assertEquals(now - 1L, AutoPolicy.cap(now - 1L, now))
    }

    private val shellTools =
        listOf("dsh_bash", "dsh_shell", "dsh_pwsh", "dsh_terminal_open", "dsh_terminal_send", "dsh_adb_shell", "dsh_termux_run")

    @Test fun `dsh shell tools run without asking under auto mode (user 2026-12-05), hardline still applies before`() {
        for (tool in shellTools) {
            assertTrue("$tool missing from AUTO_OK", tool in AutoPolicy.AUTO_OK)
            assertTrue(AutoPolicy.approves(tool, autoActive = true, fullActive = false))
            assertFalse("ask mode still asks", AutoPolicy.approves(tool, autoActive = false, fullActive = false))
        }
        assertTrue("the phone shell through Shizuku still asks", "android_shell" in AutoPolicy.CARD_REQUIRED)
    }

    @Test fun `explicit memory writes still ask under timed auto mode`() {
        for (tool in listOf("memory_save", "memory_delete", "dsh_memory_save", "dsh_memory_delete")) {
            assertTrue("$tool missing from CARD_REQUIRED", tool in AutoPolicy.CARD_REQUIRED)
            assertFalse(AutoPolicy.approves(tool, autoActive = true, fullActive = false))
        }
    }

    @Test fun `autonomous safe auto still refuses phone-facing tools`() {
        val autoActive = WorkModePolicy.autoActive(WorkMode.AUTONOMOUS)
        assertTrue("autonomous mode must enable safe auto approval", autoActive)
        for (tool in listOf("notif_reply", "android_shell")) {
            assertFalse(
                "autonomous safe auto approved $tool",
                AutoPolicy.approves(tool, autoActive = autoActive, fullActive = false),
            )
        }
    }

    @Test fun fullModeApprovesCardRequiredTools() {
        for (tool in listOf("android_shell", "notif_reply", "screen_tap", "screen_type") + shellTools) {
            assertTrue("full mode asked for $tool", AutoPolicy.approves(tool, autoActive = false, fullActive = true))
        }
        assertTrue(AutoPolicy.approves("anything_else", autoActive = false, fullActive = true))
        assertTrue(AutoPolicy.approves("brand_new_tool", autoActive = false, fullActive = true))
    }

    @Test fun fullModeHasNoTimeLimit() {
        // cap() only shapes the timed window; full mode is a plain boolean and never passes through it.
        assertTrue(AutoPolicy.approves("android_shell", autoActive = false, fullActive = true))
        assertFalse(AutoPolicy.approves("android_shell", autoActive = true, fullActive = false))
    }

    @Test fun `outward cards ask in auto mode but full approval still covers them`() {
        // Auto: allow-listed non-outward passes; outward (or unclassified) always shows a card.
        assertTrue(AutoPolicy.approves("approve", autoActive = true, fullActive = false, outward = false))
        assertFalse(AutoPolicy.approves("approve", autoActive = true, fullActive = false, outward = true))
        assertFalse(AutoPolicy.approves("screen_type", autoActive = true, fullActive = false, outward = true))
        assertFalse(AutoPolicy.approves("brand_new_tool", autoActive = true, fullActive = false, outward = false))
        // Ask mode: neither auto nor full, outward asks like everything else.
        assertFalse(AutoPolicy.approves("approve", autoActive = false, fullActive = false, outward = true))
        // Full approval ON: no card, outward included.
        assertTrue(AutoPolicy.approves("anything_else", autoActive = false, fullActive = true, outward = true))
        assertTrue(AutoPolicy.approves("screen_type", autoActive = true, fullActive = true, outward = true))
    }

    /** The user, 2026-12-26: "otonom modda screen_do sürekli soruyor". Sending keeps its card. */
    @Test fun `autonomous taps and types without a card, but not to send`() {
        listOf("screen_do", "screen_tap", "screen_type").forEach {
            assertTrue(it, AutoPolicy.approves(it, autoActive = true, fullActive = false))
            assertFalse(it, AutoPolicy.approves(it, autoActive = true, fullActive = false, outward = true))
            assertFalse(it, AutoPolicy.approves(it, autoActive = false, fullActive = false))
        }
    }

    @Test fun autoModeUnchangedWhenFullOff() {
        assertTrue(AutoPolicy.approves("approve", autoActive = true, fullActive = false))
        assertFalse(AutoPolicy.approves("approve", autoActive = false, fullActive = false))
    }

    /**
     * ADR-0065 pins the exact contents, not just the disjoint union: these keep carding in Autonomous mode
     * (tapping and typing left the list with ADR-0123), and the persistent-code/sending tools added afterwards
     * (miniapp_install, miniapp_rollback, connector_save) are card-required too. Moving any of them
     * to AUTO_OK would silently loosen Autonomous mode, so this test names them.
     */
    @Test fun `the shell, replies, memory writes and the persistent-code tools stay card-required`() {
        val formerNeverAuto =
            setOf(
                "android_shell",
                "notif_reply",
                "memory_save",
                "memory_delete",
                "dsh_memory_save",
                "dsh_memory_delete",
            )
        assertTrue(
            "former NEVER_AUTO tools left CARD_REQUIRED: ${formerNeverAuto - AutoPolicy.CARD_REQUIRED}",
            formerNeverAuto.all { it in AutoPolicy.CARD_REQUIRED },
        )
        val persistentCode = setOf("miniapp_install", "miniapp_rollback", "connector_save")
        assertTrue(
            "persistent-code tools left CARD_REQUIRED: ${persistentCode - AutoPolicy.CARD_REQUIRED}",
            persistentCode.all { it in AutoPolicy.CARD_REQUIRED },
        )
    }

    @Test fun `media_generate_image asks in ask mode and full approval answers it silently`() {
        assertTrue("media_generate_image missing from AUTO_OK", "media_generate_image" in AutoPolicy.AUTO_OK)
        assertFalse(
            "media_generate_image must not be card-required",
            "media_generate_image" in AutoPolicy.CARD_REQUIRED,
        )
        assertFalse(AutoPolicy.approves("media_generate_image", autoActive = false, fullActive = false))
        assertTrue(AutoPolicy.approves("media_generate_image", autoActive = false, fullActive = true))
    }
}
