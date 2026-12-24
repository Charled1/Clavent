package dev.clavent.futures

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolContext
import dev.clavent.sports.Kv
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PriceAlertsTest {
    private class MapKv : Kv {
        val map = HashMap<String, String>()

        override fun get(key: String) = map[key]

        override fun put(
            key: String,
            value: String?,
        ) {
            if (value == null) map.remove(key) else map[key] = value
        }
    }

    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ) = true
        }

    private val prices = mutableMapOf("BTCUSDT" to 60_000.0, "ETHUSDT" to 3_000.0)
    private val kv = MapKv()
    private val store = PriceAlertStore(kv)
    private val tools = priceAlertTools(store, { s: String -> prices[s] ?: throw BinanceError.Rejected(-1121, "Invalid symbol.") }, { 1_000L })

    private fun call(
        name: String,
        vararg args: Pair<String, String>,
    ) = runBlocking { tools.first { it.name == name }.execute(buildJsonObject { args.forEach { (k, v) -> put(k, JsonPrimitive(v)) } }, ctx) }

    @Test
    fun `an above alert fires at or over its level, a below one at or under`() {
        val up = PriceAlert("a", "BTCUSDT", above = true, level = 65_000.0, note = null, createdAt = 0)
        val down = PriceAlert("b", "ETHUSDT", above = false, level = 2_800.0, note = null, createdAt = 0)
        assertEquals(emptyList<PriceAlert>(), PriceAlerts.fired(listOf(up, down), mapOf("BTCUSDT" to 64_999.0, "ETHUSDT" to 2_801.0)))
        assertEquals(listOf(up, down), PriceAlerts.fired(listOf(up, down), mapOf("BTCUSDT" to 65_000.0, "ETHUSDT" to 2_800.0)))
        assertEquals(emptyList<PriceAlert>(), PriceAlerts.fired(listOf(up), emptyMap()))
    }

    @Test
    fun `create stores the alert with the side taken from the current price`() {
        val r = call("price_alert_create", "symbol" to "btcusdt", "price" to "65000", "note" to "kırılım")
        assertEquals(Effect.CHANGED, r.effect)
        val saved = store.all().single()
        assertEquals("BTCUSDT", saved.symbol)
        assertTrue(saved.above)
        assertEquals(65_000.0, saved.level, 0.0)
        call("price_alert_create", "symbol" to "ETHUSDT", "price" to "2800.5")
        assertEquals(false, store.all().first { it.symbol == "ETHUSDT" }.above)
    }

    @Test
    fun `create refuses an unknown symbol, a bad price and a level equal to the current price`() {
        assertEquals(Effect.FAILED, call("price_alert_create", "symbol" to "NOPEUSDT", "price" to "1").effect)
        assertEquals(Effect.FAILED, call("price_alert_create", "symbol" to "BTCUSDT", "price" to "abc").effect)
        assertEquals(Effect.FAILED, call("price_alert_create", "symbol" to "BTCUSDT", "price" to "-5").effect)
        assertEquals(Effect.FAILED, call("price_alert_create", "symbol" to "BTCUSDT", "price" to "60000").effect)
        assertEquals(0, store.all().size)
    }

    @Test
    fun `at most MAX alerts are kept`() {
        repeat(PriceAlertStore.MAX) { call("price_alert_create", "symbol" to "BTCUSDT", "price" to "${70_000 + it}") }
        assertEquals(Effect.FAILED, call("price_alert_create", "symbol" to "BTCUSDT", "price" to "99999").effect)
        assertEquals(PriceAlertStore.MAX, store.all().size)
    }

    @Test
    fun `list shows the alerts and delete removes one by id`() {
        call("price_alert_create", "symbol" to "BTCUSDT", "price" to "65000")
        val id = store.all().single().id
        assertTrue(call("price_alert_list").text.contains(id))
        assertEquals(Effect.CHANGED, call("price_alert_delete", "id" to id).effect)
        assertEquals(0, store.all().size)
        assertEquals(Effect.FAILED, call("price_alert_delete", "id" to id).effect)
        assertTrue(call("price_alert_list").text.contains("No price alerts"))
    }

    @Test
    fun `the watcher posts a fired alert once and removes it, a failed read keeps the alert`() {
        call("price_alert_create", "symbol" to "BTCUSDT", "price" to "65000")
        call("price_alert_create", "symbol" to "ETHUSDT", "price" to "2800")
        val posted = mutableListOf<Pair<PriceAlert, Double>>()
        val watcher =
            PriceAlertWatcher(store, { s -> if (s == "ETHUSDT") error("network") else prices.getValue(s) }) { a, p -> posted += a to p }
        runBlocking { watcher.tick() }
        assertEquals(0, posted.size)
        prices["BTCUSDT"] = 65_100.0
        runBlocking { watcher.tick() }
        runBlocking { watcher.tick() }
        assertEquals(listOf("BTCUSDT"), posted.map { it.first.symbol })
        assertEquals(65_100.0, posted.single().second, 0.0)
        assertEquals(listOf("ETHUSDT"), store.all().map { it.symbol })
    }

    @Test
    fun `the store survives a restart`() {
        call("price_alert_create", "symbol" to "BTCUSDT", "price" to "65000", "note" to "kırılım")
        val again = PriceAlertStore(kv).all().single()
        assertEquals("kırılım", again.note)
    }
}
