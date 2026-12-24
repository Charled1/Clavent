package dev.clavent.goals

import dev.clavent.signal.Area
import dev.clavent.signal.DateText
import dev.clavent.signal.DayValue
import kotlinx.serialization.Serializable
import java.time.LocalDate

/**
 * Where a goal's progress is read. The list is closed: the model picks one of these, and the phone reads the number from
 * the area's own records each time (ADR-0106). [area]: whose sharing choice covers it; null for the goal's own records.
 */
@Serializable
enum class MeterKind(val key: String, val area: Area?) {
    SAVING("saving", Area.BUDGET),
    CATEGORY_LIMIT("category_limit", Area.BUDGET),
    DAYS_PER_WEEK("days_per_week", Area.HEALTH),
    STEPS_DONE("steps_done", null),
    PHONE_LEFT("phone_left", null),
    CALENDAR("calendar", Area.CALENDAR),
    SPORTS("sports", null),
    USER_WORD("user_word", null),
    ;

    companion object {
        fun byKey(key: String): MeterKind? = entries.firstOrNull { it.key == key }
    }
}

/**
 * [source] names the record in its own area: a saving goal's id, a category, a health metric, what is counted on the
 * phone, words of a calendar title or a team. [wish] is the amount the user would set in that area with "Başla" when it has
 * none yet; from then on the area's own number counts and [wish] is empty.
 */
@Serializable
data class Meter(
    val kind: MeterKind,
    val source: String = "",
    val perWeek: Int? = null,
    val wish: Double? = null,
) {
    /** "Başla" still has to write [wish] into the area. */
    val unlinked: Boolean get() = wish != null && kind != MeterKind.PHONE_LEFT
}

@Serializable
enum class GoalState {
    /** A plan card that waits for the user's "Başla". */
    DRAFT,

    /** Started while five others were running. */
    QUEUED,
    ACTIVE,
    PAUSED,

    /** The agent gave up and says so; the user chooses what happens next. */
    STOPPED,

    /** Only measured: the agent does not work on it. */
    WATCHING,
    DONE,
    DROPPED,
    ;

    /** Still on the calendar. */
    val open: Boolean get() = this == QUEUED || this == ACTIVE || this == PAUSED || this == STOPPED || this == WATCHING
}

/** What a goal may do without asking; each stands for a fixed list of tools ([GoalTools]). */
@Serializable
enum class FreeKind(val key: String) {
    READ("read"),
    REMIND("remind"),
    CALENDAR("calendar"),
    DRAFT("draft"),
    ;

    companion object {
        fun byKey(key: String): FreeKind? = entries.firstOrNull { it.key == key }
    }
}

@Serializable
enum class Who { AGENT, USER }

/** One line of the plan. [every]: the agent does it again after so many days, and it never counts as finished. */
@Serializable
data class Step(
    val id: Int,
    val text: String,
    val who: Who,
    @Serializable(with = DateText::class) val day: LocalDate? = null,
    val every: Int? = null,
    @Serializable(with = DateText::class) val doneOn: LocalDate? = null,
    /** The user said it is done; otherwise a checked tool result did. */
    val byWord: Boolean = false,
    /** How often it was done; a repeating step has no other end. */
    val times: Int = 0,
    /** It only reads something, so a real look finishes it. */
    val look: Boolean = false,
) {
    val done: Boolean get() = every == null && doneOn != null

    fun overdue(today: LocalDate): Boolean = every == null && doneOn == null && day != null && day < today
}

@Serializable
data class Plan(
    val version: Int,
    val steps: List<Step>,
    val free: Set<FreeKind> = emptySet(),
    /** What the plan says it will ask for; the fixed limits stand whether or not it does. */
    val asks: String = "",
    /** Days between two looks of the weekly kind. */
    val every: Int = WEEK,
    @Serializable(with = DateText::class) val approvedOn: LocalDate? = null,
) {
    fun step(id: Int): Step? = steps.firstOrNull { it.id == id }

    companion object {
        const val WEEK = 7
        const val MAX_STEPS = 8
    }
}

/** A plan the agent would like instead; it changes nothing until the user agrees. */
@Serializable
data class PlanWish(
    val plan: Plan,
    val why: String,
    @Serializable(with = DateText::class) val due: LocalDate? = null,
)

@Serializable
data class QuestionOption(
    val id: Int,
    val text: String,
    val detail: String = "",
    /** Sent to the chat as the user's own request when this is chosen; the usual rules and cards apply there. */
    val request: String? = null,
)

/** The one question a goal may have open. It is a record, so it is still there after the app was closed. */
@Serializable
data class Question(
    val id: String,
    val text: String,
    val why: String,
    val options: List<QuestionOption>,
    val ifSilent: String,
    val askedAt: Long,
    val notifiedAt: Long? = null,
    val remindedAt: Long? = null,
    /** The step that waits for the answer; it is not tried again meanwhile. */
    val step: Int? = null,
)

/** What the user said; the next work turn gets it, once. */
@Serializable
data class Reply(
    val question: String,
    val text: String,
    val at: Long,
)

@Serializable
enum class LogTone { WORK, GOOD, BAD }

@Serializable
data class LogLine(
    val at: Long,
    val text: String,
    val tone: LogTone = LogTone.WORK,
)

/** The user's yes or no for a day. */
@Serializable
data class WordDay(
    @Serializable(with = DateText::class) val day: LocalDate,
    val yes: Boolean,
)

@Serializable
enum class StopReason { EMPTY_TURNS, PLAN_CHANGES, OUT_OF_TIME }

@Serializable
data class Goal(
    val id: String,
    val title: String,
    /** The user's own sentence. */
    val words: String,
    val meter: Meter,
    val state: GoalState,
    val plan: Plan,
    val createdAt: Long,
    @Serializable(with = DateText::class) val due: LocalDate? = null,
    @Serializable(with = DateText::class) val startedOn: LocalDate? = null,
    @Serializable(with = DateText::class) val endedOn: LocalDate? = null,
    val wish: PlanWish? = null,
    val question: Question? = null,
    val reply: Reply? = null,
    val log: List<LogLine> = emptyList(),
    val said: List<WordDay> = emptyList(),
    /** Counts the phone made itself, for what leaves no history of its own ([MeterKind.PHONE_LEFT]). */
    val counted: List<DayValue> = emptyList(),
    /** Work turns in a row without progress or a checked step. */
    val empty: Int = 0,
    val stop: StopReason? = null,
    /** The user finished it by word; the meter did not. */
    val byWord: Boolean = false,
    @Serializable(with = DateText::class) val reviewedOn: LocalDate? = null,
    /** The last time a lag alone was a reason to think. */
    @Serializable(with = DateText::class) val lagSeenOn: LocalDate? = null,
    /** The plan's version when the goal last started; changes are counted from there. */
    val since: Int = 1,
    /** Said once that there is next to no chance left. */
    val warned: Boolean = false,
    /** It stopped, or has next to no chance: the user has not been told yet. */
    val news: Boolean = false,
    /** The chat a draft was made in; its card stands there. */
    val chat: String? = null,
) {
    fun logged(line: LogLine): Goal = copy(log = (log + line).takeLast(MAX_LOG))

    companion object {
        const val MAX_LOG = 200
    }
}
