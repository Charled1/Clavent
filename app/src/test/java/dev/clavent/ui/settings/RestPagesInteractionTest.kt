package dev.clavent.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.clavent.R
import dev.clavent.chat.Skill
import dev.clavent.decision.DecisionConfig
import dev.clavent.decision.DecisionService
import dev.clavent.decision.DecisionStats
import dev.clavent.engine.BuiltinSubagentTemplates
import dev.clavent.engine.SubagentTemplateDef
import dev.clavent.mcp.RemoteMcpServer
import dev.clavent.selfadb.PrivilegedBackendChoice
import dev.clavent.shizuku.ShizukuState
import dev.clavent.tools.screen.AccessibilityState
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.search.ArchiveFilter
import dev.clavent.ui.search.archiveFolderName
import dev.clavent.ui.search.archivePlaceWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h2400dp-xhdpi")
class RestPagesInteractionTest {
    private fun with(block: (ComposeRenderHarness) -> Unit) {
        val harness = ComposeRenderHarness()
        try {
            block(harness)
        } finally {
            harness.dispose()
        }
    }

    private val own = SubagentTemplateDef("liste", "Liste", "Liste yapar", "Yap.", listOf("web_search", "bilinmeyen_arac"))

    @Test fun aHelpersToolsAreSaidByKind() {
        assertEquals(listOf(R.string.subagent_tools_web), helperToolGroups(own.allowedTools))
        assertTrue(hasOtherTools(own.allowedTools))
        BuiltinSubagentTemplates.list.forEach { assertTrue(it.id, helperToolGroups(it.allowedTools).isNotEmpty()) }
    }

    @Test fun onlyTheUsersOwnHelperCanBeEditedOrDeleted() =
        with { harness ->
            val done = mutableListOf<String>()
            val activity =
                harness.render {
                    SubagentTemplatesContent(BuiltinSubagentTemplates.list + own, { done += "new" }, { done += "edit ${it.id}" }) { done += "delete ${it.id}" }
                }
            harness.assertTextGone(activity, activity.getString(R.string.subagent_template_edit))
            harness.click(activity, "Liste")
            harness.click(activity, activity.getString(R.string.subagent_template_edit))
            harness.click(activity, activity.getString(R.string.history_delete))
            harness.click(activity, activity.getString(R.string.subagent_templates_new))
            assertEquals(listOf("edit liste", "delete liste", "new"), done)
        }

    @Test fun theEditorSavesWhatWasChosen() =
        with { harness ->
            var saved: SubagentTemplateDef? = null
            val activity =
                harness.render {
                    SubagentTemplateEditor(own, emptySet(), {}) {
                        saved = it
                        null
                    }
                }
            harness.click(activity, activity.getString(R.string.subagent_tools_shell))
            harness.click(activity, activity.getString(R.string.tool_bash))
            harness.click(activity, activity.getString(R.string.dialog_save))
            assertEquals(own.copy(allowedTools = listOf("web_search", "bash")), saved)
        }

    @Test fun theDecisionModelIsTurnedOnFromTheSentence() =
        with { harness ->
            var config by mutableStateOf(DecisionConfig(enabled = false, filter = false, service = DecisionService.TYPESAFE))
            val actions = DecisionActions({ f -> config = f(config) }, {}, {}, { null }, { _, _ -> }, {})
            val activity =
                harness.render { DecisionContent(DecisionUiState(config, null, DecisionStats.Snapshot(), false, emptyList()), actions) }
            harness.assertTextGone(activity, activity.getString(R.string.decision_filter))
            harness.clickWord(activity, activity.getString(R.string.decision_word_rules))
            harness.click(activity, activity.getString(R.string.decision_pick_model))
            assertTrue(config.enabled && config.filter && config.screenState && config.describedTap && config.intent && config.routes)
            harness.assertTextShown(activity, activity.getString(R.string.decision_live_idle))
            harness.clickWord(activity, activity.getString(R.string.decision_via_typesafe))
            harness.click(activity, activity.getString(R.string.decision_service_openrouter))
            assertEquals(DecisionService.OPENROUTER, config.service)
            harness.clickWord(activity, activity.getString(R.string.decision_word_model))
            harness.click(activity, activity.getString(R.string.decision_pick_rules))
            assertFalse(config.enabled)
        }

