package dev.clavent.futures

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object ChartPayload {
    fun build(
        candles: List<Candle>,
        drawings: List<Drawing>,
        positions: List<Position>,
        caption: String? = null,
    ): String {
        val ordered = candles.sortedBy { it.openTime }
        val rsi = Indicators.rsi(ordered.map { it.close })
        val macd = Indicators.macd(ordered.map { it.close })
        return buildJsonObject {
            caption?.let { put("caption", it) }
            put(
                "candles",
                buildJsonArray {
                    ordered.forEach { candle ->
                        add(
                            buildJsonObject {
                                put("time", candle.openTime / 1000L)
                                put("open", candle.open)
                                put("high", candle.high)
                                put("low", candle.low)
                                put("close", candle.close)
                            },
                        )
                    }
                },
            )
            put(
                "rsi",
                buildJsonArray {
                    rsi.forEach { value -> add(value?.let { JsonPrimitive(it) } ?: JsonNull) }
                },
            )
            put(
                "macd",
                buildJsonArray {
                    macd.forEach { value -> add(value?.let { JsonPrimitive(it.hist) } ?: JsonNull) }
                },
            )
            put(
                "drawings",
                buildJsonArray {
                    drawings
                        .map { drawing -> drawing.copy(points = drawing.points.sortedBy { it.first }) }
                        .sortedBy { it.points.firstOrNull()?.first ?: Long.MAX_VALUE }
                        .forEach { drawing ->
                            add(
                                buildJsonObject {
                                    put("type", drawing.type.name)
                                    put("label", drawing.label)
                                    put(
                                        "points",
                                        buildJsonArray {
                                            drawing.points.forEach { (time, price) ->
                                                add(
                                                    buildJsonObject {
                                                        put("time", time / 1000L)
                                                        put("price", price)
                                                    },
                                                )
                                            }
                                        },
                                    )
                                },
                            )
                        }
                },
            )
            put(
                "lines",
                buildJsonArray {
                    positions.sortedBy { it.openedAt }.forEach { position ->
                        buildList {
                            add("entry" to position.entry)
                            if (position.stopKnown) add("stop" to position.stop)
                            if (position.tpKnown) add("tp" to position.tp)
                        }.forEach { (kind, price) ->
                            add(
                                buildJsonObject {
                                    put("positionId", position.id)
                                    put("kind", kind)
                                    put("price", price)
                                    put("side", position.side.name)
                                    put("positionKind", position.kind.name)
                                },
                            )
                        }
                    }
                },
            )
        }.toString()
    }
}
