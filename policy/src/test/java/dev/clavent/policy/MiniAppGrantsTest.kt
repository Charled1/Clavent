package dev.clavent.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Stitch 38: the remembered mini-app tools behind "Always allow" are per app and per tool, and money,
 * lock, screen and system tools can never be remembered — they ask on every call.
 */
class MiniAppGrantsTest {
    @Test fun `remembered tools answer only the same app and the same tool`() {
        val grants = MiniAppGrants()
        assertTrue(grants.remember("market", "notify"))
        assertTrue(grants.allows("market", "notify"))
        assertFalse("another app is not covered", grants.allows("other", "notify"))
        assertFalse("another tool is not covered", grants.allows("market", "calendar_read"))
        assertFalse("double remembering is a no-op", grants.remember("market", "notify"))
        assertEquals(listOf(MiniGrant("market", "notify")), grants.live())
    }

    @Test fun `revoke removes exactly one remembered tool`() {
        val grants = MiniAppGrants(restored = listOf(MiniGrant("market", "notify"), MiniGrant("market", "sms_send")))
        grants.revoke("market", "notify")
        assertFalse(grants.allows("market", "notify"))
        assertTrue(grants.allows("market", "sms_send"))
        grants.revokeAll()
        assertTrue(grants.live().isEmpty())
    }

    @Test fun `money lock screen and system tools are never eligible`() {
        listOf(
            "futures_order_place",
            "futures_propose",
            "spot_order_place",
            "checkout",
            "pay",
            "payment",
            "purchase",
            "money_transfer",
            "wallet_pay_now",
            "unlock_device",
            "password_fill",
            "screen_tap",
            "screen_type",
            "android_shell",
        ).forEach { tool -> assertFalse(tool, MiniAppGrants.eligible(tool)) }
    }

    @Test fun `ordinary read and write tools stay eligible`() {
        assertTrue(MiniAppGrants.eligible("notify"))
        assertTrue(MiniAppGrants.eligible("calendar_read"))
        assertTrue(MiniAppGrants.eligible("sms_send"))
        assertTrue(MiniAppGrants.eligible("mcp__phone__notify"))
    }

    @Test fun `remembering a payment tool stores nothing`() {
        val grants = MiniAppGrants()
        assertFalse(grants.remember("market", "futures_order_place"))
        assertFalse(grants.remember("market", "screen_tap"))
        assertTrue(grants.live().isEmpty())
    }

    @Test fun `persisted form round-trips and bad text restores empty`() {
        val records = listOf(MiniGrant("market", "notify"), MiniGrant("other", "sms_send"))
        assertEquals(records, MiniAppGrants.decode(MiniAppGrants.encode(records)))
        assertEquals(emptyList<MiniGrant>(), MiniAppGrants.decode("not json"))
        assertEquals(emptyList<MiniGrant>(), MiniAppGrants.decode(""))
    }
}
