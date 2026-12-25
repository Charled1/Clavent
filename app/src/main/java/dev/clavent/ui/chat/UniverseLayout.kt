package dev.clavent.ui.chat

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Where the apps stand around Clavent: a seeded golden-angle start, then relaxation until no two are closer than the
 * minimum and none stands in the middle, which belongs to the face and the areas. Pure and in dp: the same size and
 * count always give the same picture.
 */
object UniverseLayout {
    data class Point(val x: Float, val y: Float)

    data class Dust(val x: Float, val y: Float, val r: Float, val phase: Float)

    data class Result(
        val points: List<Point>,
        val norms: List<Float>,
        val minPairDp: Float,
        val widthDp: Float,
        val heightDp: Float,
    )

    private data class Frame(
        val cx: Double,
        val cy: Double,
        val maxRX: Double,
        val maxRY: Double,
        val coreRX: Double,
        val coreRY: Double,
    )

    private const val SEED_BASE = 20261212
    private const val SEED_PER_APP = 131
    private const val DUST_SEED = 99
    private const val GOLDEN_ANGLE = 2.399963
    private const val ANGLE_JITTER = 0.10
    private const val RADIAL_BASE = 0.32
    private const val RADIAL_SPAN = 0.68
    private const val RADIAL_JITTER_LO = 0.97
    private const val RADIAL_JITTER_SPAN = 0.06
    private const val EDGE_MARGIN_DP = 30.0
    private const val MIN_WIDTH_DP = 280.0
    private const val MIN_HEIGHT_DP = 180.0
    private const val MIN_RX_DP = 70.0
    private const val MIN_RY_DP = 90.0
    private const val CORE_MAX_RX_DP = 104.0
    private const val CORE_MAX_RY_DP = 94.0
    private const val RING_CORE_DP = 142.0
    private const val AREA_ROOM_DP = 58.0
    private const val AREA_NAME_DP = 8.0
    private const val RING_RX_FRACTION = 0.92
    private const val RING_RY_FRACTION = 0.66
    private const val RING_START = 128.0
    private const val RING_SPAN = 284.0
    private const val CORE_RX_FRACTION = 0.74
    private const val CORE_RY_FRACTION = 0.50
    private const val MIN_PAIR_LARGE_DP = 54.0
    private const val MIN_PAIR_SMALL_DP = 62.0
    private const val LARGE_COUNT = 16
    private const val ITERATIONS = 260
    private const val EARLY_ITERATION = 80
    private const val EARLY_VIOLATION_DP = 0.05
    private const val PUSH_FRACTION = 0.32
    private const val EPSILON = 0.01
    private const val CORE_EPSILON = 0.0001
    private const val DUST_COUNT = 32
    private const val DUST_JITTER = 0.96
    private const val DUST_ORIGIN = 0.02
    private const val DUST_RADIUS_BASE = 0.5
    private const val DUST_RADIUS_SPAN = 1.3
    private const val DUST_PHASE_SPAN = 6.28
    private const val MULBERRY_STEP = 0x6D2B79F5
    private const val MULBERRY_ODD = 61
    private const val SHIFT_A = 15
    private const val SHIFT_B = 7
    private const val SHIFT_C = 14
    private const val UINT32_MASK = 0xFFFFFFFFL
    private const val TWO_POW_32 = 4294967296.0
    private const val HALF = 0.5
    private const val NAME_AWAY_DP = 43f
    private const val NAME_HALF_HEIGHT_DP = 10f
    private const val NAME_PADDING_DP = 8f
    private const val LETTER_HALF_DP = 3.5f
    private const val APP_HALF_DP = 24f
    private const val AREA_HALF_DP = 20f
    private const val AREA_WORD_DP = 29f

    /** mulberry32: the only randomness the layout ever uses. */
    class Mulberry32(seed: Int) {
        private var state: Int = seed

        fun next(): Double {
            state += MULBERRY_STEP
            var t = (state xor (state ushr SHIFT_A)) * (state or 1)
            val add = (t xor (t ushr SHIFT_B)) * (t or MULBERRY_ODD)
            t = (t + add) xor t
            val unsigned = (t xor (t ushr SHIFT_C)).toLong() and UINT32_MASK
            return unsigned.toDouble() / TWO_POW_32
        }
    }

