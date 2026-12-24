package dev.clavent.browser

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Inline report 2026-12-10 (item 8), reproduced on device 2026-12-10: embedded browser_open on
 * tefas.gov.tr loads and reads fine, but a permission/consent overlay must never become a wall
 * for automated browsing — automated sessions deny permission requests outright, and the model
 * is told to read the DOM instead of tapping at dialogs.
 */
class BrowserPermissionTest {
    @Test fun `automated browsing denies WebView permission requests instead of leaving them pending`() {
        val src = File("src/main/java/dev/clavent/browser/BrowserActivity.kt").readText()
        assertTrue(src, src.contains("override fun onPermissionRequest(request: PermissionRequest)"))
        assertTrue(src, src.contains("if (automated) request.deny()"))
    }
}
