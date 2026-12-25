package dev.clavent.goals

import dev.clavent.signal.DayValue
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

/** The user's own acts on their goals. The agent's come in through [GoalTools]. */
class Goals(
    val store: GoalStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    fun today(): LocalDate = Instant.ofEpochMilli(clock()).atZone(zone()).toLocalDate()

    private fun change(
        id: String,
        edit: (Goal) -> Goal,
    ) = store.update { doc -> doc.goal(id)?.let { doc.with(edit(it)) } ?: doc }

    /** Its place goes to the goal that waited longest. */
    fun pause(id: String) {
        change(id) { if (it.state == GoalState.ACTIVE || it.state == GoalState.QUEUED) it.copy(state = GoalState.PAUSED) else it }
        promote()
    }

    /** The records stay where they are; only the goal ends. */
    fun drop(id: String) {
        change(id) { it.copy(state = GoalState.DROPPED, endedOn = today(), question = null, wish = null) }
        promote()
    }

    fun resume(id: String) {
        change(id) { if (it.state == GoalState.PAUSED) it.copy(state = GoalState.QUEUED, empty = 0) else it }
        promote()
    }

    /** The user's own yes or no for a day; the later answer counts. */
    fun say(
        id: String,
        yes: Boolean,
    ) = change(id) { g -> g.copy(said = (g.said.filter { it.day != today() } + WordDay(today(), yes)).takeLast(MAX_DAYS)) }

    /** The user did one of their own steps, or takes that back. */
    fun didStep(
        id: String,
        step: Int,
        done: Boolean,
    ) = change(id) { g ->
        val steps = g.plan.steps.map { if (it.id == step && it.who == Who.USER) it.copy(doneOn = today().takeIf { done }, byWord = done) else it }
        g.copy(plan = g.plan.copy(steps = steps))
    }

    /** "Oldu, bitti": the user says so, and the page says that the user said so. */
    fun finish(
        id: String,
        byWord: Boolean,
    ) {
        change(id) { if (it.state.open) it.copy(state = GoalState.DONE, endedOn = today(), byWord = byWord, question = null, wish = null) else it }
        promote()
    }

    /** Counts what leaves no history of its own, once a day. */
    fun count(
        id: String,
        value: Double,
    ) = change(id) { g ->
        g.copy(counted = (g.counted.filter { it.day != today() } + DayValue(today(), value)).takeLast(MAX_DAYS))
    }

    /** A plan card. [old] is the draft it replaces; null comes back when [MAX_DRAFTS] wait already or [old] was started meanwhile. */
    fun draft(
        old: String?,
        chat: String,
        title: String,
        words: String,
        meter: Meter,
        plan: Plan,
        due: LocalDate?,
    ): Goal? {
        var made: Goal? = null
        store.update { doc ->
            val before = old?.let { doc.goal(it) }
            val fits = if (old == null) doc.goals.count { it.state == GoalState.DRAFT } < MAX_DRAFTS else before?.state == GoalState.DRAFT
            if (!fits) return@update doc
            val id = before?.id ?: UUID.randomUUID().toString().take(ID)
            val g = Goal(id, title, words, meter, GoalState.DRAFT, plan, before?.createdAt ?: clock(), due, chat = chat)
            made = g
            if (before == null) doc.copy(goals = doc.goals + g) else doc.with(g)
        }
        return made
    }

    /** A draft leaves no trace; nothing was made for it. */
    fun discard(id: String) = store.update { doc -> doc.copy(goals = doc.goals.filterNot { it.id == id && it.state == GoalState.DRAFT }) }

    /**
     * "Başla" for exactly the card the user read: if the agent changed the draft meanwhile, nothing starts and the new card
     * stays. [link] ties the goal to its record in its own area, and makes that record when the card said so.
     */
    suspend fun start(
        seen: Goal,
        link: suspend (Goal) -> Goal?,
    ): Boolean {
        var mine = false
        store.update { doc ->
            mine = seen.state == GoalState.DRAFT && doc.goal(seen.id) == seen
            if (mine) doc.with(seen.copy(state = GoalState.QUEUED, plan = seen.plan.copy(approvedOn = today()))) else doc
        }
        if (!mine) return false
        val linked = link(seen)
        change(seen.id) { if (linked == null) seen else it.copy(meter = linked.meter, due = linked.due) }
        if (linked == null) return false
        promote()
        return true
    }

    /** The rest of a start that was cut off. */
    fun linked(goal: Goal) {
        change(goal.id) { it.copy(meter = goal.meter) }
        promote()
    }

    /** Less work, or later: counts at once and is written down. */
    fun shrink(
        id: String,
        plan: Plan,
        why: String,
    ) = change(id) { it.copy(plan = plan).logged(LogLine(clock(), why)) }

    fun want(
        id: String,
        wish: PlanWish,
    ) = change(id) { if (it.state.open) it.copy(wish = wish) else it }

    /** The user's answer to a changed plan; [seen] is the one that was on the screen. */
    fun answerWish(
        id: String,
        seen: PlanWish,
        yes: Boolean,
    ) = change(id) { g ->
        when {
            g.wish != seen -> g
            yes -> g.copy(plan = seen.plan.copy(approvedOn = today()), due = seen.due ?: g.due, wish = null, empty = 0)
            else -> g.copy(wish = null)
        }
    }

    /** Local date and time now. */
    fun now(): LocalDateTime = Instant.ofEpochMilli(clock()).atZone(zone()).toLocalDateTime()

    fun millis(): Long = clock()

    fun zone(): ZoneId = zone.invoke()

    /** The running turn's own line. */
    fun note(
        id: String,
        text: String,
        tone: LogTone = LogTone.WORK,
    ) = change(id) { it.logged(LogLine(clock(), text, tone)) }

    /** A step the phone could check. A repeating one is only written down as looked at. */
    fun stepDone(
        id: String,
        step: Int,
        note: String,
    ) = store.update { doc ->
        val g = doc.goal(id) ?: return@update doc
        val s = g.plan.step(step) ?: return@update doc
        val plan = g.plan.copy(steps = g.plan.steps.map { if (it.id == step) it.copy(doneOn = today(), byWord = false, times = it.times + 1) else it })
        val line = LogLine(clock(), note, if (s.every == null) LogTone.GOOD else LogTone.WORK)
        val turns =
            doc.turns.map { t ->
                when {
                    t.goal != id || t.state != TurnState.OPEN -> t
                    s.every == null -> t.copy(steps = t.steps + step)
                    else -> t.copy(looked = true)
                }
            }
        doc.with(g.copy(plan = plan).logged(line)).copy(turns = turns)
    }

    fun ask(
        id: String,
        text: String,
        why: String,
        options: List<QuestionOption>,
        ifSilent: String,
        step: Int?,
    ) = store.update { doc ->
        val g = doc.goal(id)?.takeIf { it.question == null } ?: return@update doc
        val q = Question(UUID.randomUUID().toString().take(ID), text, why, options, ifSilent, clock(), step = step)
        doc.with(g.copy(question = q)).copy(turns = doc.turns.map { if (it.goal == id && it.state == TurnState.OPEN) it.copy(asked = true) else it })
    }

    /** The user's answer to the question they saw; one that was replaced meanwhile keeps waiting. */
    fun answer(
        id: String,
        question: String,
        text: String,
    ): Boolean {
        var taken = false
        change(id) { g ->
            val q = g.question?.takeIf { it.id == question && text.isNotBlank() } ?: return@change g
            taken = true
            g.copy(question = null, reply = Reply(q.text, text.trim().take(MAX_REPLY), clock()))
        }
        return taken
    }

    /** The question to tell the user about now: once when it is new and once more after [REMIND_DAYS]; then only the page shows it. */
    fun toTell(): Pair<Goal, Question>? {
        val now = clock()
        return store.open().goals.filter { it.state.open }.firstNotNullOfOrNull { g ->
            val q = g.question ?: return@firstNotNullOfOrNull null
            val again = q.notifiedAt != null && q.remindedAt == null && now - q.notifiedAt >= REMIND_DAYS * DAY_MS
            (g to q).takeIf { q.notifiedAt == null || again }
        }
    }

    fun told(
        id: String,
        question: String,
    ) = change(id) { g ->
        val q = g.question?.takeIf { it.id == question } ?: return@change g
        g.copy(question = if (q.notifiedAt == null) q.copy(notifiedAt = clock()) else q.copy(remindedAt = clock()))
    }

    /**
     * What the records decide by themselves, before any work: a goal that is reached ends, one that does not work out is
     * stopped, and one with next to no chance left says so once. The model has no part in it.
     */
    fun judge(
        readings: Map<String, Reading>,
        hopeless: String,
        stopped: String,
    ) {
        store.update { doc ->
            doc.copy(
                goals =
                    doc.goals.map { g ->
                        val r = readings[g.id]
                        val stop = if (g.state == GoalState.ACTIVE) Stops.reason(g, r, today()) else null
                        when {
                            !g.state.open || g.state == GoalState.QUEUED -> g
                            r?.verdict == Verdict.DONE ->
                                g.copy(state = GoalState.DONE, endedOn = today(), byWord = g.meter.kind == MeterKind.USER_WORD, question = null, wish = null, stop = null)
                            stop != null ->
                                g.copy(state = GoalState.STOPPED, stop = stop, question = null, wish = null, reply = null, news = true).logged(LogLine(clock(), stopped, LogTone.BAD))
                            g.state == GoalState.ACTIVE && !g.warned && Stops.hopeless(r) ->
                                g.copy(warned = true, news = true).logged(LogLine(clock(), hopeless, LogTone.BAD))
                            else -> g
                        }
                    },
            )
        }
        promote()
    }

    /** The user took the smaller goal: it starts again, and the first turn drafts a plan for it. */
    fun restart(
        id: String,
        to: Smaller,
        words: String,
    ) {
        change(id) { g ->
            if (g.state != GoalState.STOPPED) return@change g
            val fresh =
                g.copy(
                    state = GoalState.QUEUED,
                    stop = null,
                    empty = 0,
                    since = g.plan.version,
                    warned = false,
                    lagSeenOn = null,
                    reviewedOn = today(),
                    reply = Reply("What now?", words, clock()),
                )
            when (to) {
                is Smaller.Days -> fresh.copy(meter = g.meter.copy(perWeek = to.perWeek), startedOn = Stops.nextMonday(today()))
                is Smaller.Later -> fresh.copy(due = to.due)
                is Smaller.Target, Smaller.Plan -> fresh
            }
        }
        promote()
    }

    /** The records go on being shown; the agent leaves it alone. */
    fun watch(id: String) = change(id) { if (it.state == GoalState.STOPPED) it.copy(state = GoalState.WATCHING, stop = null) else it }

    /** A goal that stopped or lost its chance, to be told once. */
    fun news(): Goal? = store.open().goals.firstOrNull { it.news && it.state.open }

    fun newsTold(id: String) = change(id) { it.copy(news = false) }

    /** At most [MAX_ACTIVE] goals are worked on; the one that waited longest is next. */
    private fun promote() {
        store.update { doc ->
            val free = MAX_ACTIVE - doc.goals.count { it.state == GoalState.ACTIVE }
            val next = doc.goals.filter { it.state == GoalState.QUEUED }.sortedBy { it.createdAt }.take(free.coerceAtLeast(0)).map { it.id }.toSet()
            doc.copy(goals = doc.goals.map { if (it.id in next) it.copy(state = GoalState.ACTIVE, startedOn = it.startedOn ?: today()) else it })
        }
    }

    companion object {
        const val MAX_ACTIVE = 5
        const val MAX_DRAFTS = 3
        const val MAX_REPLY = 400
        const val REMIND_DAYS = 6L
        private const val DAY_MS = 86_400_000L
        private const val ID = 8
        private const val MAX_DAYS = 400
    }
}
