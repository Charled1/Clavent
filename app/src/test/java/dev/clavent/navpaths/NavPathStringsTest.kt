package dev.clavent.navpaths

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Saved-route texts exist in both languages (plan 2026-11-27-nav-paths Tasks 5 and 6). */
class NavPathStringsTest {
    private val settings = listOf("nav_routes", "nav_routes_desc", "nav_manage", "nav_empty", "nav_delete", "nav_delete_all", "nav_delete_all_confirm")
    private val chat = listOf("nav_replayed", "nav_replayed_partial")

    @Test
    fun `every saved-route string exists in en and tr`() {
        listOf("values", "values-tr").forEach { dir ->
            val s = File("src/main/res/$dir/strings_settings.xml").readText()
            settings.forEach { assertTrue("$dir/$it", s.contains("name=\"$it\"")) }
            val c = File("src/main/res/$dir/strings_chat.xml").readText()
            chat.forEach { assertTrue("$dir/$it", c.contains("name=\"$it\"")) }
        }
    }
}
