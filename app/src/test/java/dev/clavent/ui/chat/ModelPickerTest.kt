package dev.clavent.ui.chat

import androidx.compose.foundation.layout.Column
import dev.clavent.automation.TaskToolSelection
import dev.clavent.engine.DshRoute
import dev.clavent.engine.ProviderSpec
import dev.clavent.health.ui.lastReading
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.settings.SUBAGENT_TOOL_GROUPS
import dev.clavent.ui.toolNameRes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneOffset

/** Names the user reads where the app used to show ids or a bare clock. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h844dp-xhdpi")
class ModelPickerTest {
    @Test fun aProviderIsCalledByItsName() {
        val specs = listOf(ProviderSpec("opengo", "OpenCode Go", "https://example.com", "openai", listOf("m")))
        assertEquals("OpenCode Go", providerName("opengo", specs, "DeepSeek hesabın"))
        assertEquals("DeepSeek hesabın", providerName(DshRoute.DEFAULT.provider, specs, "DeepSeek hesabın"))
        assertEquals("a removed provider keeps its id", "gone", providerName("gone", specs, "DeepSeek hesabın"))
    }

    @Test fun everyToolTheUserCanAllowHasWords() {
        val tools = SUBAGENT_TOOL_GROUPS.flatMap { it.tools } + TaskToolSelection.SUGGESTED
        assertEquals(emptyList<String>(), tools.filter { toolNameRes(it) == null })
        assertEquals(toolNameRes("screen_tap"), toolNameRes("mcp__phone__screen_tap"))
        assertNull(toolNameRes("someone_elses_tool"))
    }

    @Test fun theLastReadingSaysItsDay() {
        val harness = ComposeRenderHarness()
        try {
            val at = Instant.parse("2026-12-16T09:32:00Z").toEpochMilli()
            val activity =
                harness.render {
                    Column {
                        androidx.compose.material3.Text(lastReading("elle girildi", at, ZoneOffset.UTC, today = true))
                        androidx.compose.material3.Text(lastReading("elle girildi", at, ZoneOffset.UTC, today = false))
                    }
                }
            val said = harness.allTexts(activity)
            val today = "Son ölçüm bugün 09:32 · elle girildi"
            assertEquals(listOf(today, "Son ölçüm 16 Aralık 09:32 · elle girildi"), said)
        } finally {
            harness.dispose()
        }
    }
}
