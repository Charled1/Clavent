package dev.clavent.goals

/**
 * What the agent may change in a plan the user agreed to without asking again: less of it, or later. Everything else, a
 * new step, a changed word, another kind of tool, is a new version and waits for the user.
 */
object PlanRules {
    fun smaller(
        old: Plan,
        new: Plan,
        kind: MeterKind,
    ): Boolean {
        if (!old.free.containsAll(new.free) || new.asks != old.asks || new.every < old.every) return false
        val same =
            new.steps.all { n ->
                val o = old.step(n.id) ?: return false
                val later = n.day == o.day || o.day != null && n.day != null && n.day >= o.day
                val rarer = n.every == o.every || o.every != null && n.every != null && n.every >= o.every
                later && rarer && n == o.copy(day = n.day, every = n.every)
            }
        val dropped = old.steps.filter { o -> new.step(o.id) == null }
        // A finished step is a fact, and where finished steps are the measure an open one may not vanish from it either.
        return same && dropped.none { it.done || kind == MeterKind.STEPS_DONE && it.every == null && !it.look }
    }
}
