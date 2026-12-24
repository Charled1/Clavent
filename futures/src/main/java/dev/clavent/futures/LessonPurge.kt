package dev.clavent.futures

/**
 * What `futures_lessons_forget` deletes (user decision 2026-12-05: virtual trades filled at once from 2026-12-01 22:58 until
 * the touch fill faked the lessons; Clavent may delete them). Only virtual trades of the current account, and their lessons;
 * real trades and their history are never deleted.
 */
object LessonPurge {
    /** Shadows waited for the live price even in the instant-fill days, so they are kept unless asked for. */
    val DEFAULT_KINDS = setOf(Kind.PAPER, Kind.EXPERIMENT)
    val ALLOWED_KINDS = setOf(Kind.PAPER, Kind.EXPERIMENT, Kind.SHADOW)

    data class Purge(val positionIds: Set<String>, val lessonIds: Set<String>)

    /** [from]/[to] bound the open time (inclusive); with neither, only [lessonIds] are taken. */
    fun plan(
        positions: List<Position>,
        lessons: List<Lesson>,
        contextId: String?,
        from: Long?,
        to: Long?,
        kinds: Set<Kind>,
        lessonIds: Set<String>,
    ): Purge {
        require(kinds.all { it in ALLOWED_KINDS }) { "only virtual trades (PAPER, EXPERIMENT, SHADOW) can be forgotten" }
        val windowed = from != null || to != null
        val trades =
            if (!windowed) {
                emptySet()
            } else {
                positions.filter {
                    it.contextId == contextId && it.kind in kinds && (from == null || it.openedAt >= from) && (to == null || it.openedAt <= to)
                }.map { it.id }.toSet()
            }
        val mine = lessons.filter { it.contextId == contextId }
        val forgotten = mine.filter { it.tradeId in trades || it.id in lessonIds }.map { it.id }.toSet()
        return Purge(trades, forgotten)
    }
}
