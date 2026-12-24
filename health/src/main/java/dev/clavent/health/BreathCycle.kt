package dev.clavent.health

/** ADR-0045 slice 5: 4-4-6 breathing for the mind tab: in 4 s, hold 4 s, out 6 s, repeating. */
object BreathCycle {
    enum class Phase(val ms: Long) { IN(4_000), HOLD(4_000), OUT(6_000) }

    val CYCLE_MS = Phase.entries.sumOf { it.ms }

    /** The phase at [elapsed] ms and how far into it (0..1). */
    fun at(elapsed: Long): Pair<Phase, Float> {
        var t = Math.floorMod(elapsed, CYCLE_MS)
        for (p in Phase.entries) {
            if (t < p.ms) return p to t.toFloat() / p.ms
            t -= p.ms
        }
        return Phase.IN to 0f
    }

    /** The circle's size 0..1: grows while breathing in, stays while holding, shrinks while breathing out. */
    fun size(elapsed: Long): Float {
        val (p, f) = at(elapsed)
        return when (p) {
            Phase.IN -> f
            Phase.HOLD -> 1f
            Phase.OUT -> 1f - f
        }
    }
}
