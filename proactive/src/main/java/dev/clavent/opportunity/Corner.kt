package dev.clavent.opportunity

import dev.clavent.budget.Money
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.UUID

/** The opportunity corner's records and the user's own acts on them (ADR-0112). */
class Corner(
    val store: OppStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    fun millis() = clock()

    fun day(at: Long = clock()): LocalDate = Instant.ofEpochMilli(at).atZone(zone()).toLocalDate()

    fun week(day: LocalDate = day()): LocalDate = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    fun now(): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(clock()), zone())

    fun room(doc: OppDoc) = Room(doc.hours.toDouble() * Room.WEEKS, (doc.money / LIRA).toInt())

    /** "Aramaya başla", and later every change of the two answers. */
    fun start(
        hours: Int,
        topics: List<String>,
    ) = store.update {
        it.copy(
            on = true,
            hours = hours.coerceIn(OppDoc.HOUR_RANGE),
            topics = clean(topics),
            startedOn = it.startedOn ?: day(),
            rest = false,
            goneOn = if (it.rest) it.trials.size else it.goneOn,
        )
    }

    /** The two answers changed while the corner stands or runs; it does not start by this. */
    fun change(
        hours: Int?,
        topics: List<String>?,
        money: Long? = null,
        hour: Long? = null,
    ) = store.update {
        it.copy(
            hours = hours?.coerceIn(OppDoc.HOUR_RANGE) ?: it.hours,
            topics = topics?.let(::clean) ?: it.topics,
            money = money?.coerceIn(OppDoc.MONEY_RANGE) ?: it.money,
            hour = hour?.coerceIn(OppDoc.HOUR_VALUES) ?: it.hour,
        )
    }

    private fun clean(topics: List<String>) = topics.map { it.trim().take(OppDoc.TOPIC) }.filter(String::isNotEmpty).distinct().take(OppDoc.MAX_TOPICS)

    /** Nothing is searched any more and a running trial ends; what was found and written down stays. */
    fun stop() = store.update { doc -> (doc.trial?.let { doc.with(it.ended(TrialState.LEFT, TrialEnd.USER)) } ?: doc).copy(on = false, wanted = false) }

    fun lookNow() = store.update { if (it.on) it.copy(wanted = true) else it }

    /** The user's own idea goes to the end of the list; false when the list is full or it is there already. */
    fun wish(
        text: String,
        now: Boolean,
    ): Boolean {
        var kept = false
        store.update { doc ->
            val known = doc.wishes.any { IdeaRules.alike(it, text) }
            kept = !known && doc.wishes.size < OppDoc.MAX_WISHES
            val next = if (kept) doc.copy(wishes = doc.wishes + text) else doc
            if (now && doc.on && (kept || known)) next.copy(wanted = true) else next
        }
        return kept
    }

    fun unwish(text: String) = store.update { it.copy(wishes = it.wishes - text) }

    fun pass(id: String) = store.update { doc -> doc.idea(id)?.takeIf { it.state == IdeaState.READY }?.let { doc.with(it.copy(state = IdeaState.PASSED, endedOn = day())) } ?: doc }

    fun told() = store.update { it.copy(news = null) }

    /** What the user would say yes to now; the month's own limit can make its money smaller. */
    fun plan(
        doc: OppDoc,
        idea: Idea,
    ): TrialPlan {
        val month = doc.trials.flatMap { it.lines }.filter { it.kind == LineKind.SPENT && it.on.withDayOfMonth(1) == day().withDayOfMonth(1) }.sumOf { it.amount }
        val money = minOf(doc.money, (OppDoc.MONTH - month).coerceAtLeast(0))
        return TrialPlan(idea.id, idea.title, idea.what, idea.way, money, doc.hours * Room.WEEKS * MINUTES, doc.hour)
    }

    /** "Bu fikri dene". [mark] is the plan the user read; nothing starts when it is not the plan of now. */
    fun begin(
        id: String,
        mark: String,
    ): Trial? {
        var made: Trial? = null
        store.update { doc ->
            val idea = doc.idea(id)?.takeIf { it.state == IdeaState.READY } ?: return@update doc
            val plan = plan(doc, idea)
            if (!doc.on || doc.trial != null || plan.mark != mark) return@update doc
            val trial = Trial(key(), plan, day(), day().plusDays(plan.days - 1L))
            made = trial
            doc.with(idea.copy(state = IdeaState.TRIED, endedOn = day())).copy(trials = doc.trials + trial)
        }
        return made
    }

    private fun Trial.ended(
        state: TrialState,
        end: TrialEnd,
    ) = copy(state = state, end = end, endedOn = day())

    fun leave() = store.update { doc -> doc.trial?.let { doc.with(it.ended(TrialState.LEFT, TrialEnd.USER)) } ?: doc }

    /** An unclear trial goes on for the same number of days, once, with the plan and the ledger it has. */
    fun again(id: String) =
        store.update { doc ->
            val t = doc.trials.firstOrNull { it.id == id } ?: return@update doc
            if (!doc.on || doc.trial != null || t.state != TrialState.UNCLEAR || t.extended) return@update doc
            doc.with(t.copy(state = TrialState.RUNNING, end = null, endedOn = null, extended = true, asked = false, lastDay = day().plusDays(t.plan.days - 1L)))
        }

    /** The numbers so far, as the user says them; a second word on the same day replaces the first. */
    fun count(
        views: Int,
        came: Int,
    ): Boolean {
        if (came < 0 || views < came || store.open().trial == null) return false
        store.update { doc -> doc.trial?.let { t -> doc.with(t.copy(counts = t.counts.filter { it.on != day() } + Count(day(), views, came))) } ?: doc }
        judge()
        return true
    }

    /** A line for trial [id], the running one when null. A budget record counts once. */
    fun line(
        kind: LineKind,
        amount: Long,
        text: String,
        by: LineBy,
        id: String? = null,
        record: Long? = null,
    ): Boolean {
        if (amount <= 0) return false
        var kept = false
        store.update { doc ->
            val t = (if (id == null) doc.trial else doc.trials.firstOrNull { it.id == id }) ?: return@update doc
            if (record != null && doc.trials.any { o -> o.lines.any { it.record == record } }) return@update doc
            kept = true
            doc.with(t.copy(lines = t.lines + Line(key(), kind, amount, text.trim().take(TEXT), day(), by, record)))
        }
        judge()
        return kept
    }

    fun unline(
        id: String,
        line: String,
    ) = store.update { doc -> doc.trials.firstOrNull { it.id == id }?.let { t -> doc.with(t.copy(lines = t.lines.filterNot { it.id == line && it.by != LineBy.PAGE })) } ?: doc }

    /** Time the corner's pages were open while a trial runs; one line a day. */
    fun onPage(seconds: Long) {
        if (seconds <= 0) return
        store.update { doc ->
            val t = doc.trial ?: return@update doc
            val today = t.lines.firstOrNull { it.by == LineBy.PAGE && it.on == day() }
            val next = today?.copy(amount = today.amount + seconds) ?: Line(key(), LineKind.TIME, seconds, "", day(), LineBy.PAGE)
            doc.with(t.copy(lines = t.lines.filter { it.id != next.id } + next))
        }
        judge()
    }

    /** Texts that passed [PostRules]; false when no trial runs. */
    fun drafted(texts: List<String>): Boolean {
        if (store.open().trial == null) return false
        store.update { doc -> doc.trial?.let { t -> doc.with(t.copy(posts = t.posts + texts.map { Post(key(), it, on = day()) })) } ?: doc }
        return true
    }

    fun post(
        id: String,
        state: PostState,
    ) = store.update { doc ->
        doc.trial?.let { t -> doc.with(t.copy(posts = t.posts.map { if (it.id == id && it.state == PostState.READY) it.copy(state = state, on = day()) else it })) } ?: doc
    }

    /** Ends what is over, asks for the last numbers once, and rests after [TrialRules.ROW] that did not work. */
    fun judge() =
        store.update { doc ->
            val t = doc.trial ?: return@update doc
            val over = TrialRules.judge(t, now())
            if (over == null) {
                return@update if (!t.asked && TrialRules.waits(t, now())) doc.with(t.copy(asked = true)).copy(news = News.NUMBERS) else doc
            }
            val next = doc.with(t.ended(over.first, over.second)).copy(news = News.RESULT)
            if (TrialRules.row(next) >= TrialRules.ROW) next.copy(on = false, wanted = false, rest = true, news = News.REST) else next
        }

    private fun key() = UUID.randomUUID().toString().take(ID)

    /** The same thing is on the page already or went away less than [IdeaRules.QUIET_DAYS] days ago. */
    fun known(
        doc: OppDoc,
        title: String,
    ): String? {
        val since = day().minusDays(IdeaRules.QUIET_DAYS)
        return doc.ideas.firstOrNull { (it.endedOn ?: day()) >= since && IdeaRules.alike(it.title, title) }?.title
            ?: doc.dropped.firstOrNull { it.on >= since && IdeaRules.alike(it.title, title) }?.title
    }

    fun drop(
        title: String,
        why: String,
        barred: Barred? = null,
    ) = store.update { doc ->
        if (known(doc, title) != null) {
            doc
        } else {
            doc.copy(
                dropped = (doc.dropped + Dropped(title, why, day(), barred)).takeLast(OppDoc.MAX_DROPPED),
                wishes =
                    doc.wishes.filterNot {
                        IdeaRules.alike(it, title)
                    },
            )
        }
    }

    /** Ideas of this week that are still in the running; the count is the week's limit. */
    fun thisWeek(doc: OppDoc): List<Idea> = doc.ideas.filter { week(it.foundOn) == week() && it.state != IdeaState.DROPPED }

    fun found(make: (String) -> Idea): Idea? {
        var made: Idea? = null
        store.update { doc ->
            if (thisWeek(doc).size >= IdeaRules.PER_WEEK) return@update doc
            val idea = make(key())
            made = idea
            doc.copy(ideas = (doc.ideas + idea).takeLast(OppDoc.MAX_IDEAS), wishes = doc.wishes.filterNot { IdeaRules.alike(it, idea.title) })
        }
        return made
    }

    /** The other side is written. [fatal]: the reason that ends it. [broken]: numbers of the proofs that did not hold. */
    fun weighed(
        id: String,
        against: List<Against>,
        broken: Set<Int>,
        doubted: Boolean,
        fatal: String?,
    ) = store.update { doc ->
        val idea = doc.idea(id)?.takeIf { it.state == IdeaState.FOUND } ?: return@update doc
        val left = idea.proofs.filterIndexed { i, _ -> i + 1 !in broken }.toSet()
        val next = idea.copy(askers = idea.askers.filter { it in left }, payers = idea.payers.filter { it in left }, against = against, doubted = doubted)
        if (fatal == null) {
            doc.with(next.copy(state = IdeaState.READY))
        } else {
            doc.with(next.copy(state = IdeaState.DROPPED, endedOn = day())).copy(dropped = (doc.dropped + Dropped(idea.title, fatal, day())).takeLast(OppDoc.MAX_DROPPED))
        }
    }

    private companion object {
        const val ID = 8
        const val MINUTES = 60
        val LIRA: Long get() = Money.one
        const val TEXT = 80
    }
}
