package dev.clavent.proactive

import dev.clavent.assistant.DismissStore
import dev.clavent.automation.AgentTask
import dev.clavent.budget.Month
import dev.clavent.budget.Pool
import dev.clavent.diag.DiagLog
import dev.clavent.tools.notify.NotificationEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Sparse notifications (spec §5.4 step 5): under the daily [limit], never in quiet hours or while the app is open. */
object NotifyLimit {
    fun allow(
        sentToday: Int,
        limit: Int,
        quiet: Boolean,
        appShowing: Boolean,
    ): Boolean = !quiet && !appShowing && sentToday < limit
}

/** What the detectors read. The heavy parts (budget, futures) default to "nothing", so a detector stays quiet. */
class ProactiveInputs(
    val notifications: () -> List<NotificationEntry>,
    val isPosted: (String) -> Boolean,
    val dialers: Set<String>,
    val zone: ZoneId = ZoneId.systemDefault(),
    val month: () -> Month? = { null },
    /** This month in the single pool (spec 2026-12-06); null = nothing to say. */
    val pool: () -> Pool? = { null },
    val equity: suspend () -> Double? = { null },
    val monthSavingShown: () -> LocalDate? = { null },
    val setMonthSavingShown: (LocalDate) -> Unit = {},
    val lastEquity: () -> Double? = { null },
    val setLastEquity: (Double) -> Unit = {},
)

/**
 * Runs the detectors, routes each new candidate through the gate and writes the card (spec §5.2–5.4). A candidate is
 * judged once per process: a dropped one is remembered in memory so the model is not asked again.
 */
