package dev.clavent.futures

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartPayloadTest {
    private fun candle(
        time: Long,
        close: Double,
    ) = Candle(time, close, close + 1, close - 1, close, 10.0)

    @Test fun `payload carries candles rsi macd and drawings in time order`() {
        val candles = listOf(candle(3_000L, 103.0), candle(1_000L, 101.0), candle(2_000L, 102.0))
        val drawing =
            Drawing(
                DrawingType.TREND_LINE,
                listOf(3_000L to 103.0, 1_000L to 101.0),
                "trend",
            )
        val root = Json.parseToJsonElement(ChartPayload.build(candles, listOf(drawing), emptyList())).jsonObject
        val times = root["candles"]!!.jsonArray.map { it.jsonObject["time"]!!.jsonPrimitive.long }
        assertEquals(listOf(1L, 2L, 3L), times)
        assertEquals(3, root["rsi"]!!.jsonArray.size)
        assertEquals(3, root["macd"]!!.jsonArray.size)
        val points = root["drawings"]!!.jsonArray.single().jsonObject["points"]!!.jsonArray
        assertEquals(listOf(1L, 3L), points.map { it.jsonObject["time"]!!.jsonPrimitive.long })
    }

    @Test fun `position lines include entry stop tp`() {
        val position =
            Position(
                "p1",
                Kind.REAL,
                null,
                "BTCUSDT",
                Side.LONG,
                100.0,
                1.0,
                95.0,
                110.0,
                1_000L,
                1_000L,
            )
        val root = Json.parseToJsonElement(ChartPayload.build(emptyList(), emptyList(), listOf(position))).jsonObject
        val lines = root["lines"]!!.jsonArray
        assertEquals(setOf("entry", "stop", "tp"), lines.map { it.jsonObject["kind"]!!.jsonPrimitive.content }.toSet())
        assertTrue(lines.all { it.jsonObject["positionId"]!!.jsonPrimitive.content == "p1" })
    }

    @Test fun `unknown protective levels are not drawn`() {
        val position =
            Position(
                "p1",
                Kind.REAL,
                null,
                "BTCUSDT",
                Side.LONG,
                100.0,
                1.0,
                100.0,
                100.0,
                1_000L,
                1_000L,
                stopKnown = false,
                tpKnown = false,
            )
        val root = Json.parseToJsonElement(ChartPayload.build(emptyList(), emptyList(), listOf(position))).jsonObject
        assertEquals(listOf("entry"), root["lines"]!!.jsonArray.map { it.jsonObject["kind"]!!.jsonPrimitive.content })
    }

    @Test fun `payload contains no account balance or key fields`() {
        val json = ChartPayload.build(listOf(candle(1_000L, 100.0)), emptyList(), emptyList())
        val forbidden = setOf("balance", "equity", "apikey", "api_key", "secret", "key", "signature")

        fun inspect(element: JsonElement) {
            when (element) {
                is JsonObject ->
                    element.forEach { (name, child) ->
                        assertFalse(name.lowercase() in forbidden)
                        inspect(child)
                    }
                is JsonArray -> element.forEach(::inspect)
                else -> Unit
            }
        }
        inspect(Json.parseToJsonElement(json))
    }

    @Test fun captionReflectsSourceAndIsEncodedAsData() {
        val caption = "Demo · BTC \"quoted\""
        val payload = ChartPayload.build(emptyList(), emptyList(), emptyList(), caption)
        val parsed = Json.parseToJsonElement(payload).jsonObject
        assertEquals(JsonPrimitive(caption), parsed["caption"])
    }
}
