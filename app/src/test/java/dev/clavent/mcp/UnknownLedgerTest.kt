package dev.clavent.mcp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnknownLedgerTest {
    private var clock = 1_000L
    private val ledger = UnknownLedger { clock }

    private fun args(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject

    @Test
    fun `same args match`() {
        ledger.record("s", "screen_tap", args("""{"node":"n3"}"""))
        assertTrue(ledger.contains("s", "screen_tap", args("""{"node":"n3"}""")))
    }

    @Test
    fun `reordered and nested args match`() {
        ledger.record("s", "t", args("""{"a":1,"b":{"y":2,"x":1}}"""))
        assertTrue(ledger.contains("s", "t", args("""{"b":{"x":1,"y":2},"a":1}""")))
    }

    @Test
    fun `different value does not match`() {
        ledger.record("s", "t", args("""{"a":1}"""))
        assertFalse(ledger.contains("s", "t", args("""{"a":2}""")))
    }

    @Test
    fun `different owner does not match`() {
        ledger.record("s1", "t", args("""{"a":1}"""))
        assertFalse(ledger.contains("s2", "t", args("""{"a":1}""")))
    }

    @Test
    fun oldObservationCannotClearAReplacementWithTheSameArguments() {
        val target = args("{}")
        ledger.record("s", "write", target)
        val complete = ledger.beginRead("s") { true }
        ledger.record("s", "write", target)
        complete()
        assertTrue(ledger.contains("s", "write", target))
    }

    @Test
    fun `entry expires after TTL`() {
        ledger.record("s", "t", args("{}"))
        clock += UnknownLedger.TTL_MS + 1
        assertFalse(ledger.contains("s", "t", args("{}")))
    }

    @Test
    fun `oldest drops past MAX`() {
        repeat(UnknownLedger.MAX + 1) { ledger.record("s", "t", args("""{"i":$it}""")) }
        assertFalse(ledger.contains("s", "t", args("""{"i":0}""")))
        assertTrue(ledger.contains("s", "t", args("""{"i":${UnknownLedger.MAX}}""")))
    }

    @Test
    fun `clear removes the entry`() {
        ledger.record("s", "t", args("{}"))
        ledger.clear("s", "t", args("{}"))
        assertFalse(ledger.contains("s", "t", args("{}")))
    }

    @Test
    fun `dropOwner removes only that owner`() {
        ledger.record("s1", "t", args("{}"))
        ledger.record("s2", "t", args("{}"))
        ledger.dropOwner("s1")
        assertFalse(ledger.contains("s1", "t", args("{}")))
        assertTrue(ledger.contains("s2", "t", args("{}")))
    }
}
