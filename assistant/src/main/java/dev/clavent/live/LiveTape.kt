package dev.clavent.live

/** Whose stretch of time it is: speech above the line, hands below it. */
enum class LiveLane { YOU, CLAVENT, HANDS, TAKEN }

/** [from] and [to] are on the session's own clock; [to] is null while it goes on. */
data class LiveSpan(val lane: LiveLane, val from: Long, val to: Long?, val label: String = "")

/** Writes down who spoke and what was done, and when: the double strip on the screen and in the summary. */
class LiveTape {
    private val spans = ArrayDeque<LiveSpan>()
    private var voice: LiveSpan? = null
    private var hands: LiveSpan? = null

    fun mark(
        now: Long,
        voiceNow: LiveVoice,
        handsNow: LiveHandsState,
        label: String,
    ) {
        val talking =
            when (voiceNow) {
                LiveVoice.LISTENING -> LiveLane.YOU
                LiveVoice.SPEAKING -> LiveLane.CLAVENT
                LiveVoice.QUIET -> null
            }
        voice = next(voice, talking, "", now)
        val working =
            when (handsNow) {
                LiveHandsState.WORKING -> LiveLane.HANDS
                LiveHandsState.USER_HAS_IT -> LiveLane.TAKEN
                LiveHandsState.FREE, LiveHandsState.NEEDS_YOU -> null
            }
        hands = next(hands, working, if (working == LiveLane.HANDS) label else "", now)
    }

    /** Every stretch in the order it began. */
    fun all(): List<LiveSpan> = (spans + listOfNotNull(voice, hands)).sortedBy { it.from }

    fun recent(since: Long): List<LiveSpan> = all().filter { (it.to ?: Long.MAX_VALUE) >= since }

    private fun next(
        open: LiveSpan?,
        lane: LiveLane?,
        label: String,
        now: Long,
    ): LiveSpan? {
        if (open?.lane == lane && open?.label.orEmpty() == label) return open
        // The first word about a step names the stretch that has just begun.
        if (open != null && open.lane == lane && open.label.isEmpty()) return open.copy(label = label)
        if (open != null && now > open.from) {
            spans += open.copy(to = now)
            while (spans.size > MAX) spans.removeFirst()
        }
        return lane?.let { LiveSpan(it, now, null, label) }
    }

    private companion object {
        const val MAX = 400
    }
}