    fun compute(
        widthDp: Float,
        heightDp: Float,
        count: Int,
        /** The areas around the face, as offsets from the middle: the middle is wider and each keeps room for its name. */
        areas: List<Point> = emptyList(),
    ): Result {
        val w = maxOf(widthDp.toDouble(), MIN_WIDTH_DP)
        val h = maxOf(heightDp.toDouble(), MIN_HEIGHT_DP)
        val maxRX = maxOf(MIN_RX_DP, w / 2 - EDGE_MARGIN_DP)
        val maxRY = maxOf(MIN_RY_DP, h / 2 - EDGE_MARGIN_DP)
        val ring = areas.isNotEmpty()
        val frame =
            Frame(
                cx = w / 2,
                cy = h / 2,
                maxRX = maxRX,
                maxRY = maxRY,
                coreRX = if (ring) minOf(RING_CORE_DP, maxRX * RING_RX_FRACTION) else minOf(CORE_MAX_RX_DP, maxRX * CORE_RX_FRACTION),
                coreRY = if (ring) minOf(RING_CORE_DP, maxRY * RING_RY_FRACTION) else minOf(CORE_MAX_RY_DP, maxRY * CORE_RY_FRACTION),
            )
        val minPair = if (count > LARGE_COUNT) MIN_PAIR_LARGE_DP else MIN_PAIR_SMALL_DP
        val rng = Mulberry32(SEED_BASE + count * SEED_PER_APP)
        val pts = mutableListOf<DoubleArray>()
        for (i in 0 until count) {
            val ang = i * GOLDEN_ANGLE + (rng.next() - HALF) * ANGLE_JITTER
            val radial = RADIAL_BASE + RADIAL_SPAN * sqrt((i + HALF) / count)
            val t = radial * (RADIAL_JITTER_LO + rng.next() * RADIAL_JITTER_SPAN)
            pts.add(doubleArrayOf(frame.cx + cos(ang) * t * frame.maxRX, frame.cy + sin(ang) * t * frame.maxRY))
        }
        relax(pts, frame, minPair, areas.map { doubleArrayOf(frame.cx + it.x, frame.cy + it.y + AREA_NAME_DP) })
        return finish(pts, frame, w, h)
    }

    private fun relax(
        pts: MutableList<DoubleArray>,
        frame: Frame,
        minPair: Double,
        areas: List<DoubleArray>,
    ) {
        for (iter in 0 until ITERATIONS) {
            var maxViol = pushAllPairs(pts, minPair)
            for (p in pts) for (a in areas) maxViol = maxOf(maxViol, pushOff(p, a))
            for (p in pts) clampPoint(p, frame)
            if (iter > EARLY_ITERATION && maxViol < EARLY_VIOLATION_DP) break
        }
    }

    /** Moves [p] out of the room of the area at [a]; returns how far it stood inside. */
    private fun pushOff(
        p: DoubleArray,
        a: DoubleArray,
    ): Double {
        val dx = p[0] - a[0]
        val dy = p[1] - a[1]
        val d = maxOf(sqrt(dx * dx + dy * dy), EPSILON)
        if (d >= AREA_ROOM_DP) return 0.0
        p[0] += dx / d * (AREA_ROOM_DP - d)
        p[1] += dy / d * (AREA_ROOM_DP - d)
        return AREA_ROOM_DP - d
    }

    private fun pushAllPairs(
        pts: List<DoubleArray>,
        minPair: Double,
    ): Double {
        var maxViol = 0.0
        for (i in pts.indices) {
            for (j in i + 1 until pts.size) {
                val viol = pushPair(pts, i, j, minPair)
                if (viol > maxViol) maxViol = viol
            }
        }
        return maxViol
    }

    private fun pushPair(
        pts: List<DoubleArray>,
        i: Int,
        j: Int,
        minPair: Double,
    ): Double {
        var dx = pts[j][0] - pts[i][0]
        var dy = pts[j][1] - pts[i][1]
        var d = sqrt(dx * dx + dy * dy)
        if (d >= minPair) return 0.0
        if (d < EPSILON) {
            d = EPSILON
            dx = cos(i * GOLDEN_ANGLE) * EPSILON
            dy = sin(i * GOLDEN_ANGLE) * EPSILON
        }
        val push = (minPair - d) * PUSH_FRACTION
        val ux = dx / d
        val uy = dy / d
        pts[i][0] -= ux * push
        pts[i][1] -= uy * push
        pts[j][0] += ux * push
        pts[j][1] += uy * push
        return minPair - d
    }

