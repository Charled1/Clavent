package dev.clavent.goals

import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.chat.StreamEvent
import dev.clavent.diag.DiagLog
import dev.clavent.health.KeystoreFieldCipher
import dev.clavent.mcp.PhoneTool
import dev.clavent.signal.Area
import dev.clavent.signal.Share
import dev.clavent.tools.calendar.CalendarTool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Something the user's own records suggest; it becomes a goal only through the chat and "Başla". */
sealed interface GoalHint {
    data class Saving(
        val name: String,
    ) : GoalHint

    data class Photos(
        val count: Int,
    ) : GoalHint
}

/** Goals on this phone's stores (ADR-0106). */
class GoalHost(private val app: ClaventApp) {
    private val cipher = KeystoreFieldCipher()
    val goals = Goals(GoalStore(File(app.filesDir, DIR), cipher::encrypt, cipher::decrypt))

    private val meters =
        Meters(
            GoalRecords(
                app.mainMoney,
                app.money.book,
                app.health,
                app.healthPrefs,
                open = { (app.settings.mindShares.value[it] ?: Share.OFF) != Share.OFF },
                count = { GoalRecords.count(app, it) },
                events = CalendarTool(app)::between,
                games = ::games,
            ),
        )

    private fun share(area: Area) = app.settings.mindShares.value[area] ?: Share.OFF

    private val links =
        GoalLinks(
            app.mainMoney,
            app.money.book,
            app.healthPrefs,
            ::share,
            setLimit = { name, limit -> app.budgetStore.setLimit(name, limit) },
            budgetChanged = app.budgetDesk::changed,
            teams = { app.sports.favorites().map { it.name } },
            count = { GoalRecords.count(app, it) },
        )

    private val desk =
        object : GoalDesk {
            override fun chat() = app.chatTaskOrigin()

            override fun said(words: String) = GoalTalk.said(app.chat.items.value, words)

            override suspend fun readings() = look()

            override fun tells(kind: MeterKind) = GoalTalk.tells(kind, ::share, app.settings.goals.healthNumbers.value)

            override fun free() = app.settings.goals.free.value

            override fun mayAsk() = GoalTalk.mayAsk(app.approvals.fullActive.value, app.settings.goals.askUnderFull.value)

            override fun remind(
                goal: Goal,
                at: LocalDateTime,
                text: String,
            ) = queue.remind(goal, at, text)
        }

    val seen = RunLog()
    private val queue = GoalQueue(app, seen)
    private val work =
        GoalWork(
            goals,
            queue,
            seen,
            // A look of the opportunity corner spends from the same day.
            limits = { app.settings.goals.limits.let { it.copy(perDay = (it.perDay - app.opportunity.today()).coerceAtLeast(0)) } },
            tells = desk::tells,
            words =
                object : WorkWords {
                    override fun failed() = app.getString(R.string.goals_log_failed)

                    override fun nothing() = app.getString(R.string.goals_log_nothing)

                    override fun stopped() = app.getString(R.string.goals_log_stopped)

                    override fun hopeless() = app.getString(R.string.goals_log_hopeless)
                },
            clock = goals::millis,
            zone = goals::zone,
        )

    /** The engine's own events of a goal's turn. */
    fun engine(
        session: String,
        event: StreamEvent,
    ) = queue.engine(session, event)

    private val _halt = MutableStateFlow<String?>(null)

    /** Why the work that is due cannot be done now; null when nothing is in the way. */
    val halt: StateFlow<String?> = _halt

    /** Turns left of the day, the corner's looks counted. */
    fun left(): Int = (Wakes.left(goals.store.open().turns, goals.today(), goals.zone(), app.settings.goals.limits) - app.opportunity.today()).coerceAtLeast(0)

    /** Something here still needs the heartbeat. */
    val active: Boolean get() = goals.store.open().alive

    @Volatile private var beat: Job? = null

    @Volatile private var lookedAt = 0L

    /** The heartbeat's nudge: records once an hour, and at once when an answer or a finished turn waits. */
    fun beat() {
        if (beat?.isActive == true) return
        beat =
            app.scope.launch(Dispatchers.IO) {
                guarded("beat") {
                    val doc = goals.store.open()
                    val waiting = doc.turns.any { it.state == TurnState.OPEN } || doc.goals.any { it.reply != null }
                    val now = System.currentTimeMillis()
                    if (waiting || now - lookedAt !in 0 until HOUR_MS) {
                        lookedAt = now
                        _halt.value = work.tick(look())
                    }
                    goals.news()?.let { g -> if (app.mind.tell("goal-news:${g.id}", app.getString(R.string.goals_notify_news))) goals.newsTold(g.id) }
                    goals.toTell()?.let { (g, q) -> if (app.mind.tell("goal:${q.id}", app.getString(R.string.goals_notify))) goals.told(g.id, q.id) }
                }
            }
    }

    /** The smaller goal the user picked. A smaller saving target is the budget's own number, so it is changed there first. */
    fun restart(
        seen: Goal,
        to: Smaller,
        words: String,
    ) = act { if (to !is Smaller.Target || links.shrink(seen, to.amount)) goals.restart(seen.id, to, words) }

    fun watch(id: String) = act { goals.watch(id) }

    /** [option] with a request goes on to the chat as the user's own message, word for word as it stood on the screen. */
    fun answer(
        id: String,
        question: Question,
        option: QuestionOption?,
        text: String,
    ) = act {
        val request = option?.request
        if (goals.answer(id, question.id, text) && request != null) {
            app.chat.openMain()
            app.chat.send(request)
        }
    }

