package dev.clavent.ui.nebula

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Taslak 3 · C (reports/orion-atlas-taslak-3.html, user pick 2026-12-06): Clavent as a cloud of light particles that
 * gathers into the constellation, flows into a four-armed form (the old octopus, distilled) and back. Pure geometry in
 * a unit frame (x right, y down, about -1..1) so the map centre, the bubble and the launcher icon draw the same thing.
 */
object ClaventNebula {
    data class Pt(val x: Float, val y: Float)

    enum class Kind { PLAIN, BETELGEUSE, RIGEL }

    data class Star(val name: String, val x: Float, val y: Float, val size: Float, val kind: Kind = Kind.PLAIN) {
        val pt get() = Pt(x, y)
    }

    val STARS =
        listOf(
            Star("meissa", 0f, -1f, 1f),
            Star("betelgeuse", -0.56f, -0.58f, 1.7f, Kind.BETELGEUSE),
            Star("bellatrix", 0.5f, -0.54f, 1.25f),
            Star("alnitak", -0.21f, 0.02f, 1.2f),
            Star("alnilam", 0f, -0.02f, 1.3f),
            Star("mintaka", 0.21f, -0.06f, 1.15f),
            Star("saiph", -0.46f, 0.82f, 1.15f),
            Star("rigel", 0.52f, 0.76f, 1.6f, Kind.RIGEL),
        )

    /** Indexes into [STARS]. */
    val LINES = listOf(0 to 1, 0 to 2, 1 to 3, 2 to 5, 3 to 4, 4 to 5, 3 to 6, 5 to 7)
    val BELT = listOf(3, 4, 5)

    /** A background star: position in a unit square (0..1), relative size and a twinkle phase. */
    data class SkyStar(val x: Float, val y: Float, val size: Float, val phase: Float)

    /** Particles that fly to the picked app as a comet tail. */
    const val COMET = 60

    private const val MORPH_MS = 5600.0
    private const val BELT_MS = 240L

    /** Particles on the stars (45%) and along the lines (55%). */
    fun constellation(
        n: Int,
        seed: Long = 1,
    ): List<Pt> {
        val r = java.util.Random(seed)
        return List(n) { i ->
            if (r.nextFloat() < 0.45f) {
                val s = STARS[i % STARS.size]
                val spread = s.size * 0.05f
                Pt(s.x + gauss(r).coerceIn(-1.6f, 1.6f) * spread, s.y + gauss(r).coerceIn(-1.6f, 1.6f) * spread)
            } else {
                val (a, b) = LINES[i % LINES.size]
                val u = r.nextFloat()
                val sa = STARS[a]
                val sb = STARS[b]
                Pt(sa.x + (sb.x - sa.x) * u + gauss(r).coerceIn(-3f, 3f) * 0.012f, sa.y + (sb.y - sa.y) * u + gauss(r).coerceIn(-3f, 3f) * 0.012f)
            }
        }
    }

    /** A dome and four arms hanging from it. */
    fun arms(
        n: Int,
        seed: Long = 1,
    ): List<Pt> {
        val r = java.util.Random(seed)
        val tips = floatArrayOf(-0.62f, -0.2f, 0.2f, 0.62f)
        return List(n) { i ->
            if (r.nextFloat() < 0.5f) {
                val a = PI + r.nextDouble() * PI
                val rr = sqrt(r.nextDouble())
                Pt((cos(a) * 0.58 * rr).toFloat(), (-0.3 + sin(a) * 0.62 * rr).toFloat())
            } else {
                val arm = i % 4
                val u = r.nextFloat()
                val bx = -0.36f + arm * 0.24f
                val x = bx + (tips[arm] - bx) * u + sin(u * 5f + arm) * 0.07f * u + gauss(r).coerceIn(-3f, 3f) * 0.015f
                Pt(x, -0.28f + u * 1.2f)
            }
        }
    }

    /** 0 = constellation, 1 = four arms; it rests on the constellation when motion is off. */
    fun morph(
        t: Long,
        reduceMotion: Boolean,
    ): Float {
        if (reduceMotion) return 0f
        val wave = ((sin(t / MORPH_MS) + 1) / 2 * 1.4 - 0.2).coerceIn(0.0, 1.0)
        return (wave * wave * (3 - 2 * wave)).toFloat()
    }

    /** How far comet particle [k] is pulled towards the app at throw progress [p] (0..1): out and back, later ones less. */
    fun cometPull(
        p: Float,
        k: Int,
    ): Float {
        val u = (p * 1.3f - k.toFloat() / COMET * 0.3f).coerceIn(0f, 1f)
        return sin(u * PI).toFloat().coerceAtLeast(0f)
    }

    /** The black space behind Clavent: faint stars spread over the whole frame. */
    fun sky(
        n: Int,
        seed: Long = 1,
    ): List<SkyStar> {
        val r = java.util.Random(seed)
        return List(n) {
            val small = r.nextFloat()
            SkyStar(r.nextFloat(), r.nextFloat(), 0.4f + small * small * 1f, (r.nextFloat() * 2 * PI).toFloat())
        }
    }

    /** While Clavent works, the belt stars light one after another. */
    fun beltLit(t: Long): Int = ((t / BELT_MS) % BELT.size).toInt()

    private fun gauss(r: java.util.Random): Float {
        var u = 0.0
        while (u == 0.0) u = r.nextDouble()
        return (sqrt(-2 * ln(u)) * cos(2 * PI * r.nextDouble())).toFloat()
    }
}
