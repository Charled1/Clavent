package dev.clavent.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Stitch 42: templates become preset rows + the android-subagent-templates row + the subagent tool's preset enum. */
class AppLayerPatchTemplatesTest {
    private val helper =
        SubagentTemplateDef(
            id = "my-helper",
            name = "My helper",
            description = "Helps with things",
            instructions = "Say \"hi\"\nthen stop.",
            allowedTools = listOf("read", "budget_status"),
        )

    @Test fun noTemplatesMeansNoTemplateRows() {
        assertEquals("", AppLayerPatch.subagentTemplatesPatch(emptyList()))
    }

    @Test fun templatesBecomePresetsTheSubagentToolMaySelect() {
        val out = AppLayerPatch.subagentTemplatesPatch(listOf(helper))
        assertTrue(out.startsWith("- insert:"))
        assertTrue(out.contains("id: agent-preset-registry"))
        assertTrue(out.contains("name: '@deepseek-ai/dsh-agent-preset-registry'"))
        assertTrue(out.contains("id: preset-my-helper"))
        assertTrue(out.contains("name: '@deepseek-ai/dsh-agent-preset'"))
        assertTrue(out.contains("\"id\":\"my-helper\""))
        assertTrue(out.contains("\"description\":\"Helps with things\""))
        assertTrue(out.contains("\"plugins\":[]"))
        assertTrue(out.contains("id: android-subagent-templates"))
        assertTrue(out.contains("name: '@dsh-android/plugin-guard/subagent-templates'"))
        assertTrue(out.contains("\"instructions\":\"Say \\\"hi\\\"\\nthen stop.\""))
        assertTrue(out.contains("\"allowedTools\":[\"read\",\"budget_status\"]"))
    }

    @Test fun theToolEnumListsTemplateIdsButNotTheRegistryDefault() {
        val out = AppLayerPatch.subagentTemplatesPatch(BuiltinSubagentTemplates.list + helper)
        val toolRow = out.substringAfter("- id: tool-subagent")
        assertTrue(toolRow.contains("provider: spawn"))
        assertTrue(toolRow.contains("toolName: subagent"))
        assertTrue(
            toolRow.contains(
                "allowedAgentPresets: [" +
                    "\"researcher\",\"budget-analyst\",\"calendar-organizer\"," +
                    "\"document-maker\",\"screen-operator\",\"my-helper\"]",
            ),
        )
        assertFalse(toolRow.contains("allowedAgentPresets: [\"cp-standard\""))
        // The default preset itself is declared, so the registry always has a valid default.
        assertTrue(out.contains("\"id\":\"cp-standard\""))
    }
}