    fun tools(): List<PhoneTool> = goalTools(goals, links, desk) + goalTurnTools(goals, desk, seen)

    private val _failed = MutableStateFlow<String?>(null)

    /** The draft whose "Başla" could not write into its area. */
    val failed: StateFlow<String?> = _failed

    fun start(seen: Goal) =
        act {
            _failed.value = null
            if (!goals.start(seen, links::link) && goals.store.open().goal(seen.id) == seen) _failed.value = seen.id
        }

    fun discard(id: String) = act { goals.discard(id) }

    fun answerWish(
        id: String,
        seen: PlanWish,
        yes: Boolean,
    ) = act { goals.answerWish(id, seen, yes) }

    private val _readings = MutableStateFlow<Map<String, Reading>>(emptyMap())
    val readings: StateFlow<Map<String, Reading>> = _readings
    private val _hints = MutableStateFlow<List<GoalHint>>(emptyList())
    val hints: StateFlow<List<GoalHint>> = _hints
    private val looking = Mutex()

    /** Reads every open goal's records again; nothing on the page is older than this. */
    fun refresh() {
        app.scope.launch(Dispatchers.IO) { guarded("look") { look() } }
    }

    private suspend fun look(): Map<String, Reading> =
        looking.withLock {
            val today = goals.today()
            // A start that the end of the process cut off between the tap and the area's record.
            for (g in goals.store.open().goals.filter { it.state == GoalState.QUEUED && it.plan.approvedOn != null && it.meter.unlinked }) {
                links.link(g)?.let { goals.linked(it) }
            }
            val now = goals.store.open().goals.filter { it.state.open }.associate { it.id to read(it, today) }
            for ((id, r) in now) {
                if (goals.store.open().goal(id)?.meter?.kind == MeterKind.PHONE_LEFT) r.value?.let { goals.count(id, it) }
            }
            queue.sweep(goals.store.open().goals.filter { it.state.open }.map { it.id }.toSet())
            _readings.value = now
            if (now.isEmpty()) _hints.value = suggest()
            now
        }

    /** One broken store leaves its goal without a number, never the others. */
    private suspend fun read(
        goal: Goal,
        today: LocalDate,
    ): Reading =
        try {
            meters.read(goal, today)
        } catch (stopped: CancellationException) {
            throw stopped
        } catch (e: Exception) {
            DiagLog.error(TAG, "meter ${goal.meter.kind.key} not read", e)
            Reading(Verdict.UNKNOWN, Unknown.NO_SOURCE)
        }

    private fun suggest(): List<GoalHint> {
        val taken = goals.store.open().goals.map { it.meter.source }.toSet()
        val saving = runCatching { app.mainMoney.data.goals() }.getOrDefault(emptyList()).firstOrNull { it.due == null && it.id.toString() !in taken }
        val photos = runCatching { GoalRecords.count(app, "photos") }.getOrNull()?.takeIf { it >= MANY_PHOTOS && "photos" !in taken }
        return listOfNotNull(saving?.let { GoalHint.Saving(it.name) }, photos?.let { GoalHint.Photos(it) })
    }

    fun pause(id: String) = act { goals.pause(id) }

    fun resume(id: String) = act { goals.resume(id) }

    fun drop(id: String) = act { goals.drop(id) }

    fun finish(id: String) = act { goals.finish(id, byWord = true) }

    fun say(
        id: String,
        yes: Boolean,
    ) = act { goals.say(id, yes) }

    fun didStep(
        id: String,
        step: Int,
        done: Boolean,
    ) = act { goals.didStep(id, step, done) }

    private fun act(change: suspend () -> Unit) {
        app.scope.launch(Dispatchers.IO) {
            guarded("change") {
                change()
                look()
            }
        }
    }

    private suspend fun guarded(
        what: String,
        run: suspend () -> Unit,
    ) {
        try {
            run()
        } catch (stopped: CancellationException) {
            throw stopped
        } catch (e: Exception) {
            DiagLog.error(TAG, "$what failed", e)
        }
    }

    @Volatile private var gamesRead: Triple<String, LocalDate, List<LocalDate>>? = null

    /** The favourite team's match days in the next two weeks; one request a day, because the source counts them. */
    private suspend fun games(team: String): List<LocalDate>? {
        val fav = app.sports.favorites().firstOrNull { it.name.equals(team, ignoreCase = true) || it.id == team } ?: return null
        val today = goals.today()
        gamesRead?.takeIf { it.first == fav.id && it.second == today }?.let { return it.third }
        val league = app.sports.leagueById(fav.leagueId) ?: return null
        val board = app.sports.gamesOf(listOf(league), today, today.plusDays(MATCH_DAYS))
        if (board.failed.isNotEmpty()) return null
        val days =
            board.games.filter { it.has(fav.id) }.map { Instant.ofEpochMilli(it.start).atZone(ZoneId.systemDefault()).toLocalDate() }.distinct().sorted()
        gamesRead = Triple(fav.id, today, days)
        return days
    }

    companion object {
        const val DIR = "goals"
        private const val TAG = "goals"
        private const val HOUR_MS = 3_600_000L
        private const val MANY_PHOTOS = 2_000
        private const val MATCH_DAYS = 14L
    }
}
