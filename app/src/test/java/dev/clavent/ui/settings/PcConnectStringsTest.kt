package dev.clavent.ui.settings

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Every PC connect copy on the MCP page exists in both languages (CLAUDE.md rule 5). */
class PcConnectStringsTest {
    private val keys =
        listOf(
            "pc_connect_title", "pc_connect_copy_token", "pc_connect_copy_claude", "pc_connect_copy_opencode",
            "pc_connect_copy_adb_forward", "pc_connect_copy_pc_setup", "pc_connect_adb_forward_hint",
            "pc_connect_copied_sensitive",
            "pc_connect_copied", "pc_connect_auth_failed", "pc_connect_confirm_title",
            "pc_connect_confirm_detail", "pc_connect_server_off",
        )

    @Test fun `every pc connect string exists in en and tr`() {
        listOf("values", "values-tr").forEach { dir ->
            val xml = File("src/main/res/$dir/strings_settings.xml").readText()
            keys.forEach { assertTrue("$dir/$it", xml.contains("name=\"$it\"")) }
        }
    }
}
