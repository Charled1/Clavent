package dev.clavent.opportunity

import android.net.Uri
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.Entry
import dev.clavent.budget.Kind
import dev.clavent.chat.StreamEvent
import dev.clavent.diag.DiagLog
import dev.clavent.goals.GoalQueue
import dev.clavent.goals.GoalTalk
import dev.clavent.health.KeystoreFieldCipher
import dev.clavent.mcp.PhoneTool
import dev.clavent.ui.nav.Destination
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.time.YearMonth

/** The opportunity corner on this phone's stores (ADR-0112). */
class OppHost(private val app: ClaventApp) {
    private val cipher = KeystoreFieldCipher()
    val corner = Corner(OppStore(File(app.filesDir, DIR), cipher::encrypt, cipher::decrypt))
    private val pages = Pages()
    private val queue = OppQueue(app, pages)
    private val work = OppWork(corner, queue, pages)

    private val _halt = MutableStateFlow<Halt?>(null)

    /** Why a look that is due does not run; null when none is due or it runs. */
    val halt: StateFlow<Halt?> = _halt

    @Volatile private var beat: Job? = null

    /** Something here needs the heartbeat. */
    val active: Boolean get() = corner.store.open().alive

    /** Looks of today; they come out of the day's share of the goals. */
    fun today(): Int = corner.store.open().looks.count { corner.day(it.at) == corner.day() }

    /** The engine's own events of a look: the pages it opened. */
    fun engine(
        session: String,
        event: StreamEvent,
    ) = queue.engine(session, event)

    fun tools(): List<PhoneTool> = oppTools(corner, pages) { words -> GoalTalk.said(app.chat.items.value, words) }

    /** The page wants the records; the first read may wait for the key store. */
    fun open() = act { }

    fun beat() {
        if (beat?.isActive == true) return
        beat = act { look() }
    }

    fun start(
        hours: Int,
        topics: List<String>,
    ) = act { corner.start(hours, topics) }

    fun change(
        hours: Int,
        topics: List<String>,
        money: Long,
        hour: Long,
    ) = act { corner.change(hours, topics, money, hour) }

    fun begin(
        idea: String,
        mark: String,
    ) = act {
        corner.begin(idea, mark)
        look()
    }

    fun leave() = act { corner.leave() }

    fun again(id: String) = act { corner.again(id) }

    fun post(
        id: String,
        state: PostState,
    ) = act {
        corner.post(id, state)
        look()
    }

    fun count(
        views: Int,
        came: Int,
    ) = act { corner.count(views, came) }

    fun line(
        trial: String,
        kind: LineKind,
        amount: Long,
        text: String,
    ) = act { corner.line(kind, amount, text, LineBy.HAND, trial) }

    fun unline(
        trial: String,
        line: String,
    ) = act { corner.unline(trial, line) }

    fun income(
        trial: String,
        entry: Entry,
    ) = act { corner.line(LineKind.EARNED, entry.amount, entry.note.ifBlank { entry.category }, LineBy.BUDGET, trial, entry.id) }

    /** A page left open on the table is not work: one stretch counts for ten minutes at most. */
    fun onPage(seconds: Long) = act { if (seconds >= GLANCE) corner.onPage(seconds.coerceAtMost(STRETCH)) }

    private val _incomes = MutableStateFlow<List<Entry>>(emptyList())
    val incomes: StateFlow<List<Entry>> = _incomes

    /** Incomes since the first trial that no trial has claimed; nothing is read while there is no trial. */
    fun lookAtIncomes() =
        act {
            val doc = corner.store.open()
            val from = doc.trials.minOfOrNull { it.startedOn } ?: return@act
            val taken = doc.trials.flatMap { it.lines }.mapNotNull { it.record }.toSet()
            val month = YearMonth.from(corner.day())
            _incomes.value =
                (0L until MONTHS).flatMap { app.budgetTools.read(month.minusMonths(it)).entries }
                    .filter { it.kind == Kind.INCOME && it.id != 0L && it.date >= from && it.id !in taken }
                    .sortedByDescending { it.date }.take(INCOMES)
        }

    fun stop() = act { corner.stop() }

    fun pass(id: String) = act { corner.pass(id) }

    fun unwish(text: String) = act { corner.unwish(text) }

