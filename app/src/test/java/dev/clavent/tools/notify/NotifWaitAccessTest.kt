package dev.clavent.tools.notify

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolContext
import dev.clavent.ui.ScreenshotTestApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 2.0 report item 24: with notification access off, notif_wait must fail at once, not wait out the timeout. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class NotifWaitAccessTest {
    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ): Boolean = true
        }

    private fun wait(
        accessOk: Boolean,
        timeoutMs: Int = 5_000,
    ) = runBlocking {
        val tool =
            notifyTools(RuntimeEnvironment.getApplication(), NotificationStore(), { null }, accessOk = { accessOk })
                .single { it.name == "notif_wait" }
        tool.execute(
            buildJsonObject { put("timeoutMs", JsonPrimitive(timeoutMs)) },
            ctx,
        )
    }

    @Test fun `access off returns needs-user immediately instead of waiting`() {
        val result = wait(accessOk = false)
        assertEquals(Effect.NEEDS_USER, result.effect)
        assertTrue(result.text, result.text.contains("Notification access is off"))
        assertTrue(result.text, result.text.contains("Settings > Notification access"))
    }

    @Test fun `access on waits and times out as before`() {
        val result = wait(accessOk = true)
        assertEquals(Effect.NO_CHANGE, result.effect)
        assertTrue(result.text, result.text.contains("No new message within 5 s"))
    }
}
