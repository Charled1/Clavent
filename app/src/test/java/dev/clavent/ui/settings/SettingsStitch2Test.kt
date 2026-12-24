package dev.clavent.ui.settings

import dev.clavent.R
import dev.clavent.selfadb.PrivilegedBackendChoice
import dev.clavent.selfadb.SelfAdbState
import dev.clavent.settings.AppSettings
import dev.clavent.shizuku.ShizukuState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 2.0 ayar sayfaları 2 (Stitch 25/29/30/31): the pure mappings behind the MCP rows, the appearance
 * thumbnails and the diagnostics layers, plus source checks that each page keeps its existing setters
 * and actions (the repo's source-test pattern; see StitchSettingsTest).
 */
class SettingsStitch2Test {
    @Test fun `server host label strips scheme and path`() {
        assertEquals("10.0.0.119:8790", serverHostLabel("http://10.0.0.119:8790/mcp"))
        assertEquals("example.com", serverHostLabel("https://example.com"))
        assertEquals("example.com:8443", serverHostLabel("https://example.com:8443/mcp/v1"))
    }

    @Test fun `diag line parses stamp, tag and message`() {
        val parsed = parseDiagLine("12-13 14:22:01 [engine] heartbeat ok · rss=142MB")
        assertEquals(DiagLine("12-13 14:22:01", "engine", "heartbeat ok · rss=142MB"), parsed)
        assertEquals("engine", parseDiagLine("12-13 14:22:01 [engine] x")?.tag)
    }

    @Test fun `diag line without a bracket tag does not parse`() {
        assertNull(parseDiagLine("garbage line"))
        assertNull(parseDiagLine(""))
        assertNull(parseDiagLine("12-13 14:22:01 no brackets here"))
    }

    @Test fun `diag tag colour index is stable and in range`() {
        repeat(3) { assertEquals(diagTagColorIndex("engine"), diagTagColorIndex("engine")) }
        assertTrue(diagTagColorIndex("policy") in 0..3)
        assertTrue(diagTagColorIndex("") in 0..3)
    }

    @Test fun `shizuku layer maps every state to its words`() {
        assertEquals(R.string.diag_layer_connected to DiagPillTone.SUCCESS, shizukuLayerStatus(ShizukuState.READY))
        assertEquals(
            R.string.diag_shizuku_ask to DiagPillTone.WARN,
            shizukuLayerStatus(ShizukuState.NO_PERMISSION),
        )
        assertEquals(R.string.diag_shizuku_down to DiagPillTone.WARN, shizukuLayerStatus(ShizukuState.NOT_RUNNING))
        assertEquals(R.string.diag_shizuku_old to DiagPillTone.NEUTRAL, shizukuLayerStatus(ShizukuState.UNSUPPORTED))
    }

    @Test fun `self adb layer maps pairing states and the backup choice`() {
        assertEquals(
            R.string.diag_layer_connected to DiagPillTone.SUCCESS,
            selfAdbLayerStatus(SelfAdbState.PAIRED, includesSelfAdb = false),
        )
        assertEquals(
            R.string.setup_selfadb_status_pairing to DiagPillTone.WARN,
            selfAdbLayerStatus(SelfAdbState.PAIRING, includesSelfAdb = true),
        )
        assertEquals(
            R.string.setup_selfadb_status_failed to DiagPillTone.ERROR,
            selfAdbLayerStatus(SelfAdbState.FAILED, includesSelfAdb = true),
        )
        assertEquals(
            R.string.diag_layer_selfadb_waiting to DiagPillTone.WARN,
            selfAdbLayerStatus(SelfAdbState.UNPAIRED, includesSelfAdb = true),
        )
        assertEquals(
            R.string.setup_selfadb_status_unpaired to DiagPillTone.NEUTRAL,
            selfAdbLayerStatus(SelfAdbState.UNPAIRED, includesSelfAdb = false),
        )
        assertEquals(
            R.string.setup_selfadb_status_unsupported to DiagPillTone.NEUTRAL,
            selfAdbLayerStatus(SelfAdbState.UNSUPPORTED, includesSelfAdb = true),
        )
    }

    @Test fun `backend choice reports whether the own link is included`() {
        assertTrue(backendIncludesSelfAdb(PrivilegedBackendChoice.BOTH_SHIZUKU_FIRST))
        assertTrue(backendIncludesSelfAdb(PrivilegedBackendChoice.SELF_ADB_ONLY))
        assertFalse(backendIncludesSelfAdb(PrivilegedBackendChoice.SHIZUKU_ONLY))
    }

    @Test fun `on-off layer maps to its word and tone`() {
        assertEquals(R.string.notify_on to DiagPillTone.SUCCESS, onOffLayerStatus(true))
        assertEquals(R.string.notify_off to DiagPillTone.NEUTRAL, onOffLayerStatus(false))
    }

    @Test fun `appearance theme order is night, day, system with their labels`() {
        assertEquals(
            listOf(AppSettings.Theme.DARK, AppSettings.Theme.LIGHT, AppSettings.Theme.SYSTEM),
            APPEARANCE_THEME_ORDER,
        )
        assertEquals(R.string.theme_dark, appearanceThemeLabelRes(AppSettings.Theme.DARK))
        assertEquals(R.string.theme_light, appearanceThemeLabelRes(AppSettings.Theme.LIGHT))
        assertEquals(R.string.theme_system, appearanceThemeLabelRes(AppSettings.Theme.SYSTEM))
    }

    @Test fun `the four pages carry their subtitle and searchable items`() {
        assertEquals(R.string.mcp_subtitle, SettingsPage.MCP_SKILLS.subtitle)
        assertTrue(R.string.mcp_phone_header in SETTINGS_ITEMS.getValue(SettingsPage.MCP_SKILLS))
        assertTrue(R.string.mcp_remote_header in SETTINGS_ITEMS.getValue(SettingsPage.MCP_SKILLS))
        assertTrue(R.string.bubble_label in SETTINGS_ITEMS.getValue(SettingsPage.TELL))
        assertTrue(R.string.about_tour in SETTINGS_ITEMS.getValue(SettingsPage.ABOUT))
        assertTrue(R.string.about_setup in SETTINGS_ITEMS.getValue(SettingsPage.ABOUT))
        assertTrue(R.string.diag_layers in SETTINGS_ITEMS.getValue(SettingsPage.DIAGNOSTICS))
        assertTrue(R.string.diag_log_title in SETTINGS_ITEMS.getValue(SettingsPage.DIAGNOSTICS))
        assertTrue(R.string.diag_crashes_title in SETTINGS_ITEMS.getValue(SettingsPage.DIAGNOSTICS))
    }

    private fun src(path: String) = File("src/main/java/dev/clavent/$path").readText()

    @Test fun `mcp page keeps token rotation, server, skill and draft wiring`() {
        val page = src("ui/settings/McpSkillsPage.kt")
        listOf(
            "TokenStore.rotate(context)",
            "app.dshEngine.stop()",
            "setServerEnabled(server.id, on)",
            "mcp.deleteServer(server.id)",
            "setSkillEnabled(name, on)",
            "deleteSkill(item.name)",
            "activated(d, overwrite = false)",
            "mcp.activateDraft(draft.name, overwrite, draft.hash)",
            "R.string.mcp_remote_untrusted",
            "PhoneServerCard {",
            "RemoteServerRow(",
            "SkillRow(",
            "LocalServersSection(",
            "saveServer(name, url, key)",
        ).forEach { assertTrue("mcp page misses $it", page.contains(it)) }
        val local = src("ui/settings/McpSkillsLocal.kt")
        assertTrue("local section misses its add button", local.contains("R.string.mcp_local_add"))
        assertTrue("local section misses the probe", local.contains("LocalMcpProbe.check("))
    }

    @Test fun `appearance page keeps the theme setter and the bubble its permission`() {
        val page = src("ui/settings/AppearancePage.kt")
        listOf("app.settings::setTheme", "ThemeChoiceRow(").forEach { assertTrue("appearance page misses $it", page.contains(it)) }
        val bubble = src("ui/settings/TalkSettings.kt")
        listOf("app.bubble.setEnabled(want)", "ACTION_MANAGE_OVERLAY_PERMISSION").forEach { assertTrue("the bubble misses $it", bubble.contains(it)) }
        assertTrue(src("ui/settings/TellPage.kt").contains("showBubble(app, context, it)"))
        assertTrue(src("ui/SettingsScreen.kt").contains("AppearancePage(app)"))
    }

    @Test fun `about page keeps the tour and setup actions and the real build`() {
        val page = src("ui/settings/AboutPage.kt")
        listOf(
            "app.settings.setTourDone(false)",
            "onNavigate(Destination.CHAT)",
            "onNavigate(Destination.SETUP)",
            "BuildConfig.VERSION_CODE",
            "BuildConfig.VERSION_NAME",
        ).forEach { assertTrue("about page misses $it", page.contains(it)) }
        assertTrue(src("ui/SettingsScreen.kt").contains("AboutPage(app, onNavigate)"))
        assertTrue(page.contains("SettingsPage.LICENSES"))
        assertTrue(page.contains("SettingsPage.PRIVACY"))
        assertTrue(page.contains("SettingsPage.FEEDBACK"))
    }

    @Test fun `diagnostics keeps crash guard, repair, nano, report and log actions`() {
        val screen = src("ui/DiagnosticsScreen.kt")
        listOf(
            "engineCrashLoopPanel(",
            "RepairEngineButton(app)",
            "NanoPanel()",
            "loadDiagnostics(context)",
            "DiagLog.clear()",
            "R.string.diag_export",
            "R.string.diag_copy",
        ).forEach { assertTrue("diagnostics misses $it", screen.contains(it)) }
        val cards = src("ui/settings/DiagnosticsCards.kt")
        listOf("NanoProbe.status()", "NanoProbe.download", "NanoProbe.benchmark")
            .forEach { assertTrue("nano panel misses $it", cards.contains(it)) }
        val panel = src("ui/settings/EngineCrashLoopPanel.kt")
        listOf("crashGuard.allowOneRetry()", "R.string.engine_crash_loop_retry", "crashGuard.recentCrashes()")
            .forEach { assertTrue("crash panel misses $it", panel.contains(it)) }
        val repair = src("ui/settings/RepairEngineButton.kt")
        listOf("tasks.running", "chat.busy", "app.repairEngine()")
            .forEach { assertTrue("repair button misses $it", repair.contains(it)) }
    }

    @Test fun `every new stitch string the four pages use is defined in both languages`() {
        val files =
            listOf(
                "src/main/java/dev/clavent/ui/settings/McpSkillsPage.kt",
                "src/main/java/dev/clavent/ui/settings/AppearancePage.kt",
                "src/main/java/dev/clavent/ui/settings/AboutPage.kt",
                "src/main/java/dev/clavent/ui/settings/DiagnosticsCards.kt",
                "src/main/java/dev/clavent/ui/DiagnosticsScreen.kt",
                "src/main/java/dev/clavent/ui/settings/EngineCrashLoopPanel.kt",
            )
        val pattern = Regex("""R\.string\.((?:mcp_|appearance_|about_|diag_)[a-z_0-9]+)""")
        val used =
            files.flatMap { path -> pattern.findAll(File(path).readText()).map { it.groupValues[1] }.toList() }.toSet()
        assertTrue(used.size > 15)
        listOf("values", "values-tr").forEach { d ->
            val xml =
                File("src/main/res/$d").listFiles()!!.filter { it.name.startsWith("strings") }
                    .joinToString { it.readText() }
            used.forEach { assertTrue("$d missing $it", xml.contains("name=\"$it\"")) }
        }
    }
}