    fun lookNow() =
        act {
            corner.lookNow()
            look()
        }

    /** The user has the page open: what is new was seen and needs no notification. */
    fun seen() = act { corner.told() }

    private suspend fun look() {
        val blocked = work.tick()
        val doc = corner.store.open()
        _halt.value =
            when {
                work.due(doc) == null || doc.looks.any { it.state == LookState.OPEN } -> null
                blocked != null -> Halt(blocked, model = true)
                else -> Halt(app.getString(queue.waits()), model = false)
            }
        val news = doc.news ?: return
        if (app.mind.tell("opportunity-news", app.getString(news.text()), Destination.OPPORTUNITY.name)) corner.told()
    }

    private fun News.text(): Int =
        when (this) {
            News.IDEAS -> R.string.opp_notify
            News.POSTS -> R.string.opp_notify_posts
            News.NUMBERS -> R.string.opp_notify_numbers
            News.RESULT -> R.string.opp_notify_result
            News.REST -> R.string.opp_notify_rest
        }

    private fun act(run: suspend () -> Unit): Job =
        app.scope.launch(Dispatchers.IO) {
            try {
                corner.store.open()
                run()
            } catch (stopped: CancellationException) {
                throw stopped
            } catch (e: Exception) {
                DiagLog.error(DIR, "corner failed", e)
            }
        }

    companion object {
        const val DIR = "opportunity"
        private const val GLANCE = 5L
        private const val STRETCH = 600L
        private const val MONTHS = 3L
        private const val INCOMES = 8

        /** Only a web page: an address the model wrote must not open another app's screen. */
        fun web(url: String): Uri? = Uri.parse(url).takeIf { it.scheme in setOf("https", "http") && !it.host.isNullOrEmpty() }
    }
}

/** [model]: the model's settings can mend it; otherwise it passes by itself or by the switch it names. */
data class Halt(
    val why: String,
    val model: Boolean,
)

/** The corner's looks in the app's own task queue, with the look's own few tools. */
internal class OppQueue(
    private val app: ClaventApp,
    private val pages: Pages,
) : OppRuns {
    override suspend fun blocked(): String? = app.tasks.blocked()?.let(app::getString)

    override fun mayStart(): Boolean = app.settings.agentJobsEnabled.value && app.goals.left() > 0 && GoalQueue.free(app)

    /** Why [mayStart] says no. */
    fun waits(): Int =
        when {
            !app.settings.agentJobsEnabled.value -> R.string.opp_wait_jobs
            app.settings.goals.perDay.value == 0 -> R.string.opp_wait_none
            app.goals.left() == 0 -> R.string.opp_wait_day
            else -> R.string.opp_wait_free
        }

    override fun enqueue(
        look: Look,
        prompt: String,
    ): Boolean = app.tasks.enqueueGoal(LOOK + look.id, app.getString(R.string.opp_run_name), prompt, OppRights.tools(look.kind), look.id) != null

    override fun state(look: Look): LookEnd =
        when (val s = GoalQueue.of(app.tasks.runHistory.value.firstOrNull { it.request.triggerKey == look.id }, 0)) {
            dev.clavent.goals.RunState.Going -> LookEnd.Going
            dev.clavent.goals.RunState.Lost -> LookEnd.Lost
            is dev.clavent.goals.RunState.Ended -> LookEnd.Ended(s.ok, s.seconds)
        }

    fun engine(
        session: String,
        event: StreamEvent,
    ) = note(pages, session, event)

    companion object {
        /** The engine session of a task named [LOOK]…; the engine writes the colon as a dash. */
        private const val SESSION = "auto_opp-"

        fun note(
            pages: Pages,
            session: String,
            event: StreamEvent,
        ) {
            val look = session.takeIf { it.startsWith(SESSION) }?.removePrefix(SESSION)?.substringBefore('_') ?: return
            when (event) {
                is StreamEvent.ToolUse -> pages.asked(look, event.id, event.name.substringAfterLast("__"))
                is StreamEvent.ToolResult -> pages.answered(look, event.toolUseId, event.text, !event.isError)
                is StreamEvent.Done -> pages.cost(look, event.tokens ?: 0)
                else -> Unit
            }
        }
    }
}