class ProactiveEngine(
    private val feed: ProactiveFeed,
    private val gate: ProactiveGate,
    private val text: ProactiveText,
    /** Posts the notification for [ProactiveCard] with the content-free line; true when it went out. */
    private val notifier: (ProactiveCard, String) -> Boolean,
    private val inputs: ProactiveInputs,
    private val enabled: () -> Boolean,
    private val sources: () -> Set<String>,
    private val limit: () -> Int,
    private val quiet: () -> Boolean,
    private val appShowing: () -> Boolean,
    private val sent: DismissStore,
    /** E6: apps whose notifications may become cards (null: no gate, tests only). */
    private val apps: () -> Set<String>? = { null },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private val judged = HashSet<String>()

    private fun today(): LocalDate = Instant.ofEpochMilli(clock()).atZone(inputs.zone).toLocalDate()

    private fun sourceOf(kind: String): String? =
        when (kind) {
            Kinds.UNREAD, Kinds.MISSED_CALL, Kinds.FOLLOW_UP -> SOURCE_MESSAGES
            Kinds.CAMPAIGN -> SOURCE_CAMPAIGNS
            Kinds.MONTH_SAVING -> SOURCE_BUDGET
            Kinds.REAL_BALANCE -> SOURCE_FUTURES
            else -> null
        }

    /** Notifications: unread chats, missed calls, bills and campaigns. */
    suspend fun runLight() {
        if (!enabled()) return
        val now = clock()
        val all = inputs.notifications()
        val candidates =
            Detectors.unread(all, inputs.isPosted, now, today()) +
                Detectors.missedCalls(all, inputs.dialers, today(), inputs.zone) +
                Detectors.notificationCandidates(all, now - LIGHT_WINDOW_MS, inputs.zone)
        val chosen = apps()
        handle(if (chosen == null) candidates else candidates.filter { ProactiveApps.allowed(it.pkg, chosen) })
    }

    /** Budget and futures: called at most hourly by the app. */
    suspend fun runHeavy() {
        if (!enabled()) return
        val today = today()
        val on = sources()
        val out = mutableListOf<Candidate>()
        if (SOURCE_BUDGET in on) {
            runCatching { inputs.month() }.getOrNull()?.let { m ->
                Detectors.monthSaving(m, today, inputs.monthSavingShown(), runCatching { inputs.pool() }.getOrNull())?.let {
                    out += it
                    inputs.setMonthSavingShown(today)
                }
            }
        }
        if (SOURCE_FUTURES in on) {
            val equity = runCatching { inputs.equity() }.getOrNull()
            if (equity != null) {
                val last = inputs.lastEquity()
                val c = Detectors.realBalance(equity, last, today)
                if (c != null) out += c
                if (last == null || c != null) inputs.setLastEquity(equity)
            }
        }
        handle(out)
    }

    /** A feed task's result (spec §5.3): always a feed card, never a notification. */
    suspend fun onTaskResult(
        task: AgentTask,
        result: String,
    ) {
        if (!enabled()) return
        val kind = Kinds.TASK_PREFIX + task.id
        if (kind in feed.muted()) return
        val body = taskBody(result)
        val card =
            ProactiveCard(
                id = "$kind:${clock()}",
                source = CardSource.TASK,
                kind = kind,
                title = task.name,
                body = body,
                prompt = text.taskPrompt(body),
                createdAt = clock(),
                route = Route.FEED,
            )
        mutex.withLock { feed.add(card) }
    }

    private suspend fun handle(candidates: List<Candidate>) =
        mutex.withLock {
            val on = sources()
            val muted = feed.muted()
            var notifiedNow = 0
            for (c in candidates) {
                if (c.id in judged || feed.has(c.id) || c.kind in muted) continue
                if (sourceOf(c.kind)?.let { it !in on } == true) continue
                judged += c.id
                val verdict = gate.route(c)
                if (verdict.route == Route.DROP || verdict.kind in muted) continue
                // A sensitive app's text never reaches the feed file (G1 O-8): neither the
                // excerpt nor the subject (the notification title) may reach the card, its
                // prompt, or feed.json — both are dropped together.
                val shown =
                    c.copy(
                        kind = verdict.kind,
                        subject = if (verdict.sensitive) null else c.subject,
                        excerpt = if (verdict.sensitive) null else c.excerpt,
                        callNumber = if (verdict.sensitive) null else c.callNumber,
                    )
                val reason =
                    when {
                        verdict.route != Route.NOTIFY -> null
                        quiet() -> "quiet"
                        appShowing() -> "active"
                        !NotifyLimit.allow(sent.todayIds().size, limit(), false, false) -> "limit"
                        shown.kind == Kinds.CAMPAIGN && feed.campaignsPaused(clock()) -> "campaign_pause"
                        shown.kind in setOf(Kinds.UNREAD, Kinds.CAMPAIGN) && feed.recentlyNotified(shown.kind, clock()) -> "recent"
                        else -> null
                    }
                val route = if (reason == null) verdict.route else Route.FEED
                val card =
                    ProactiveCard(
                        c.id,
                        CardSource.RULE,
                        shown.kind,
                        text.title(shown),
                        text.body(shown),
                        text.prompt(shown),
                        clock(),
                        route,
                        attention = verdict.route == Route.NOTIFY,
                        deliveryReason = reason,
                        action = shown.callNumber?.let { "tel:$it" },
                    )
                if (!feed.add(card.copy(excerpt = shown.excerpt, replyKey = shown.replyKey))) continue
                if (route == Route.NOTIFY) {
                    val posted =
                        try {
                            notifier(card, text.notificationLine(shown.kind))
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: RuntimeException) {
                            false
                        }
                    if (posted) {
                        sent.dismiss(card.id)
                        notifiedNow++
                    } else {
                        feed.deliveryFailed(card.id)
                    }
                }
            }
            // Count only, never content (rule 6).
            if (notifiedNow > 0) DiagLog.log(TAG, "notified $notifiedNow")
        }

    companion object {
        const val SOURCE_MESSAGES = "messages"
        const val SOURCE_CAMPAIGNS = "campaigns"
        const val SOURCE_BUDGET = "budget"
        const val SOURCE_FUTURES = "futures"
        val ALL_SOURCES = setOf(SOURCE_MESSAGES, SOURCE_CAMPAIGNS, SOURCE_BUDGET, SOURCE_FUTURES)
        const val DEFAULT_LIMIT = 3
        const val MAX_LIMIT = 5

        // User 2026-12-06: the agenda stopped mid-sentence at 500; the card folds to four lines, so it holds the whole answer.
        private const val MAX_TASK_BODY = 8_000

        /** The task's answer for its card: whole, or cut at the last line break before the cap with "…". */
        internal fun taskBody(result: String): String {
            val t = result.trim()
            if (t.length <= MAX_TASK_BODY) return t
            val cut = t.lastIndexOf('\n', MAX_TASK_BODY).takeIf { it > MAX_TASK_BODY / 2 } ?: MAX_TASK_BODY
            return t.take(cut).trimEnd() + "\n…"
        }

        private const val LIGHT_WINDOW_MS = 2 * 60 * 60 * 1000L
        private const val TAG = "proactive"
    }
}
