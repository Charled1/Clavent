package dev.clavent.ui.settings

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** MCP and skills page texts exist in both languages (plan 2026-11-27-mcp-skills Task 4). */
class McpSkillsStringsTest {
    private val keys =
        listOf(
            "mcp_skills_title", "mcp_skills_servers", "mcp_skills_skills", "mcp_server_add", "mcp_key",
            "mcp_key_saved", "skill_add", "skills_empty", "mcp_skills_busy", "mcp_skills_delete_confirm", "mcp_skills_failed",
            "mcp_server_unavailable",
        )

    @Test fun `every page string exists in en and tr`() {
        listOf("values", "values-tr").forEach { dir ->
            val xml = File("src/main/res/$dir/strings_settings.xml").readText()
            keys.forEach { assertTrue("$dir/$it", xml.contains("name=\"$it\"")) }
        }
    }

    @Test fun `the draft open action exists in both languages`() {
        listOf("values", "values-tr").forEach { dir ->
            val xml = File("src/main/res/$dir/strings_settings.xml").readText()
            assertTrue("$dir/skill_draft_open", xml.contains("name=\"skill_draft_open\""))
        }
    }

    @Test fun `every import string exists in en and tr`() {
        val importKeys =
            listOf(
                "skill_import", "skill_import_title_prefix", "skill_import_untrusted", "skill_import_source_fallback",
                "skill_import_warnings", "skill_import_warn_shell", "skill_import_warn_network",
                "skill_import_warn_ignored", "skill_import_warn_derived", "skill_import_warn_truncated",
                "skill_import_warn_duplicate_draft", "skill_import_warn_duplicate_skill", "skill_import_preview",
                "skill_import_confirm", "skill_import_done", "skill_import_done_ok", "skill_import_replace_draft",
                "skill_import_error_too_large", "skill_import_error_encoding", "skill_import_error_frontmatter",
                "skill_import_error_name", "skill_import_error_body", "skill_import_error_package",
                "skill_import_error_traversal", "skill_import_error_unsupported", "skill_import_error_no_skill",
                "skill_import_error_multiple", "skill_import_error_read",
            )
        listOf("values", "values-tr").forEach { dir ->
            val xml = File("src/main/res/$dir/strings_settings.xml").readText()
            importKeys.forEach { assertTrue("$dir/$it", xml.contains("name=\"$it\"")) }
        }
    }

    @Test fun `every local termux string exists in en and tr`() {
        val localKeys =
            listOf(
                "mcp_local_header", "mcp_local_add", "mcp_local_help", "mcp_local_port", "mcp_local_path",
                "mcp_local_check", "mcp_local_unreachable", "mcp_local_bad_response", "mcp_local_http_error",
                "mcp_local_not_loopback", "mcp_local_server_info", "mcp_local_tools", "mcp_local_confirm_hint",
                "mcp_local_token_hint", "mcp_local_invalid", "mcp_local_unknown",
            )
        listOf("values", "values-tr").forEach { dir ->
            val xml = File("src/main/res/$dir").listFiles { f -> f.name.startsWith("strings") }!!.joinToString("") { it.readText() }
            localKeys.forEach { assertTrue("$dir/$it", xml.contains("name=\"$it\"")) }
        }
    }

    @Test fun `every skill library string exists in en and tr`() {
        val libraryKeys =
            listOf(
                "skill_library_source_bundled", "skill_library_source_imported", "skill_library_source_proposed",
                "skill_library_source_unknown", "skill_library_risk_read", "skill_library_risk_write",
                "skill_library_risk_sensitive", "skill_library_risk_dangerous", "skill_library_tools",
                "skill_library_no_tools", "skill_library_card_required", "skill_library_unknown_tool",
                "skill_library_blocked", "skill_library_enable", "skill_library_disable",
                "skill_library_untrusted", "skill_library_state_draft",
            )
        listOf("values", "values-tr").forEach { dir ->
            val xml = File("src/main/res/$dir/strings_settings.xml").readText()
            libraryKeys.forEach { assertTrue("$dir/$it", xml.contains("name=\"$it\"")) }
        }
    }

    @Test fun `removed dialog strings are gone from both languages`() {
        val removed = listOf("mcp_title", "mcp_empty", "mcp_added", "mcp_add_hint", "mcp_add")
        listOf("values", "values-tr").forEach { dir ->
            val xml = File("src/main/res/$dir").listFiles { f -> f.name.startsWith("strings") }!!.joinToString("") { it.readText() }
            removed.forEach { assertTrue("$dir/$it", !xml.contains("name=\"$it\"")) }
        }
    }
}
