package dev.clavent.support

import dev.clavent.chat.ChatItem
import dev.clavent.chat.SummaryKind
import dev.clavent.update.UpdateChannel
import java.util.concurrent.TimeUnit

/** "GitHub'da yıldız ver" (ADR-0125): when the chat may ask for it. Whether one was given is unknown and never claimed. */
object Star {
    val URL = "https://github.com/${UpdateChannel.REPO}"

    /** Asked twice in a lifetime; opening the page or the second time ends it. */
    const val MAX_ASKS = 2

    /** Jobs that must have gone well before the first question. */
    const val JOBS = 5

    val FIRST_MS: Long = TimeUnit.DAYS.toMillis(3)
    val AGAIN_MS: Long = TimeUnit.DAYS.toMillis(60)
    private val COFFEE_GAP_MS: Long = TimeUnit.DAYS.toMillis(1)

    /** Steps a turn needs to count as a job; a plain answer is no reason to ask. */
    private const val STEPS = 2

    /** The last turn did something and ended with an answer, not with an error or a stop. */
    fun wentWell(items: List<ChatItem>): Boolean {
        val turn = items.takeLastWhile { it !is ChatItem.User }
        val steps = turn.count { it is ChatItem.Tool || it is ChatItem.Job }
        val answered = turn.lastOrNull { it !is ChatItem.TaskSummary } is ChatItem.Assistant
        return answered && steps >= STEPS && turn.none(::spoils)
    }

    private fun spoils(item: ChatItem): Boolean =
        when (item) {
            is ChatItem.Notice -> item.isError || item.action != null
            is ChatItem.TaskSummary -> item.kind != SummaryKind.DONE
            else -> false
        }

    /** Unset, or further away than any wait of ours (a clock that was set back): the first days start now. */
    fun needsStart(
        nextAt: Long,
        now: Long,
    ): Boolean = nextAt <= 0 || nextAt > now + AGAIN_MS

    fun due(
        asked: Int,
        jobs: Int,
        nextAt: Long,
        now: Long,
    ): Boolean = asked < MAX_ASKS && jobs >= JOBS && nextAt in 1..now

    /** The coffee card was answered within the last day: one request at a time. */
    fun coffeeJustAsked(
        coffeeNextAt: Long,
        now: Long,
    ): Boolean = coffeeNextAt - now > Coffee.WEEK_MS - COFFEE_GAP_MS
}
