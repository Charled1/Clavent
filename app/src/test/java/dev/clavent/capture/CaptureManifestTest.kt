package dev.clavent.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** D.15: "Save to Clavent" is its own entry next to "Ask Clavent" in the text selection menu and the share sheet. */
class CaptureManifestTest {
    private val manifest = File("src/main/AndroidManifest.xml").readText()

    private fun activity(name: String): String {
        val start = manifest.indexOf("android:name=\"$name\"")
        assertTrue("no $name", start >= 0)
        return manifest.substring(start, manifest.indexOf("</activity>", start))
    }

    @Test
    fun `two process-text entries, the capture one labelled and exported`() {
        assertEquals(2, Regex("android.intent.action.PROCESS_TEXT").findAll(manifest).count())
        val a = activity(".capture.SaveSelectionActivity")
        assertTrue(a, a.contains("android:exported=\"true\""))
        assertTrue(a, a.contains("android:label=\"@string/capture_label\""))
        assertTrue(a, a.contains("android.intent.action.PROCESS_TEXT"))
        assertTrue(a, a.contains("android.intent.action.SEND\""))
        assertTrue(a, a.contains("android:mimeType=\"text/plain\""))
        assertTrue(a, !a.contains("*/*"))
    }

    @Test
    fun `capture strings exist in both languages`() {
        val keys =
            listOf(
                "capture_label", "capture_title", "capture_memory", "capture_list", "capture_new_list", "capture_ask",
                "capture_saved_memory", "capture_saved_list", "capture_err_empty", "capture_err_list", "saved_search_hint",
                "saved_search_none", "saved_kind_memory", "saved_kind_list", "saved_kind_screen", "saved_kind_summary",
            )
        // The memory-problem texts live in :memory since the extraction (G2/A1).
        val memoryKeys =
            listOf("capture_err_long", "capture_err_secret", "capture_err_full", "capture_err_unreadable")
        listOf("values", "values-tr").forEach { d ->
            val xml = File("src/main/res/$d/strings.xml").readText()
            keys.forEach { assertTrue("$d: $it", xml.contains("name=\"$it\"")) }
            val memoryXml = File("../memory/src/main/res/$d/strings_capture.xml").readText()
            memoryKeys.forEach { assertTrue("$d: $it", memoryXml.contains("name=\"$it\"")) }
        }
    }
}
