package dev.clavent.engine

import dev.clavent.engine.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OpenCode audit P0.5: Settings said "Embedded dsh is ready" as fixed text while the engine failed and DeepSeek was not
 * signed in. Ready is said only after a turn or a connection test on this route succeeded.
 */
class ModelReadinessTest {
    private val route = "deepseek-official/deepseek-flash"

    private fun r(
        engineError: String? = null,
        account: Boolean = true,
        signedIn: Boolean? = true,
        needsKey: Boolean = true,
        hasKey: Boolean = false,
        last: TurnOutcome? = null,
    ) = modelReadiness(engineError, account, signedIn, needsKey, hasKey, route, last)

    @Test
    fun `an engine that cannot start comes first`() {
        assertEquals(Readiness.ENGINE_FAILED, r(engineError = "channel closed", last = TurnOutcome(route, ok = true)))
    }

    @Test
    fun `the account route needs a sign-in`() {
        assertEquals(Readiness.SIGN_IN_NEEDED, r(signedIn = false, last = TurnOutcome(route, ok = true)))
    }

    @Test
    fun `a key provider needs its key`() {
        assertEquals(Readiness.KEY_NEEDED, r(account = false, hasKey = false))
        assertEquals(Readiness.UNTRIED, r(account = false, needsKey = false))
    }

    @Test
    fun `ready only after a success on this route`() {
        assertEquals(Readiness.UNTRIED, r())
        assertEquals(Readiness.READY, r(last = TurnOutcome(route, ok = true)))
        assertEquals(Readiness.UNTRIED, r(last = TurnOutcome("other/model", ok = true)))
        assertEquals(Readiness.LAST_FAILED, r(last = TurnOutcome(route, ok = false, error = "401")))
    }

    @Test
    fun `an unreadable account state does not claim signed out`() {
        assertEquals(Readiness.UNTRIED, r(signedIn = null))
    }

    @Test
    fun `the setup step counts a signed-in account or a key`() {
        assertTrue(credentialReady(account = true, signedIn = true, needsKey = true, hasKey = false))
        assertFalse(credentialReady(account = true, signedIn = false, needsKey = true, hasKey = true))
        assertFalse(credentialReady(account = true, signedIn = null, needsKey = true, hasKey = false))
        assertTrue(credentialReady(account = false, signedIn = null, needsKey = true, hasKey = true))
        assertTrue(credentialReady(account = false, signedIn = null, needsKey = false, hasKey = false))
        assertFalse(credentialReady(account = false, signedIn = null, needsKey = true, hasKey = false))
    }

    @Test
    fun `every state has a text in both languages`() {
        val names = listOf("ready_engine_failed", "ready_sign_in", "ready_key", "ready_last_failed", "ready_untried", "ready_ok")
        listOf("values", "values-tr").forEach { dir ->
            val xml = java.io.File("../engine/src/main/res/$dir/strings_engine.xml").readText()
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
    fun `the DeepSeek route uses the account only while it has no key`() {
        assertTrue(usesAccount(DshRoute.DEFAULT.provider, hasKey = false))
        assertFalse(usesAccount(DshRoute.DEFAULT.provider, hasKey = true))
        assertFalse(usesAccount("openrouter", hasKey = false))
    }

    @Test
    fun `a chat turn is refused before it starts when the route has no credential`() {
        assertEquals(
            R.string.chat_need_key,
            credentialBlock(account = false, signedIn = null, needsKey = true, hasKey = false),
        )
        assertEquals(
            R.string.chat_need_sign_in,
            credentialBlock(account = true, signedIn = false, needsKey = true, hasKey = false),
        )
        assertNull("a key is enough", credentialBlock(account = false, signedIn = null, needsKey = true, hasKey = true))
        assertNull("a keyless endpoint", credentialBlock(account = false, signedIn = null, needsKey = false, hasKey = false))
        assertNull("signed in", credentialBlock(account = true, signedIn = true, needsKey = true, hasKey = false))
        assertNull("unreadable account: the engine's own error shows", credentialBlock(account = true, signedIn = null, needsKey = true, hasKey = false))
    }

    @Test
    fun `the refusals have texts in both languages`() {
        listOf("values", "values-tr").forEach { dir ->
            val xml = java.io.File("../engine/src/main/res/$dir/strings_engine.xml").readText()
            listOf("chat_need_key", "chat_need_sign_in").forEach { assertTrue("$dir $it", xml.contains("name=\"$it\"")) }
        }
    }
}
