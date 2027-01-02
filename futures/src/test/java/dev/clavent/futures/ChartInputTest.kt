package dev.clavent.futures

import dev.clavent.brain.ChartGeometry
import dev.clavent.brain.ChartScene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class ChartInputTest {
    private val candles = List(60) { i -> (100.0 + i % 7).let { Candle(i * 3_600_000L, it - 0.5, it + 1, it - 1, it, 10.0) } }

    private fun position(known: Boolean) = Position("p1", Kind.REAL, null, "BTCUSDT", Side.LONG, 102.0, 1.0, 100.0, 105.0, 1_000L, 1_000L, stopKnown = known, tpKnown = known)

    private fun scene(
        input: ChartInput,
        first: Double = 0.0,
        count: Double = 60.0,
        cursor: Float? = null,
    ) = ChartGeometry.scene(input.pack(400f, 500f, 1f, first, count, cursor))

    private fun ChartScene.all(kind: Int) = (0 until size).filter { kind(it) == kind }

    @Test fun `candles and drawing points go in by time`() {
        val drawing = Drawing(DrawingType.TREND_LINE, listOf(3_000L to 103.0, 1_000L to 101.0), "trend")
        val packed = ChartInput(candles.reversed(), listOf(drawing), emptyList()).pack(400f, 500f, 1f, 0.0, 60.0, null)
        assertEquals(0.0, packed[9], 0.0)
        assertEquals(3600.0, packed[14], 0.0)
        assertEquals(listOf(0.0, 2.0, 1.0, 101.0, 3.0, 103.0), packed.takeLast(6))
    }

    @Test fun `unknown protective levels are not drawn`() {
        assertEquals(listOf(ChartInput.Level.ENTRY), ChartInput(candles, emptyList(), listOf(position(false))).names.map { it.level })
        assertEquals(ChartInput.Level.entries, ChartInput(candles, emptyList(), listOf(position(true))).names.map { it.level })
    }

    @Test fun `the scene names each level where its price is`() {
        assumeTrue(ChartGeometry.nativeReady)
        val drawing = Drawing(DrawingType.LEVEL, listOf(0L to 101.0), "support")
        val input = ChartInput(candles, listOf(drawing), listOf(position(true)))
        val scene = scene(input)!!
        val names = scene.all(ChartScene.NAME)
        assertEquals(listOf(0, 1, 2, 3), names.map { scene.at(it, 3).toInt() })
        // 105 above 102 above 101 above 100.
        assertEquals(listOf(2, 0, 3, 1), names.sortedBy { scene.at(it, 1) }.map { scene.at(it, 3).toInt() })
        assertEquals(60, scene.all(ChartScene.LINE).count { scene.tint(it) == ChartScene.UP })
    }

    @Test fun `the cursor reads the candle under the finger and the newest one otherwise`() {
        assumeTrue(ChartGeometry.nativeReady)
        val input = ChartInput(candles, emptyList(), emptyList())
        assertEquals(59, scene(input)!!.bar)
        assertEquals(25, scene(input, first = 10.5, count = 30.0, cursor = 171f)!!.bar)
        assertEquals(Indicators.rsi(candles.map { it.close })[59], scene(input)!!.rsi)
    }

    @Test fun `nothing to draw gives no scene`() {
        assumeTrue(ChartGeometry.nativeReady)
        assertNull(scene(ChartInput(emptyList(), emptyList(), emptyList())))
        assertNull(ChartGeometry.scene(ChartInput(candles, emptyList(), emptyList()).pack(10f, 10f, 1f, 0.0, 60.0, null)))
    }

    @Test fun `tiny and large prices keep every shape inside the sheet`() {
        assumeTrue(ChartGeometry.nativeReady)
        for (scale in listOf(0.0000001, 1000.0)) {
            val input = ChartInput(candles.map { it.copy(open = it.open * scale, high = it.high * scale, low = it.low * scale, close = it.close * scale) }, emptyList(), emptyList())
            val scene = scene(input, first = 7.3, count = 20.0)!!
            assertTrue(scene.size > 40)
            repeat(scene.size) { assertTrue(scene.at(it, 0) in 0.0..400.0 && scene.at(it, 1) in 0.0..500.0) }
        }
    }
}
