package dev.clavent.setup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class SetupStringsTest {
    private fun strings(dir: String): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/$dir/strings_setup.xml"))
        val nodes = doc.getElementsByTagName("string")
        return (0 until nodes.length).map { nodes.item(it) }.associate { it.attributes.getNamedItem("name").nodeValue to it.textContent }
    }

    private val en = strings("values")
    private val tr = strings("values-tr")

    @Test fun `every setup key exists in both languages`() {
        assertEquals(en.keys, tr.keys)
        val missing = KEYS.filter { it !in en }
        assertTrue("missing: $missing", missing.isEmpty())
    }

    @Test fun `header joins name and title through a resource`() {
        listOf(en, tr).forEach {
            val h = it.getValue("setup_header")
            assertTrue(h, h.contains("%1\$s") && h.contains("%2\$s"))
        }
    }

    companion object {
        val KEYS =
            listOf(
                "setup_title", "setup_header",
                "setup_step_model", "setup_step_shizuku", "setup_step_background",
                "setup_desc_model", "setup_desc_shizuku", "setup_check_installed", "setup_check_dev", "setup_check_wifi", "setup_check_wifi_hint", "setup_check_wifi_none", "setup_shizuku_cable_steps", "setup_check_started", "setup_desc_background",
                "setup_skipped", "setup_ready", "setup_start_chat",
                "setup_add_model", "setup_shizuku_not_installed", "setup_shizuku_download", "setup_shizuku_play",
                "setup_shizuku_start_steps", "setup_shizuku_open", "setup_reopen", "setup_reopen_desc",
            )
    }
}
