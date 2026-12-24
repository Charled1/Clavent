package dev.clavent.opportunity

import dev.clavent.signal.DateText
import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/** What a trial is judged by. All of it is on the screen before "Dene" and none of it changes afterwards. */
@Serializable
data class TrialPlan(
    val idea: String,
    val title: String,
    val what: String,
    val way: Way,
    /** Amounts are kuruş. */
    val money: Long,
    val minutes: Int,
    /** What an hour of the user counts for in this trial. */
    val hour: Long,
    /** Fewer people than this say nothing about the idea. */
    val views: Int = VIEWS,
    val need: Int = NEED,
    val days: Int = DAYS,
) {
    /** The user's yes goes to exactly this text; a plan that changed under the finger has another mark. */
    val mark: String
        get() =
            MessageDigest.getInstance("SHA-256")
                .digest(listOf(idea, title, what, way.key, money, minutes, hour, views, need, days).joinToString("\u0000").toByteArray())
                .joinToString("") { "%02x".format(it) }

    /** Money and hours together: the depth at which it is given up. */
    val floor: Long get() = money + Trial.worth(minutes * MINUTE, hour)

    /** More people seen need more who come: the share stays the one that was promised. */
    fun needed(seen: Int): Int = maxOf(need, Math.ceilDiv(seen.toLong() * need, views).toInt())

    companion object {
        /** An idea that brings one in a hundred passes this by luck once in twenty, one that brings three fails once in eleven. */
        const val VIEWS = 400
        const val NEED = 8
        const val DAYS = 14
        private const val MINUTE = 60L
    }
}

@Serializable
enum class TrialState {
    RUNNING,
    PASSED,
    FAILED,

    /** Too few people saw it to say anything. */
    UNCLEAR,

    /** The user let it go. */
    LEFT,
}

@Serializable
enum class TrialEnd { DAYS, MONEY, HOURS, USER }

/** How many saw it and came in all up to [on]. There is no other source than the user's word in this slice. */
@Serializable
data class Count(
    @Serializable(with = DateText::class) val on: LocalDate,
    val views: Int,
    /** Without the people the user knows. */
    val came: Int,
)

@Serializable
enum class LineKind { SPENT, EARNED, TIME }

@Serializable
enum class LineBy {
    /** Measured by the phone while the corner's pages were open. */
    PAGE,

    /** Typed on the page. */
    HAND,

    /** Said in the chat. */
    WORD,

    /** An income in the budget the user pointed at. */
    BUDGET,
}

/** One line of the ledger: kuruş for money, seconds for time. */
@Serializable
data class Line(
    val id: String,
    val kind: LineKind,
    val amount: Long,
    val text: String,
    @Serializable(with = DateText::class) val on: LocalDate,
    val by: LineBy,
    /** The budget's own record; it counts once. */
    val record: Long? = null,
)

@Serializable
enum class PostState { READY, SHARED, SKIPPED }

/** A text the agent wrote. The user copies it and shares it with their own hand. */
@Serializable
data class Post(
    val id: String,
    val text: String,
    val state: PostState = PostState.READY,
    @Serializable(with = DateText::class) val on: LocalDate,
)

@Serializable
data class Trial(
    val id: String,
    val plan: TrialPlan,
    @Serializable(with = DateText::class) val startedOn: LocalDate,
    @Serializable(with = DateText::class) val lastDay: LocalDate,
    val state: TrialState = TrialState.RUNNING,
    /** An unclear one may go on once. */
    val extended: Boolean = false,
    @Serializable(with = DateText::class) val endedOn: LocalDate? = null,
    val end: TrialEnd? = null,
    /** The last day's numbers were asked for. */
    val asked: Boolean = false,
    val counts: List<Count> = emptyList(),
    val lines: List<Line> = emptyList(),
    val posts: List<Post> = emptyList(),
) {
    val running: Boolean get() = state == TrialState.RUNNING
    val views: Int get() = counts.lastOrNull()?.views ?: 0
    val came: Int get() = counts.lastOrNull()?.came ?: 0

    private fun sum(
        kind: LineKind,
        until: LocalDate = LocalDate.MAX,
    ) = lines.filter { it.kind == kind && it.on <= until }.sumOf { it.amount }

    val spent: Long get() = sum(LineKind.SPENT)
    val earned: Long get() = sum(LineKind.EARNED)
    val seconds: Long get() = sum(LineKind.TIME)

    /** What went into the user's pocket up to a day, below zero what went out of it. */
    fun pocket(until: LocalDate = LocalDate.MAX): Long = sum(LineKind.EARNED, until) - sum(LineKind.SPENT, until)

    /** The same with the user's hours counted. */
    fun real(until: LocalDate = LocalDate.MAX): Long = pocket(until) - worth(sum(LineKind.TIME, until), plan.hour)

    /** 1 on the first day. */
    fun day(today: LocalDate): Int = (ChronoUnit.DAYS.between(startedOn, today).toInt() + 1).coerceAtLeast(1)

    companion object {
        private const val HOUR = 3_600L

        /** Rounded once for the whole trial, so the ledger's lines add up to its total. */
        fun worth(
            seconds: Long,
            hour: Long,
        ): Long = (seconds * hour + HOUR / 2) / HOUR
    }
}

/** When a trial is over and what came of it. Costs can end it early, a good number never does. */
object TrialRules {
    val AT: LocalTime = LocalTime.of(20, 0)

    /** Days the last numbers may come late; after that it is unclear. */
    const val LATE = 3L
    const val ROW = 3

    /** The last day's evening is here and its numbers are not. */
    fun waits(
        t: Trial,
        now: LocalDateTime,
    ): Boolean = t.running && now >= t.lastDay.atTime(AT) && (t.counts.lastOrNull()?.on ?: t.startedOn.minusDays(1)) < t.lastDay

    fun judge(
        t: Trial,
        now: LocalDateTime,
    ): Pair<TrialState, TrialEnd>? =
        when {
            !t.running -> null
            t.spent > t.plan.money -> TrialState.FAILED to TrialEnd.MONEY
            t.seconds >= t.plan.minutes * MINUTE -> TrialState.FAILED to TrialEnd.HOURS
            now < t.lastDay.atTime(AT) -> null
            waits(t, now) && now.toLocalDate() <= t.lastDay.plusDays(LATE) -> null
            // Numbers that stop before the last day do not speak for the whole trial.
            waits(t, now) || t.views < t.plan.views -> TrialState.UNCLEAR to TrialEnd.DAYS
            t.came >= t.plan.needed(t.views) -> TrialState.PASSED to TrialEnd.DAYS
            else -> TrialState.FAILED to TrialEnd.DAYS
        }

    /** Who would have come by the last day at this pace; null while there is too little to say it. */
    fun pace(
        t: Trial,
        today: LocalDate,
    ): Int? {
        val last = t.counts.lastOrNull() ?: return null
        val gone = t.day(last.on)
        if (gone < LEAST || last.on > today) return null
        return (last.came.toDouble() * t.day(t.lastDay) / gone).toInt()
    }

    /** Trials in a row that did not work since the user last said "go on". */
    fun row(doc: OppDoc): Int = doc.trials.drop(doc.goneOn).filter { it.state != TrialState.LEFT && !it.running }.takeLastWhile { it.state == TrialState.FAILED }.size

    private const val MINUTE = 60L
    private const val LEAST = 3
}
