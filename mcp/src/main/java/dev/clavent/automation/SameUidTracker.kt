package dev.clavent.automation

import java.util.concurrent.ConcurrentHashMap

/**
 * Tracks processes a task may have created by diffing all same-uid PIDs against a pre-run baseline. Unlike a walk
 * from the wrapper PID, this still sees a child after it is reparented to init. Known task roots are retained as
 * seeds so PID reuse cannot make a live process disappear from the candidate set.
 */
class SameUidTracker(private val snapshot: () -> Result<Map<Long, Long>>) {
    private val baseline: Result<Map<Long, Long>> = runCatching { snapshot() }.getOrElse { Result.failure(it) }
    private val roots = ConcurrentHashMap.newKeySet<Long>()

    fun note(vararg pids: Long) {
        pids.filter { it > 0 }.forEach(roots::add)
    }

    fun candidates(): Result<Set<Long>> {
        val before = baseline.getOrElse { return Result.failure(it) }
        val current = runCatching { snapshot() }.getOrElse { return Result.failure(it) }
        return current.map { parents ->
            val out = (parents.keys - before.keys + roots).filterTo(mutableSetOf()) { it in parents }
            var changed = true
            while (changed) {
                changed = false
                for ((pid, parent) in parents) {
                    if (pid !in out && parent in out) {
                        out += pid
                        changed = true
                    }
                }
            }
            out
        }
    }
}
