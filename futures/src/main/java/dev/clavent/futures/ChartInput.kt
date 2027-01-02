package dev.clavent.futures

/**
 * What the chart shows, packed as numbers for Blood (native/beyin/grafik/sahne.blood). Only prices and times go in:
 * no balance, size or key. [names] holds the titles the scene refers to by index.
 */
@Suppress("LongParameterList") // A size, a place and a finger: what one frame needs.
class ChartInput(
    candles: List<Candle>,
    drawings: List<Drawing>,
    positions: List<Position>,
) {
    enum class Level { ENTRY, STOP, TP }

    /** A position line carries its [kind] and [level]; a drawing carries the agent's own [text]. */
    data class Name(val kind: Kind? = null, val level: Level? = null, val text: String = "")

    val candles = candles.sortedBy { it.openTime }
    private val lines =
        positions.sortedBy { it.openedAt }.flatMap { p ->
            buildList {
                add(Name(p.kind, Level.ENTRY) to p.entry)
                if (p.stopKnown) add(Name(p.kind, Level.STOP) to p.stop)
                if (p.tpKnown) add(Name(p.kind, Level.TP) to p.tp)
            }
        }
    private val drawn = drawings.map { d -> d.copy(points = d.points.sortedBy { it.first }) }
    val names: List<Name> = lines.map { it.first } + drawn.map { Name(text = it.label) }

    private val tail: DoubleArray =
        buildList {
            this@ChartInput.candles.forEach { c ->
                add(c.openTime / 1000.0)
                add(c.open)
                add(c.high)
                add(c.low)
                add(c.close)
            }
            lines.forEach { (name, price) ->
                add(name.level!!.ordinal.toDouble())
                add(price)
            }
            drawn.forEach { d ->
                add(
                    when (d.type) {
                        DrawingType.TREND_LINE -> 0.0
                        DrawingType.LEVEL -> 1.0
                        DrawingType.ZONE -> 2.0
                    },
                )
                add(d.points.size.toDouble())
                d.points.forEach { (time, price) ->
                    add(time / 1000.0)
                    add(price)
                }
            }
        }.toDoubleArray()

    /** Sizes in pixels; [cursor] is the finger's x, null when nothing is held. */
    fun pack(
        width: Float,
        height: Float,
        density: Float,
        first: Double,
        count: Double,
        cursor: Float?,
    ): DoubleArray =
        doubleArrayOf(
            width.toDouble(), height.toDouble(), density.toDouble(), first, count, cursor?.toDouble() ?: Double.NaN,
            candles.size.toDouble(), lines.size.toDouble(), drawn.size.toDouble(),
        ) + tail
}
