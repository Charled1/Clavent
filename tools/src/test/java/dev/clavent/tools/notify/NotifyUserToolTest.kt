package dev.clavent.tools.notify

import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NotifyUserToolTest {
    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ): Boolean = true
        }

    private fun tool(
        posted: MutableList<NotifyUserSpec.NotificationSpec> = mutableListOf(),
        postResult: Boolean = true,
        tasksOn: () -> Boolean = { true },
    ): NotifyUserTool =
        NotifyUserTool(
            post = { spec ->
                posted += spec
                postResult
            },
            tasksOn = tasksOn,
        )

    private fun execute(
        tool: NotifyUserTool,
        title: String?,
        text: String?,
    ) = runBlocking {
        tool.execute(
            buildJsonObject {
                if (title != null) put("title", title)
                if (text != null) put("text", text)
            },
            ctx,
        )
    }

    @Test fun `metadata is WRITE in the notify group and mentions connectors`() {
        val tool = tool()
        assertEquals("notify_user", tool.name)
        assertEquals(Risk.WRITE, tool.risk)
        assertEquals("notify", tool.group)
        assertTrue(tool.description.contains("connector", ignoreCase = true))
        assertTrue(tool.description.contains("Policy:"))
    }

    @Test fun `valid call confirms posting without claiming the user saw it`() {
        val posted = mutableListOf<NotifyUserSpec.NotificationSpec>()
        val result = execute(tool(posted), "Fatura", "Yeni fatura geldi")
        assertEquals(Effect.CHANGED, result.effect)
        assertEquals("Notification posted to Android.", result.text)
        assertEquals(1, posted.size)
        assertEquals("tasks", posted.single().channelId)
        assertEquals("Fatura", posted.single().title)
        assertEquals("Yeni fatura geldi", posted.single().text)
    }

    @Test fun `missing or blank title or text is rejected`() {
        val tool = tool()
        assertThrows(ToolArgumentException::class.java) { execute(tool, null, "x") }
        assertThrows(ToolArgumentException::class.java) { execute(tool, "x", null) }
        assertThrows(ToolArgumentException::class.java) { execute(tool, "   ", "x") }
        assertThrows(ToolArgumentException::class.java) { execute(tool, "x", "  ") }
    }

    @Test fun `overlong title or text is rejected`() {
        val tool = tool()
        assertThrows(ToolArgumentException::class.java) { execute(tool, "t".repeat(81), "x") }
        assertThrows(ToolArgumentException::class.java) { execute(tool, "x", "t".repeat(501)) }
    }

    @Test fun `spec trims and truncates to the maxima on the tasks channel`() {
        val spec = NotifyUserSpec.build("  " + "t".repeat(90) + "  ", "  " + "x".repeat(600) + " ")
        assertEquals("tasks", spec.channelId)
        assertEquals(NotifyUserSpec.MAX_TITLE_LENGTH, spec.title.length)
        assertEquals(NotifyUserSpec.MAX_TEXT_LENGTH, spec.text.length)
        assertEquals("Başlık", NotifyUserSpec.build("  Başlık ", " gövde ").title)
        assertEquals("gövde", NotifyUserSpec.build("Başlık", " gövde ").text)
    }

    @Test fun `notification id is deterministic for the same content`() {
        val a = NotifyUserSpec.build("Fatura", "geldi")
        val b = NotifyUserSpec.build("Fatura", "geldi")
        assertEquals(NotifyUserSpec.notificationId(a), NotifyUserSpec.notificationId(b))
        assertTrue(NotifyUserSpec.notificationId(a) > 0)
    }

    @Test fun `tasks notifications off means nothing is posted`() {
        val posted = mutableListOf<NotifyUserSpec.NotificationSpec>()
        val result = execute(tool(posted, tasksOn = { false }), "Fatura", "geldi")
        assertEquals(Effect.NEEDS_USER, result.effect)
        assertTrue(posted.isEmpty())
    }

    @Test fun `a failed post reports failure without the content`() {
        val result = execute(tool(postResult = false), "Fatura", "geldi")
        assertEquals(Effect.FAILED, result.effect)
        assertTrue(result.text.contains("Fatura").not())
        assertTrue(result.text.contains("geldi").not())
    }
}
