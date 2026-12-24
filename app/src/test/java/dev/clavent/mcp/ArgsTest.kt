package dev.clavent.mcp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ArgsTest {
    private fun args(
        json: String,
        vararg allowed: String,
    ) = Args(Json.parseToJsonElement(json) as JsonObject, allowed.toSet())

    /** Runs [block], returning the rejection so its message can be used as the assertion message. */
    private inline fun expectToolArgError(block: () -> Unit): ToolArgumentException {
        try {
            block()
        } catch (e: ToolArgumentException) {
            return e
        }
        fail("expected ToolArgumentException")
        throw AssertionError("unreachable")
    }

    @Test
    fun `int parses whole numbers whether integral or not`() {
        assertEquals(5, args("""{"n":5}""", "n").int("n"))
        assertEquals(5, args("""{"n":5.0}""", "n").int("n"))
    }

    @Test
    fun `int rejects fractional huge and string values`() {
        val fractional = expectToolArgError { args("""{"n":1.9}""", "n").int("n") }
        assertTrue(fractional.message!!, fractional.message!!.contains("must be a whole number"))
        val huge = expectToolArgError { args("""{"n":1e300}""", "n").int("n") }
        assertTrue(huge.message!!, huge.message!!.contains("must be a whole number"))
        val string = expectToolArgError { args("""{"n":"5"}""", "n").int("n") }
        assertEquals("n must be a number", string.message)
    }

    @Test
    fun `missing int is null and reqInt throws a clear error`() {
        val a = args("{}", "n")
        assertNull("missing field must yield null", a.int("n"))
        assertEquals("n is required", expectToolArgError { a.reqInt("n") }.message)
    }

    @Test
    fun `long parses 64 bit integers and rejects fractions or strings`() {
        assertEquals(1_700_000_000_123L, args("""{"n":1700000000123}""", "n").long("n"))
        assertTrue(expectToolArgError { args("""{"n":1.5}""", "n").long("n") }.message!!.contains("64-bit"))
        assertEquals("n must be a number", expectToolArgError { args("""{"n":"5"}""", "n").long("n") }.message)
    }

    @Test
    fun `reqOneOf accepts a listed value`() {
        assertEquals("down", args("""{"dir":"down"}""", "dir").reqOneOf("dir", listOf("up", "down")))
    }

    @Test
    fun `reqOneOf rejects an unlisted value`() {
        val e = expectToolArgError { args("""{"dir":"sideways"}""", "dir").reqOneOf("dir", listOf("up", "down")) }
        assertEquals("dir must be one of up, down", e.message)
    }

    @Test
    fun `reqOneOf throws on a missing field`() {
        val a = args("{}", "dir")
        assertEquals("dir is required", expectToolArgError { a.reqOneOf("dir", listOf("up", "down")) }.message)
    }

    @Test
    fun `unknown fields are rejected`() {
        val e = expectToolArgError { args("""{"n":5,"extra":1}""", "n") }
        assertEquals("unknown field(s): extra", e.message)
    }
}
