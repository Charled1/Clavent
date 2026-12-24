package dev.clavent.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Audit C.12: tools that read their own result back. */
class VerifyTest {
    @Test
    fun `foreground cases`() {
        assertNull(Verify.foreground(null, "com.a"))
        assertEquals(Verification.VERIFIED, Verify.foreground("com.a", "com.a"))
        assertEquals(Verification.UNVERIFIED, Verify.foreground("com.a", null))
        assertEquals(Verification.CONTRADICTED, Verify.foreground("com.a", "com.b"))
    }

    @Test
    fun `typed cases`() {
        assertEquals(Verification.VERIFIED, Verify.typed("merhaba", "merhaba", false))
        assertEquals(Verification.VERIFIED, Verify.typed("abc", "xabcx", false))
        assertEquals(Verification.UNVERIFIED, Verify.typed("abc", null, false))
        assertEquals(Verification.CONTRADICTED, Verify.typed("abc", "", false))
    }

    @Test
    fun `password field is unverified`() {
        assertEquals(Verification.UNVERIFIED, Verify.typed("secret", "••••••", true))
    }

    @Test
    fun `parseSettingsPut accepts the simple form`() {
        assertEquals(Verify.SettingsPut("global", "airplane_mode_on", "1"), Verify.parseSettingsPut("settings put global airplane_mode_on 1"))
        assertEquals(Verify.SettingsPut("system", "screen_brightness", "120"), Verify.parseSettingsPut("  settings put system screen_brightness 120  "))
    }

    @Test
    fun `parseSettingsPut rejects chains`() {
        for (c in listOf(
            "settings put global a 1; reboot",
            "settings put global a 1 && x",
            "settings put global a \$(id)",
            "settings put global a 1 | cat",
            "settings put global a `id`",
            "settings put global a 1\nreboot",
            "settings get global a",
            "settings put global a",
        )) {
            assertNull(c, Verify.parseSettingsPut(c))
        }
    }

    @Test
    fun `setting cases`() {
        assertEquals(Verification.VERIFIED, Verify.setting("1", " 1\n"))
        assertEquals(Verification.UNVERIFIED, Verify.setting("1", null))
        assertEquals(Verification.UNVERIFIED, Verify.setting("1", "  "))
        assertEquals(Verification.CONTRADICTED, Verify.setting("1", "0"))
    }
}