    private fun clampPoint(
        p: DoubleArray,
        f: Frame,
    ) {
        val ex = (p[0] - f.cx) / f.maxRX
        val ey = (p[1] - f.cy) / f.maxRY
        val en = ex * ex + ey * ey
        if (en > 1) {
            val s = 1 / sqrt(en)
            p[0] = f.cx + (p[0] - f.cx) * s
            p[1] = f.cy + (p[1] - f.cy) * s
        }
        val kx = (p[0] - f.cx) / f.coreRX
        val ky = (p[1] - f.cy) / f.coreRY
        val kn = kx * kx + ky * ky
        if (kn < 1) {
            val s = 1 / sqrt(maxOf(kn, CORE_EPSILON))
            p[0] = f.cx + (p[0] - f.cx) * s
            p[1] = f.cy + (p[1] - f.cy) * s
        }
    }

    private fun finish(
        pts: List<DoubleArray>,
        f: Frame,
        w: Double,
        h: Double,
    ): Result {
        val points = pts.map { Point(it[0].toFloat(), it[1].toFloat()) }
        val norms =
            pts.map { p ->
                val nx = (p[0] - f.cx) / f.maxRX
                val ny = (p[1] - f.cy) / f.maxRY
                sqrt(nx * nx + ny * ny).toFloat()
            }
        var minFound = Double.MAX_VALUE
        for (i in pts.indices) {
            for (j in i + 1 until pts.size) {
                val dx = pts[j][0] - pts[i][0]
                val dy = pts[j][1] - pts[i][1]
                val d = sqrt(dx * dx + dy * dy)
                if (d < minFound) minFound = d
            }
        }
        return Result(points, norms, minFound.toFloat(), w.toFloat(), h.toFloat())
    }

    /** Something a name may cover: its middle and half its width and height. */
    data class Block(val x: Float, val y: Float, val halfWidth: Float, val halfHeight: Float)

    fun appBlock(at: Point) = Block(at.x, at.y, APP_HALF_DP, APP_HALF_DP)

    /** An area is its round picture and the word under it. */
    fun areaBlocks(at: Point) =
        listOf(Block(at.x, at.y, AREA_HALF_DP, AREA_HALF_DP), Block(at.x, at.y + AREA_WORD_DP, AREA_HALF_DP, NAME_HALF_HEIGHT_DP))

    /** Whether a name of [letters] letters covers less over the app [at] a place than under it. */
    fun nameOver(
        at: Point,
        letters: Int,
        others: List<Block>,
        widthDp: Float,
        heightDp: Float,
    ): Boolean {
        val half = NAME_PADDING_DP + letters * LETTER_HALF_DP
        val x = if (widthDp > 2 * half) at.x.coerceIn(half, widthDp - half) else widthDp / 2

        fun covered(y: Float): Float {
            val outside = maxOf(NAME_HALF_HEIGHT_DP - y, y + NAME_HALF_HEIGHT_DP - heightDp, 0f) * 2 * half
            return outside +
                others
                    .map {
                        val wide = half + it.halfWidth - abs(it.x - x)
                        val high = NAME_HALF_HEIGHT_DP + it.halfHeight - abs(it.y - y)
                        if (wide > 0f && high > 0f) wide * high else 0f
                    }.sum()
        }
        val over = covered(at.y - NAME_AWAY_DP)
        val under = covered(at.y + NAME_AWAY_DP)
        return if (over == under) at.y < heightDp / 2 else over < under
    }

    /** The areas on their ring of [radius], as offsets from the middle; the bottom stays free for the word under the face. */
    fun ring(
        count: Int,
        radius: Float,
    ): List<Point> =
        List(count) { i ->
            val angle = Math.toRadians(if (count == 1) -90.0 else RING_START + RING_SPAN * i / (count - 1))
            Point((cos(angle) * radius).toFloat(), (sin(angle) * radius).toFloat())
        }

    /** The 32 fixed dust motes (seed 99), positions as fractions of the map size. */
    fun dust(): List<Dust> {
        val rng = Mulberry32(DUST_SEED)
        return List(DUST_COUNT) {
            Dust(
                x = (DUST_ORIGIN + rng.next() * DUST_JITTER).toFloat(),
                y = (DUST_ORIGIN + rng.next() * DUST_JITTER).toFloat(),
                r = (DUST_RADIUS_BASE + rng.next() * DUST_RADIUS_SPAN).toFloat(),
                phase = (rng.next() * DUST_PHASE_SPAN).toFloat(),
            )
        }
    }
}
