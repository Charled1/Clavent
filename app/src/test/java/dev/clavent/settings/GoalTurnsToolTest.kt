package dev.clavent.settings

import dev.clavent.futures.FuturesSettingsTest
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolContext
import dev.clavent.signal.Area
import dev.clavent.signal.MindSettings
import dev.clavent.signal.MindStore
import dev.clavent.signal.MindWords
import dev.clavent.signal.Share
import dev.clavent.signal.mindTools
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Locale

/** ADR-0106: the agent may take work turns away from the goals, only the user can give more. */
class GoalTurnsToolTest {
    @get:Rule val folder = TemporaryFolder()

    private val s = AppSettings(FuturesSettingsTest.FakePrefs())

    private val port =
        object : MindSettings {
            override fun enabled() = true

            override fun night() = s.mindNight.value

            override fun setNight(on: Boolean) = s.setMindNight(on)

            override fun dayWakes() = s.mindDayWakes.value

            override fun setDayWakes(n: Int) = s.setMindDayWakes(n)

            override fun shares(): Map<Area, Share> = s.mindShares.value

            override fun goalTurns() = s.goals.perDay.value

            override fun setGoalTurns(n: Int) = s.goals.setPerDay(n)

            override fun nightTools() = s.ownToolsPerWeek.value

            override fun setNightTools(n: Int) = s.setOwnToolsPerWeek(n)
        }

    private val silent =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ) = false
        }

    private fun set(
        n: Int,
        key: String = "goal_turns",
    ) =
        runBlocking {
            mindTools(MindStore(folder.root), port, MindWords({ Locale.ROOT }) { _, _ -> "" })
                .single { it.name == "proactive_settings" }
                .execute(JsonObject(mapOf(key to JsonPrimitive(n))), silent)
        }

    @Test
    fun `the agent can only lower the turns a day`() {
        assertEquals(Effect.FAILED, set(4).effect)
        assertEquals(3, s.goals.perDay.value)
        assertEquals(Effect.CHANGED, set(1).effect)
        assertEquals(1, s.goals.limits.perDay)
        assertEquals(Effect.FAILED, set(2).effect)
        assertEquals(Effect.FAILED, set(-1).effect)
        assertEquals(1, s.goals.perDay.value)
    }

    @Test
    fun `the agent can set how many tools of its own it writes a week`() {
        assertEquals(2, s.ownToolsPerWeek.value)
        assertEquals(Effect.FAILED, set(4, "night_tools").effect)
        assertEquals(Effect.NO_CHANGE, set(2, "night_tools").effect)
        assertEquals(Effect.CHANGED, set(0, "night_tools").effect)
        assertEquals(0, s.ownToolsPerWeek.value)
    }
}
