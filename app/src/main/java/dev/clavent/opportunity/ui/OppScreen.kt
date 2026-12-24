package dev.clavent.opportunity.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.Entry
import dev.clavent.opportunity.Corner
import dev.clavent.opportunity.Dropped
import dev.clavent.opportunity.Halt
import dev.clavent.opportunity.Idea
import dev.clavent.opportunity.IdeaState
import dev.clavent.opportunity.Look
import dev.clavent.opportunity.LineKind
import dev.clavent.opportunity.LookKind
import dev.clavent.opportunity.LookState
import dev.clavent.opportunity.OppDoc
import dev.clavent.opportunity.OppHost
import dev.clavent.opportunity.News
import dev.clavent.opportunity.OppWork
import dev.clavent.opportunity.PostState
import dev.clavent.opportunity.TrialPlan
import dev.clavent.opportunity.TrialRules
import java.time.LocalDate

/** Everything the corner's pages show, worked out from the records at one moment. */
internal class OppUi(
    val doc: OppDoc,
    private val corner: Corner,
    val halt: Halt? = null,
    /** Incomes of the budget no trial has claimed yet. */
    val incomes: List<Entry> = emptyList(),
) {
    val today: LocalDate = corner.day()
    private val monday = corner.week()

    /** Ideas of this week with both sides written; the ones worth a trial come first. */
    val ideas: List<Idea> = ready { it >= monday }.sortedByDescending(Idea::worth)
    val older: List<Idea> = ready { it < monday && it >= today.minusDays(OLD) }
    val looks: List<Look> = doc.looks.filter { corner.day(it.at) >= monday }
    val going: Look? = doc.looks.firstOrNull { it.state == LookState.OPEN }
    private val searches = looks.filter { it.kind == LookKind.SEARCH && it.state != LookState.OPEN }
    val searched: Boolean = searches.any { it.state == LookState.DONE }
    val broken: Boolean = searches.isNotEmpty() && !searched
    val pages: Int = looks.sumOf { it.pages }

    /** What went in the week something went last. */
    val dropped: List<Dropped> = doc.dropped.lastOrNull()?.let { last -> doc.dropped.filter { corner.week(it.on) == corner.week(last.on) } }.orEmpty().reversed()
    val droppedNow: Int = doc.dropped.count { it.on >= monday }

    /** The last evening is here and its numbers are missing. */
    val late: Boolean = doc.trial?.let { TrialRules.waits(it, corner.now()) } == true

    fun plan(idea: Idea): TrialPlan = corner.plan(doc, idea)

    /** Another look can be asked for. */
    val may: Boolean = doc.on && doc.trial == null && going == null && !doc.wanted && looks.size < OppWork.PER_WEEK

    private fun ready(on: (LocalDate) -> Boolean) = doc.ideas.filter { it.state == IdeaState.READY && on(it.foundOn) }.sortedByDescending { it.foundOn }

    private companion object {
        const val OLD = 28L
    }
}

internal class OppActions(
    val back: () -> Unit = {},
    val start: (Int, List<String>) -> Unit = { _, _ -> },
    val change: (Answer) -> Unit = {},
    val stop: () -> Unit = {},
    val open: (String) -> Unit = {},
    val pass: (String) -> Unit = {},
    val now: () -> Unit = {},
    val how: () -> Unit = {},
    val unwish: (String) -> Unit = {},
    val tell: () -> Unit = {},
    val models: () -> Unit = {},
    val web: (String) -> Unit = {},
    val ideas: () -> Unit = {},
    val ledger: () -> Unit = {},
    val begin: (String, String) -> Unit = { _, _ -> },
    val leave: () -> Unit = {},
    val again: (String) -> Unit = {},
    val copy: (String) -> Unit = {},
    val post: (String, PostState) -> Unit = { _, _ -> },
    val count: (Int, Int) -> Unit = { _, _ -> },
    /** Kuruş or seconds, for the trial of that id. */
    val line: (String, LineKind, Long, String) -> Unit = { _, _, _, _ -> },
    val unline: (String, String) -> Unit = { _, _ -> },
    val income: (String, Entry) -> Unit = { _, _ -> },
)

/** What the user set under "Nasıl çalışayım?"; amounts are kuruş. */
internal data class Answer(
    val hours: Int,
    val topics: List<String>,
    val money: Long,
    val hour: Long,
)

private const val HOW = "how"
private const val IDEAS = "ideas"
private const val LEDGER = "ledger"

@Composable
fun OppScreen(
    app: ClaventApp,
    onBack: () -> Unit,
    onChat: () -> Unit,
    onModels: () -> Unit,
) {
    val host = app.opportunity
    val doc by host.corner.store.state.collectAsState()
    val halt by host.halt.collectAsState()
    var shown by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val incomes by host.incomes.collectAsState()
    LaunchedEffect(Unit) { host.beat() }
    LaunchedEffect(doc.trials) { host.lookAtIncomes() }
    if (doc.news != null) {
        LaunchedEffect(doc.news) {
            if (doc.news == News.RESULT) shown = doc.trials.lastOrNull { !it.running }?.id
            host.seen()
        }
    }
    // The time spent here is the user's work on the trial; the phone measures it so that nobody has to.
    LifecycleResumeEffect(Unit) {
        val from = SystemClock.elapsedRealtime()
        onPauseOrDispose { host.onPage((SystemClock.elapsedRealtime() - from) / 1_000) }
    }
    val up = { if (shown == null) onBack() else shown = if (doc.trials.any { it.id == shown }) LEDGER else null }
    val act =
        OppActions(
            back = up,
            start = host::start,
            change = {
                host.change(it.hours, it.topics, it.money, it.hour)
                shown = null
            },
            stop = {
                host.stop()
                shown = null
            },
            open = { shown = it },
            pass = {
                host.pass(it)
                shown = null
            },
            now = host::lookNow,
            how = { shown = HOW },
            unwish = host::unwish,
            tell = onChat,
            models = onModels,
            web = { url -> OppHost.web(url)?.let { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, it)) } } },
            ideas = { shown = IDEAS },
            ledger = { shown = LEDGER },
            begin = { id, mark ->
                host.begin(id, mark)
                shown = null
            },
            leave = {
                shown = doc.trial?.id
                host.leave()
            },
            again = {
                host.again(it)
                shown = null
            },
            copy = { text ->
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.opp_title), text))
            },
            post = host::post,
            count = host::count,
            line = host::line,
            unline = host::unline,
            income = host::income,
        )
    BackHandler(enabled = shown != null) { up() }
    val ui = OppUi(doc, host.corner, halt, incomes)
    val idea = shown?.let(doc::idea)?.takeIf { it.state == IdeaState.READY }
    val over = doc.trials.firstOrNull { it.id == shown && !it.running }
    val trial = doc.trial
    when {
        doc.startedOn == null -> StartPage(doc, act)
        shown == HOW -> HowPage(ui, act)
        shown == LEDGER -> LedgerPage(ui, act)
        idea != null -> IdeaPage(idea, ui, act)
        over != null -> OverPage(over, ui, act)
        trial != null && shown != IDEAS -> TrialPage(trial, ui, act)
        else -> WeekPage(ui, act)
    }
}
