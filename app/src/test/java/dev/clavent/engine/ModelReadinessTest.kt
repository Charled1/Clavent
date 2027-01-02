package dev.clavent.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * OpenCode audit P0.5: Settings said "Embedded dsh is ready" as fixed text while the engine failed and DeepSeek was not
 * signed in. Ready is said only after a turn or a connection test on this route succeeded.
 */
class ModelReadinessTest {
    private val route = "deepseek-official/deepseek-flash"

    private fun r(
        engineError: String? = null,
        needsKey: Boolean = true,
        hasKey: Boolean = true,
        last: TurnOutcome? = null,
    ) = modelReadiness(engineError == null, needsKey, hasKey, route, last)

    @Test
    fun `an engine that cannot start comes first`() {
        assertEquals(Readiness.ENGINE_FAILED, r(engineError = "channel closed", last = TurnOutcome(route, ok = true)))
    }

    @Test
    fun `a key provider needs its key`() {
        assertEquals(Readiness.KEY_NEEDED, r(hasKey = false))
        assertEquals(Readiness.UNTRIED, r(needsKey = false, hasKey = false))
    }

    @Test
    fun `ready only after a success on this route`() {
        assertEquals(Readiness.UNTRIED, r())
        assertEquals(Readiness.READY, r(last = TurnOutcome(route, ok = true)))
        assertEquals(Readiness.UNTRIED, r(last = TurnOutcome("other/model", ok = true)))
        assertEquals(Readiness.LAST_FAILED, r(last = TurnOutcome(route, ok = false, error = "401")))
    }

    @Test
    fun setupChecksTheRequiredKey() {
        assertTrue(credentialReady(needsKey = true, hasKey = true))
        assertTrue(credentialReady(needsKey = false, hasKey = false))
        assertFalse(credentialReady(needsKey = true, hasKey = false))
    }

    @Test
    fun `every state has a text in both languages`() {
        val names = listOf("ready_engine_failed", "ready_offline", "ready_key", "ready_last_failed", "ready_untried", "ready_ok")
        listOf("values", "values-tr").forEach { dir ->
            val xml = File("../engine/src/main/res/$dir/strings_engine.xml").readText()
            names.forEach { assertTrue("$dir $it", xml.contains("name=\"$it\"")) }
        }
    }

    @Test
    fun `a finished dsh turn is recorded, a stopped one or another engine is not`() {
        assertEquals(TurnOutcome("p/m", true), turnOutcome(dsh = true, stopped = false, isError = false, error = null, route = "p/m"))
        assertEquals(TurnOutcome("p/m", false, "401"), turnOutcome(dsh = true, stopped = false, isError = true, error = "401", route = "p/m"))
        assertNull(turnOutcome(dsh = true, stopped = true, isError = false, error = null, route = "p/m"))
        assertNull(turnOutcome(dsh = false, stopped = false, isError = false, error = null, route = "p/m"))
    }

    @Test
    fun `a chat turn is refused before it starts when the route has no credential`() {
        assertEquals(
            R.string.chat_need_key,
            credentialBlock(needsKey = true, hasKey = false),
        )
        assertNull("a key is enough", credentialBlock(needsKey = true, hasKey = true))
        assertNull("a keyless endpoint", credentialBlock(needsKey = false, hasKey = false))
    }

    @Test
    fun `the refusals have texts in both languages`() {
        listOf("values", "values-tr").forEach { dir ->
            val xml = File("../engine/src/main/res/$dir/strings_engine.xml").readText()
            listOf("chat_need_key").forEach { assertTrue("$dir $it", xml.contains("name=\"$it\"")) }
        }
    }
}
