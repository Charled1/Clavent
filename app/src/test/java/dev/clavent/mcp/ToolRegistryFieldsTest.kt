package dev.clavent.mcp

import dev.clavent.tools.approve.ApproveTool
import dev.clavent.tools.notify.NotifReadTool
import dev.clavent.tools.notify.NotificationStore
import dev.clavent.tools.system.ShellTool
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every tool exposed by phone-mcp must carry complete metadata. ToolRegistry.handler needs an Android Context,
 * so this seam builds the production tools that are constructible on the JVM without a device.
 */
class ToolRegistryFieldsTest {
    private val tools: List<PhoneTool> =
        listOf(
            NotifReadTool(NotificationStore()),
            ShellTool(null),
            ApproveTool { _, _ -> "" },
        )

    @Test fun `every tool has complete metadata`() {
        assertTrue("no tools built", tools.isNotEmpty())
        tools.forEach { tool ->
            assertFalse("blank name for ${tool::class.simpleName}", tool.name.isBlank())
            assertTrue("blank description for ${tool.name}", tool.description.isNotBlank())
            assertTrue("description missing Policy: line for ${tool.name}", tool.description.contains("Policy:"))
            assertTrue(
                "inputSchema is not a non-empty JsonObject for ${tool.name}",
                tool.inputSchema is JsonObject && tool.inputSchema.isNotEmpty(),
            )
            assertNotNull("risk missing for ${tool.name}", tool.risk)
            assertFalse("blank group for ${tool.name}", tool.group.isBlank())
        }
    }
}
