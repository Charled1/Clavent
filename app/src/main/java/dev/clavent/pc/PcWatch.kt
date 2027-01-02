package dev.clavent.pc

/** What of a new look is worth a notification. Nothing of the question itself goes on the lock screen. */
data class PcNews(
    val asks: Int,
    val done: List<String>,
)

/** Compares two looks. The first one after a start tells of open questions, never of jobs that ended long ago. */
class PcWatch {
    private val told = mutableSetOf<String>()
    private var busy = emptySet<Long>()

    fun see(view: PcView): PcNews {
        val open = view.works.flatMap { w -> w.asks.map { "${w.id}/${it.id}/${it.print}" } } + view.trials.filterNot { it.mine }.map { "trial/${it.id}" }
        val fresh = open.count { it !in told }
        told.retainAll(open.toSet())
        told.addAll(open)
        val done = view.works.filter { it.id in busy && it.state == "done" }.map { it.title }
        busy = view.works.filter { it.state == "works" || it.state == "asks" }.map { it.id }.toSet()
        return PcNews(fresh, done)
    }
}