    private val all = PhoneGiven(shizuku = true, ownLink = false, AccessibilityState.BOUND, listener = true, battery = true)

    @Test fun thePhoneSaysOnlyWhatIsReallyMissing() {
        val both = PrivilegedBackendChoice.BOTH_SHIZUKU_FIRST
        assertEquals(emptyList<Int>(), phoneMissing(all, both))
        assertEquals("the own link is enough", emptyList<Int>(), phoneMissing(all.copy(shizuku = false, ownLink = true), both))
        assertEquals(listOf(R.string.control_miss_own), phoneMissing(all, PrivilegedBackendChoice.SELF_ADB_ONLY))
        assertEquals(
            listOf(R.string.control_miss_shizuku),
            phoneMissing(all.copy(shizuku = false, ownLink = true), PrivilegedBackendChoice.SHIZUKU_ONLY),
        )
        assertEquals("another tool holds it", emptyList<Int>(), phoneMissing(all.copy(accessibility = AccessibilityState.ENABLED_NOT_BOUND), both))
        assertEquals(
            listOf(R.string.control_miss_screen, R.string.control_miss_listener, R.string.control_miss_battery),
            phoneMissing(all.copy(accessibility = AccessibilityState.OFF, listener = false, battery = false), both),
        )
    }

    @Test fun theWayOfTheCommandsIsPickedInItsSheet() =
        with { harness ->
            var picked: PrivilegedBackendChoice? = null
            val activity = harness.render { BackendWays(PrivilegedBackendChoice.SHIZUKU_ONLY) { picked = it } }
            harness.click(activity, activity.getString(R.string.settings_privileged_backend_self_adb))
            assertEquals(PrivilegedBackendChoice.SELF_ADB_ONLY, picked)
        }

    @Test fun shizukuOffersTheOneThingItNeeds() {
        fun tapped(
            state: ShizukuState,
            label: Int,
        ): String {
            var done = ""
            with { harness ->
                val activity = harness.render { ShizukuLines(state, null, { done = "ask" }, { done = "refresh" }) { done = "apply" } }
                harness.click(activity, activity.getString(label))
            }
            return done
        }
        assertEquals("ask", tapped(ShizukuState.NO_PERMISSION, R.string.go_grant))
        assertEquals("refresh", tapped(ShizukuState.NOT_RUNNING, R.string.diag_refresh))
        assertEquals("apply", tapped(ShizukuState.READY, R.string.control_apply))
    }

    @Test fun aServerOpensItsActionsAndASkillItsPreview() =
        with { harness ->
            val done = mutableListOf<String>()
            val activity =
                harness.render {
                    RemoteServerRow(RemoteMcpServer("pc", "Köprü", "http://10.0.0.9:8800/mcp"), true, {}, { done += "remove" }) { done += "edit" }
                    SkillRow(Skill("ozet", "Özet yapar", true, false), null, true, {}) { done += "view" }
                }
            harness.assertTextShown(activity, "10.0.0.9:8800")
            harness.click(activity, "Köprü")
            harness.click(activity, activity.getString(R.string.mcp_server_edit))
            harness.click(activity, activity.getString(R.string.remove))
            harness.click(activity, "ozet")
            assertEquals(listOf("edit", "remove", "view"), done)
        }

    @Test fun theComputerCopiesStandBehindTheirLine() =
        with { harness ->
            val activity = harness.render { PhoneServerLines(51234, {}) { PcConnectRows(it) } }
            harness.assertTextGone(activity, activity.getString(R.string.pc_connect_copy_token))
            harness.click(activity, activity.getString(R.string.pc_connect_title))
            harness.assertTextShown(activity, activity.getString(R.string.pc_connect_copy_token))
        }

    @Test fun theArchiveNamesItsPlacesAndFolder() {
        assertEquals(ArchiveFilter.entries.size, ArchiveFilter.entries.map(::archivePlaceWord).toSet().size)
        assertEquals("Belgeler/PDF", archiveFolderName("content://ornek/tree/primary%3ABelgeler%2FPDF"))
        assertEquals("primary:", archiveFolderName("content://ornek/tree/primary%3A"))
    }
}
