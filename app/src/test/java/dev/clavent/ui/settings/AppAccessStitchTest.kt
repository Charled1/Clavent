package dev.clavent.ui.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * App access (Stitch 09): the page is a stateless Stitch content wired by AppAccessPage.
 * Security behaviour must stay intact: hardline finance apps out of reach, AppAccessStore rules,
 * expired rules fall back to ASK, send ALLOW never shown, clear/save/editor flow preserved.
 */
class AppAccessStitchTest {
    private fun src(path: String) = File("src/main/java/dev/clavent/$path").readText()

    private val stitch = src("ui/settings/AppAccessContent.kt")
    private val page = src("ui/settings/AppAccessPage.kt")

    @Test fun `stitch content and wiring exist`() {
        assertTrue(stitch.contains("internal fun AppAccessContent("))
        assertTrue(stitch.contains("data class AppAccessRowUi"))
        assertTrue(page.contains("AppAccessContent("))
        assertTrue(page.contains("fun AppAccessPage("))
    }

    @Test fun `security paths stay wired`() {
        val all = stitch + page
        assertTrue(all.contains("Hardline.isFinancialApp"))
        assertTrue(all.contains("AppAccessStore.shared"))
        assertTrue(all.contains("store.set("))
        assertTrue(all.contains("store.clear("))
        assertTrue(all.contains("store.expired("))
        assertTrue(all.contains("AppAccess.DEFAULT_RULE"))
        assertTrue(all.contains("AccessLevel.ASK_OUTWARD"))
        // send ALLOW must never be offered/shown
        assertTrue(Regex("""eff\.send == AccessLevel\.ALLOW\)\s*\{?\s*AccessLevel\.ASK\s*\}?\s*else""").containsMatchIn(page))
        assertTrue(page.contains("listOf(AccessLevel.ASK, AccessLevel.OFF)"))
    }

    @Test fun `a bank is never among the rows that can be opened`() {
        assertTrue(page.contains("ruled = rows.filter { it.hasRule && !it.locked }"))
        assertTrue(page.contains("others = rows.filter { !it.hasRule && !it.locked }"))
        assertTrue(page.contains("AccessEditor("))
        assertTrue(page.contains("onSave = { store.set("))
        assertTrue(page.contains("onClear = { store.clear("))
    }

    @Test fun `no invented mockup state`() {
        val all = stitch + page
        assertFalse(all.contains("TODO"))
        assertFalse(all.contains("lastUsed"))
        assertFalse(all.contains("usageCount"))
    }

    @Test fun `access strings exist in both languages`() {
        for (dir in listOf("values", "values-tr")) {
            val xml = File("src/main/res/$dir/strings_access.xml").readText()
            listOf(
                "access_title",
                "access_hint",
                "access_read",
                "access_tap",
                "access_send",
                "access_span",
                "access_hardline",
                "access_save",
                "access_clear",
            ).forEach { assertTrue("$dir/$it", xml.contains("name=\"$it\"")) }
        }
    }
}
