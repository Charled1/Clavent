package dev.clavent.ui.chat

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Mikrokosmos deterministic placement (COMPOSE-SPEC §1, ported from mikrokosmos.html):
 * mulberry32-seeded golden-angle (phyllotaxis) start, then 260 Gauss-Seidel relaxation rounds
 * (pairwise push at 32%, outer-ellipse clamp, core-ellipse push-out). Pure Kotlin, dp units,
 * no runtime randomness: the same size and count always produce the same map.
 */
object MikrokosmosLayout {
    data class Point(val x: Float, val y: Float)

    data class Dust(val x: Float, val y: Float, val r: Float, val phase: Float)

    data class Result(
        val points: List<Point>,
        val norms: List<Float>,
        val orbDiameters: List<Float>,
        val minPairDp: Float,
        val widthDp: Float,
        val heightDp: Float,
        val count: Int,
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
    private const val ORB_LARGE_BASE_DP = 40.0
    private const val ORB_LARGE_SPAN_DP = 6.0
    private const val ORB_SMALL_BASE_DP = 44.0
    private const val ORB_SMALL_SPAN_DP = 4.0
    private const val CHORD_EVERY = 3
    private const val CHORD_STEP = 4
    private const val LABEL_OFFSET_DP = 30.0
    private const val LABEL_HALF_WIDTH_PER_CHAR = 5.3
    private const val LABEL_PILL_PADDING_DP = 16.0
    private const val LABEL_BOUND_PAD_DP = 4.0
    private const val LABEL_EDGE_PAD_DP = 9.0
    private const val LABEL_CORE_WEIGHT = 0.85
    private const val LABEL_WORD_WEIGHT = 0.8
    private const val WORD_CENTRE_DY_DP = 56.0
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
    private const val NEGATIVE_BIG = -1e18
    private const val HALF = 0.5

    /** mulberry32 (mikrokosmos.html): the only randomness the layout ever uses. */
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
    ): Result {
        val w = maxOf(widthDp.toDouble(), MIN_WIDTH_DP)
        val h = maxOf(heightDp.toDouble(), MIN_HEIGHT_DP)
        val maxRX = maxOf(MIN_RX_DP, w / 2 - EDGE_MARGIN_DP)
        val maxRY = maxOf(MIN_RY_DP, h / 2 - EDGE_MARGIN_DP)
        val frame =
            Frame(
                cx = w / 2,
                cy = h / 2,
                maxRX = maxRX,
                maxRY = maxRY,
                coreRX = minOf(CORE_MAX_RX_DP, maxRX * CORE_RX_FRACTION),
                coreRY = minOf(CORE_MAX_RY_DP, maxRY * CORE_RY_FRACTION),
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
        relax(pts, frame, minPair)
        return finish(pts, frame, w, h, count)
    }

    private fun relax(
        pts: MutableList<DoubleArray>,
        frame: Frame,
        minPair: Double,
    ) {
        for (iter in 0 until ITERATIONS) {
            val maxViol = pushAllPairs(pts, minPair)
            for (p in pts) clampPoint(p, frame)
            if (iter > EARLY_ITERATION && maxViol < EARLY_VIOLATION_DP) break
        }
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
        count: Int,
    ): Result {
        val points = pts.map { Point(it[0].toFloat(), it[1].toFloat()) }
        val norms =
            pts.map { p ->
                val nx = (p[0] - f.cx) / f.maxRX
                val ny = (p[1] - f.cy) / f.maxRY
                sqrt(nx * nx + ny * ny).toFloat()
            }
        val large = count > LARGE_COUNT
        val orbs =
            norms.map { n ->
                if (large) {
                    (ORB_LARGE_BASE_DP + n * ORB_LARGE_SPAN_DP).toFloat()
                } else {
                    (ORB_SMALL_BASE_DP + n * ORB_SMALL_SPAN_DP).toFloat()
                }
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
        return Result(points, norms, orbs, minFound.toFloat(), w.toFloat(), h.toFloat(), count)
    }

    /** Core spokes (-1 = the core), the spiral i -> i+1, and an i -> i+4 chord every third node. */
    fun edges(count: Int): List<Pair<Int, Int>> {
        val out = mutableListOf<Pair<Int, Int>>()
        for (i in 0 until count) {
            out.add(-1 to i)
            out.add(i to (i + 1) % count)
            if (count > 0 && i % CHORD_EVERY == 0) out.add(i to (i + CHORD_STEP) % count)
        }
        return out
    }

    fun neighbours(
        index: Int,
        count: Int,
    ): List<Int> {
        if (count <= 0) return emptyList()
        val cand =
            listOf(
                Math.floorMod(index - 1, count),
                (index + 1) % count,
                (index + CHORD_STEP) % count,
                Math.floorMod(index - CHORD_STEP, count),
            )
        val out = mutableListOf<Int>()
        for (c in cand) if (c != index && c !in out) out.add(c)
        return out
    }

    /**
     * Label placement (COMPOSE-SPEC §1.7): below (+30dp) or above (-30dp) the node, whichever
     * candidate sits farthest from neighbour centres, the core centre (x0.85), the wordmark
     * centre (x0.8) and the map edges. Ties keep the below candidate.
     */
    fun labelAbove(
        index: Int,
        result: Result,
        label: String,
    ): Boolean {
        if (index !in result.points.indices) return false
        val cx = result.widthDp / 2.0
        val cy = result.heightDp / 2.0
        val halfW = (label.length * LABEL_HALF_WIDTH_PER_CHAR + LABEL_PILL_PADDING_DP) / 2
        var bestAbove = false
        var bestScore = NEGATIVE_BIG
        for (above in listOf(false, true)) {
            val ly = result.points[index].y + if (above) -LABEL_OFFSET_DP else LABEL_OFFSET_DP
            val qx = result.points[index].x.toDouble()
            var score = Double.MAX_VALUE
            result.points.forEachIndexed { j, p ->
                if (j != index) {
                    val dx = p.x - qx
                    val dy = p.y - ly
                    score = minOf(score, sqrt(dx * dx + dy * dy))
                }
            }
            val coreDx = cx - qx
            val coreDy = cy - ly
            score = minOf(score, sqrt(coreDx * coreDx + coreDy * coreDy) * LABEL_CORE_WEIGHT)
            val wordDy = cy + WORD_CENTRE_DY_DP - ly
            score = minOf(score, sqrt(coreDx * coreDx + wordDy * wordDy) * LABEL_WORD_WEIGHT)
            val boundX = minOf(qx - halfW - LABEL_BOUND_PAD_DP, result.widthDp - (qx + halfW) - LABEL_BOUND_PAD_DP)
            score = minOf(score, boundX)
            score = minOf(score, minOf(ly - LABEL_EDGE_PAD_DP, result.heightDp - ly - LABEL_EDGE_PAD_DP))
            if (score > bestScore) {
                bestScore = score
                bestAbove = above
            }
        }
        return bestAbove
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
