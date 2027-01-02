package dev.clavent.policy

import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.clavent.mcp.ChatTurns
import dev.clavent.mcp.PauseGate
import dev.clavent.tools.screen.ScreenChange
import dev.clavent.ui.ApprovalKind
import dev.clavent.ui.ApprovalLook
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext

/**
 * Phone-side approvals: a heads-up notification with Allow/Deny (works over any app) and the same
 * request in the app's own UI. Unanswered requests are denied after [TIMEOUT_MS], patient ones never.
 */
class ApprovalCenter(
    private val context: Context,
    private val taskCalls: TaskCalls = TaskCalls.shared,
    private val workMode: () -> WorkMode = { WorkMode.ASK },
    private val chatTurns: ChatTurns = ChatTurns.shared,
    private val nonces: ActionNonce = ActionNonce.shared,
    // G2/A1 seams: the diagnostic log and the notification resources stay app-side; the host
    // app passes its logger and its R ids in, so :policy needs no app classes or resources.
    private val log: (String, String) -> Unit = { _, _ -> },
    private val iconRes: Int,
    private val channelNameRes: Int,
    private val allowRes: Int,
    private val denyRes: Int,
) : Approvals {
    /** [generation]: the chat turn that asked (audit C.11); null for task calls and private in-process approvals.
     *  [startedAt]: when the card appeared, for its countdown (UX bulgusu 5). */
    data class Pending(
        val id: Int,
        val tool: String,
        val title: String,
        val detail: String,
        val answer: CompletableDeferred<Boolean>,
        val generation: Long? = null,
        /** ADR-0064: the call's grant scope, when PolicyEngine computed one (phone-mcp calls). */
        val scope: TaskCalls.ApprovalScope? = null,
        /** ADR-0064: scope chips this card may offer; [GrantSpan.ONCE] only when no grant may be created. */
        val options: List<GrantSpan> = listOf(GrantSpan.ONCE),
        val turnKey: String? = null,
        /** The grant whose rate limit forced this card; approving it resets that counter. */
        val rateLimitedGrantId: String? = null,
        val startedAt: Long = System.currentTimeMillis(),
        /** The chat that asked (audit C.11); null for task calls, in-process approvals and legacy stamps. */
        val session: String? = null,
        /** Stitch 34: the call was outward (TaskCalls.Outward) when the card was asked. */
        val outward: Boolean = false,
        /** Stitch 34: a card nothing may skip (UserOnly / stored always-ask) when the card was asked. */
        val mustAsk: Boolean = false,
        val miniApp: TaskCalls.MiniApp? = null,
        /** How often the user already said yes to exactly this ([ApprovalHabits]). */
        val yesesBefore: Int = 0,
        /** No time limit ([TaskCalls.Patient]). */
        val patient: Boolean = false,
    )

    init {
        // Per-chat expiry (audit C.11): registering here never replaces another center's listener, and an
        // advance of one chat expires only that chat's cards and turn grants.
        chatTurns.addListener { session, generation -> expire(generation, session) }
    }

    /** Tasarım turu 5: the ten quiet minutes for message and screen approvals. */
    val quiet = ApprovalQuiet()

    /** ADR-0064: the scoped-grant book; persisted in prefs the model cannot write, audited via the store. */
    val grantsStore = ApprovalGrantsStore.shared(context)
    val grants get() = grantsStore.grants

    /** Stitch 38: the remembered mini-app tools; only a mini-app call from that app can be answered by them. */
    val miniGrants get() = grantsStore.miniGrants

    private val habits = ApprovalHabits(context.getSharedPreferences(ApprovalHabits.PREFS, Context.MODE_PRIVATE))

    /** How long a card waits before it expires (UX bulgusu 5); tests shorten it to reach expiry fast. */
    var timeoutMs: Long = TIMEOUT_MS

    private val ids = AtomicInteger(100)

    /** Spec 2026-12-06: the screen changed after the user said yes, so nothing was done; shown in the card area. */
    data class Notice(
        val id: Int,
        val change: ScreenChange,
        val at: Long,
    )

    private val _notice = MutableStateFlow<Notice?>(null)
    val notice: StateFlow<Notice?> = _notice

    fun screenChanged(
        change: ScreenChange,
        now: Long = System.currentTimeMillis(),
    ) {
        _notice.value = Notice(ids.incrementAndGet(), change, now)
    }

    fun clearNotice(id: Int) = _notice.update { cleared(it, id) }

    /** UX bulgusu 5: the last approval nobody answered in time; the chat turns it into an expiry notice. */
    data class Expired(
        val id: Int,
        val tool: String,
        val title: String,
        val at: Long,
    )

    private val _expired = MutableStateFlow<Expired?>(null)
    val expired: StateFlow<Expired?> = _expired

    /** UX bulgusu 4: a notification tap whose approval no longer exists in this process (after process death). */
    data class Stale(
        val id: Int,
        val at: Long,
    )

    private val _stale = MutableStateFlow<Stale?>(null)
    val stale: StateFlow<Stale?> = _stale
    private val _pending = MutableStateFlow<List<Pending>>(emptyList())
    val pending: StateFlow<List<Pending>> = _pending

    private val manager get() = context.getSystemService(NotificationManager::class.java)
    private val prefs = context.getSharedPreferences("approvals", Context.MODE_PRIVATE)

    /** Autonomous enables only the safe auto tool set; it never includes sensitive/outward actions. */
    val autoActive get() = WorkModePolicy.autoActive(workMode())

    /** Full approval: app-wide, no time limit, approves every tool incl. CARD_REQUIRED — except
     * money-moving tools ([MoneyActions]), which still card (user ruling 2026-12-13).
     * Hardline is checked before this class. */
    private val _fullActive = MutableStateFlow(prefs.getBoolean("fullApproval", false))
    val fullActive: StateFlow<Boolean> = _fullActive

    fun setFull(on: Boolean) {
        _fullActive.value = on
        prefs.edit().putBoolean("fullApproval", on).apply()
        log(TAG, if (on) "Full approval on" else "Full approval off")
        // Requests already on screen keep waiting for the user (Y9).
    }

    override suspend fun request(
        tool: String,
        title: String,
        detail: String,
    ): Boolean = ask(tool, title, detail).allowed

    /**
     * A dsh task's phone-mcp call runs inside its TaskCalls.Grant: its allow-list answers, the user is never asked.
     * Full approval (2026-12-13) silences every other card on every transport except money-moving tools.
     */
    override suspend fun ask(
        tool: String,
        title: String,
        detail: String,
    ): ApprovalAnswer {
        val ctx = currentCoroutineContext()
        val grant = ctx[TaskCalls.Grant]
        val userOnly = ctx[TaskCalls.UserOnly] != null
        val alwaysAsk = mustAsk(userOnly, ctx[TaskCalls.AlwaysAsk] != null, grant != null)
        val turn = if (grant == null || userOnly) ctx[TaskCalls.ChatTurn] else null
        if (OwnToolRule.decides(tool, ctx)) {
            return staleTurnAnswer(tool, ctx[TaskCalls.ChatTurn], chatTurns, TAG, log)
                ?: OwnToolRule.answer(tool, ctx).also { log(TAG, "Own tool ${ctx[TaskCalls.OwnTool]?.id.orEmpty()}: $tool ${it.refusal?.code ?: "allowed"}") }
        }
        val plain =
            when {
                alwaysAsk -> TaskCalls.Verdict.ASK
                else -> taskCalls.verdict(tool, autoActive, fullActive.value, grant, ctx[TaskCalls.PhoneMcp] != null)
            }
        val inputs = // ADR-0064 §5 ladder (hardline/AppAccess OFF ran in PolicyEngine).
            GrantLadder.Inputs(
                alwaysAsk, plain, ctx[TaskCalls.Outward] != null, fullActive.value, grant != null, autoActive,
                ctx[TaskCalls.PhoneMcp] != null && taskCalls.taskRunning && grant == null,
                money = MoneyActions.isMoney(tool), userOnly = userOnly,
            )
        val step = GrantLadder.step(inputs)
        earlyAnswer(step, tool, title, TAG, log)?.let { return it }
        val miniApp = ctx[TaskCalls.MiniApp]
        if (miniAppAnswers(miniApp, alwaysAsk, userOnly, tool, grantsStore.miniGrants)) {
            log(TAG, "Mini-app grant answered $tool for ${miniApp?.id}")
            return ApprovalAnswer.ALLOWED
        }
        val tryStep = step == GrantLadder.Step.TRY_EXPLICIT || step == GrantLadder.Step.TRY_EXPLICIT_THEN_TASK
        val trial =
            if (miniApp == null && tryStep) {
                tryGrants(step, ctx[TaskCalls.ApprovalScope], GrantLadder.turnKeyOf(ctx), turn, tool)
            } else {
                GrantTrial(null, GrantAnswer.NoMatch, GrantAnswer.NoMatch)
            }
        trial.outcome?.let { return it }
        if (miniApp == null && quietSkips(quiet, ApprovalLook.kind(tool), alwaysAsk)) {
            log(TAG, "Allowed $tool in the user's quiet window")
            return ApprovalAnswer.ALLOWED
        }
        staleTurnAnswer(tool, turn, chatTurns, TAG, log)?.let { return it }
        // ADR-0097: a card never opens in the middle of a series; the step is asked when it is called on its own.
        ctx[TaskCalls.Series]?.let {
            it.markNeedsCard()
            log(TAG, "Series stopped before $tool: it needs a card of its own")
            return ApprovalAnswer.refused(Refusal.OWN_CALL)
        }
        val p =
            Pending(
                id = ids.incrementAndGet(),
                tool = tool,
                title = title,
                detail = detail,
                answer = CompletableDeferred(),
                generation = turn?.generation,
                session = turn?.session,
                scope = ctx[TaskCalls.ApprovalScope],
                options = cardOptions(ctx, alwaysAsk, miniApp, tool),
                turnKey = GrantLadder.turnKeyOf(ctx),
                rateLimitedGrantId =
                    (trial.explicit as? GrantAnswer.RateLimited)?.record?.id
                        ?: (trial.task as? GrantAnswer.RateLimited)?.record?.id,
                outward = ctx[TaskCalls.Outward] != null,
                mustAsk = alwaysAsk,
                miniApp = miniApp,
                patient = ctx[TaskCalls.Patient] != null,
                yesesBefore = habits.yeses(ApprovalHabits.keyOf(ctx[TaskCalls.ApprovalScope])),
            )
        return awaitCard(p)
    }

    /** Scoped-grant trial for the TRY steps: the answering record (if any) decides, explicit before task. */
    private fun tryGrants(
        step: GrantLadder.Step,
        scope: TaskCalls.ApprovalScope?,
        turnKey: String?,
        turn: TaskCalls.ChatTurn?,
        tool: String,
    ): GrantTrial {
        val explicit = scope?.let { grants.answerExplicit(it) } ?: GrantAnswer.NoMatch
        val task =
            if (scope != null && step == GrantLadder.Step.TRY_EXPLICIT_THEN_TASK) {
                grants.answerTask(scope, turnKey)
            } else {
                GrantAnswer.NoMatch
            }
        val answered = (explicit as? GrantAnswer.Answered) ?: (task as? GrantAnswer.Answered)
        val staleTurn =
            answered != null && turn != null && !chatTurns.isCurrent(turn.session, turn.generation)
        if (answered != null && !staleTurn) {
            grants.use(answered.record.id)
            log(TAG, "Grant-answered $tool via ${answered.record.span.name} grant")
        }
        if (staleTurn) log(TAG, "Approval for $tool denied: its chat turn was stopped")
        val outcome =
            when {
                answered == null -> null
                staleTurn -> ApprovalAnswer.refused(Refusal.TURN_ENDED)
                else -> ApprovalAnswer.ALLOWED
            }
        return GrantTrial(outcome, explicit, task)
    }

    /** Shows the card, waits for the user (or the timeout) and settles the outcome. */
    private suspend fun awaitCard(p: Pending): ApprovalAnswer {
        // The agent's next card explains itself; the screen-changed notice gives way to it.
        _notice.value = null
        _pending.update { it + p }
        notify(p)
        log(TAG, "Approval #${p.id} requested by ${p.tool}")
        val shown = canShowCard(manager, CHANNEL)
        val answered =
            try {
                if (p.patient) p.answer.await() else withTimeoutOrNull(timeoutMs) { p.answer.await() }
            } finally {
                _pending.update { list -> list.filterNot { it.id == p.id } }
                nonces.revoke(approvalKey(p.id))
                manager.cancel(p.id)
            }
        val answer = answerFor(answered, shown, answered == false && withdrawn.remove(p.id))
        // UX bulgusu 5: an unanswered card surfaces as an expiry.
        if (answered == null) _expired.value = Expired(p.id, p.tool, p.title, System.currentTimeMillis())
        // ADR-0064 §4.4: a grant created for this card must still be live now (revoked while the card was open
        // means the call does not run on it); the PolicyEngine re-checks task grants the same way.
        val createdId = createdGrants.remove(p.id)
        if (answer.allowed && createdId != null && !grants.isLive(createdId)) {
            log(TAG, "Approval #${p.id} refused: its grant was revoked while the card was open")
            return ApprovalAnswer.refused(Refusal.GRANT_REVOKED)
        }
        log(TAG, "Approval #${p.id} ${answer.refusal?.code ?: "allowed"}")
        // Only a card the user just answered yes on counts (auto, grant and quiet answers return before this).
        if (answer.allowed) currentCoroutineContext()[TaskCalls.CardApproved]?.markApproved()
        return answer
    }

    /** Grants created by a card's scope choice, by pending id; re-checked live before the call runs. */
    private val createdGrants = ConcurrentHashMap<Int, String>()

    /** Withdrawn by [expire]: answered false, but not by the user. */
    private val withdrawn = ConcurrentHashMap.newKeySet<Int>()

    /**
     * Stop or a new turn (audit C.11): cards of older chat turns are denied and their notifications
     * closed. With [session], only that chat's older cards are denied and only its turn grants dropped;
     * without it, the legacy global expiry applies. A card stamped without a session still expires
     * under the chat its generation was allocated to.
     */
    fun expire(
        current: Long,
        session: String? = null,
    ) {
        val staleCards =
            if (session == null) {
                grants.dropStaleTurnGrants(current)
                stale(_pending.value, current)
            } else {
                grants.dropStaleTurnGrants(currentGeneration = current, sessionId = session)
                _pending.value.filter { p ->
                    p.generation != null && p.generation < current &&
                        (p.session ?: p.generation?.let(chatTurns::sessionFor)) == session
                }
            }
        for (p in staleCards) {
            log(TAG, "Approval #${p.id} expired: its chat turn ended")
            withdrawn += p.id
            p.answer.complete(false)
        }
    }

    fun resolve(
        id: Int,
        allow: Boolean,
        /** "Bu sohbette 10 dk tekrar sorma" was ticked (message and screen only). */
        quietAfter: Boolean = false,
        /** The user passed the fingerprint (or PIN) sheet; money and lock are allowed only then. */
        verified: Boolean = false,
        /** ADR-0064: the scope chip the user picked; ONCE (or an unoffered span) creates no grant. */
        grantSpan: GrantSpan = GrantSpan.ONCE,
    ) {
        val p = _pending.value.firstOrNull { it.id == id } ?: return
        if (!accepts(ApprovalLook.kind(p.tool), allow, verified)) {
            log(TAG, "Approval ignored: needs the fingerprint sheet")
            return
        }
        if (allow && quietAfter && ApprovalLook.quietable(ApprovalLook.kind(p.tool))) quiet.start()
        habits.answered(ApprovalHabits.keyOf(p.scope), allow)
        if (allow) applyGrantChoice(grants, grantsStore.miniGrants, createdGrants, p, grantSpan)
        p.answer.complete(allow)
    }

    private fun notify(p: Pending) {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(channelNameRes), NotificationManager.IMPORTANCE_HIGH),
        )

        val nonce = nonces.issue(approvalKey(p.id))

        fun action(allow: Boolean) =
            PendingIntent.getBroadcast(
                context,
                p.id * 2 + if (allow) 1 else 0,
                // The identifier makes this request's PendingIntent its own: ids restart at 101 after a process restart, and an
                // equal intent would let the system update an old notification's button with the new id and nonce.
                Intent(context, ApprovalReceiver::class.java).setIdentifier(nonce)
                    .putExtra(EXTRA_ID, p.id).putExtra(EXTRA_ALLOW, allow).putExtra(EXTRA_NONCE, nonce),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val n =
            NotificationCompat.Builder(context, CHANNEL).apply { if (!p.patient) setTimeoutAfter(timeoutMs) }
                .setSmallIcon(iconRes)
                .setContentTitle(p.miniApp?.let { "${it.name} · ${p.title}" } ?: p.title)
                .setContentText(p.detail)
                .setStyle(NotificationCompat.BigTextStyle().bigText(p.detail))
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setOngoing(true)
                .setContentIntent(
                    PendingIntent.getActivity(
                        context,
                        p.id,
                        // By class name: not on :policy's classpath (G2/A1); class injected at startup.
                        // UX bulgusu 4: the body tap opens the chat (where the card lives), carrying the pending
                        // id so a stale tap (answered, or a dead process) can say so instead of reopening nothing.
                        Intent().setClassName(context.packageName, mainActivityClassName)
                            .putExtra(EXTRA_TAB, TAB_CHAT)
                            .putExtra(EXTRA_APPROVAL_ID, p.id)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                        PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
                .also { b ->
                    // Money and lock need the fingerprint sheet in the app: the shade offers only Deny and opens Clavent.
                    if (!ApprovalLook.needsBiometric(ApprovalLook.kind(p.tool))) {
                        b.addAction(0, context.getString(allowRes), action(true))
                    }
                }
                .addAction(0, context.getString(denyRes), action(false))
                .build()
        manager.notify(p.id, n)
    }

    companion object {
        /**
         * FQCN of the host app's main activity, set once at startup: the activity class is not on
         * :policy's compile classpath (G2/A1). The intent package is the context's real applicationId.
         */
        @Volatile var mainActivityClassName: String = "dev.clavent.MainActivity"

        /** Deny always counts; money and lock are allowed only with [verified] (fingerprint or PIN sheet). */
        fun accepts(
            kind: ApprovalKind,
            allow: Boolean,
            verified: Boolean,
        ): Boolean = !allow || verified || !ApprovalLook.needsBiometric(kind)

        /**
         * Pending cards asked under a chat turn older than [current]. With [session], only that chat's
         * cards count; other chats keep theirs.
         */
        fun stale(
            pending: List<Pending>,
            current: Long,
            session: String? = null,
        ): List<Pending> =
            pending.filter { p ->
                p.generation != null && p.generation < current && (session == null || p.session == session)
            }

        fun approvalKey(id: Int) = "approval:$id"

        const val NOTICE_MS = 20_000L

        fun noticeVisible(
            n: Notice?,
            now: Long,
        ): Boolean = n != null && now - n.at < NOTICE_MS

        fun cleared(
            n: Notice?,
            id: Int,
        ): Notice? = n?.takeUnless { it.id == id }

        /**
         * An outward card auto mode may not approve: an APPROVE that came only from auto becomes ASK.
         * Full approval keeps its APPROVE, and a task grant keeps deciding as before.
         */
        fun outwardVerdict(
            verdict: TaskCalls.Verdict,
            outward: Boolean,
            fullActive: Boolean,
            hasGrant: Boolean,
        ): TaskCalls.Verdict {
            val autoApproved = outward && !fullActive && !hasGrant
            return if (autoApproved && verdict == TaskCalls.Verdict.APPROVE) TaskCalls.Verdict.ASK else verdict
        }

        /** The quiet window answers this card; a card that must always ask (ADR-0042) still asks. */
        fun quietSkips(
            quiet: ApprovalQuiet,
            kind: ApprovalKind,
            alwaysAsk: Boolean,
        ): Boolean = !alwaysAsk && quiet.covers(kind)

        /** AlwaysAsk yields to a task grant; UserOnly does not (ADR-0042). */
        fun mustAsk(
            userOnly: Boolean,
            alwaysAsk: Boolean,
            hasGrant: Boolean,
        ): Boolean = userOnly || (alwaysAsk && !hasGrant)

        /** True once for the nonce [id]'s notification was posted with (D.14). */
        fun mayAnswer(
            nonces: ActionNonce,
            id: Int,
            nonce: String?,
        ): Boolean = nonces.consume(approvalKey(id), nonce)

        /** A tap on the notification (D.14): answers only with the nonce that notification was posted with, once. */
        fun resolveFromNotification(
            center: ApprovalCenter,
            id: Int,
            allow: Boolean,
            nonce: String?,
        ) {
            val p = center._pending.value.firstOrNull { it.id == id }
            // Money and lock are never allowed from the shade (fingerprint sheet only); Deny still works.
            if (p != null && !accepts(ApprovalLook.kind(p.tool), allow, verified = false)) {
                center.log(TAG, "Approval tap ignored: needs the fingerprint sheet")
                return
            }
            if (mayAnswer(center.nonces, id, nonce)) {
                center.resolve(id, allow)
            } else {
                center.log(TAG, "Approval tap ignored: stale notification")
                // UX bulgusu 4: after process death the nonce map is empty, so every old button is stale — cancel the
                // notification instead of leaving it silently dead in the shade, and tell the chat (when the card is
                // gone entirely) that this approval no longer exists.
                center.manager.cancel(id)
                if (p == null) center._stale.value = Stale(id, System.currentTimeMillis())
            }
        }

        private const val TAG = "approval"

        /** The approval notification channel id (read by the app's stale-notification sweep, UX bulgusu 4). */
        const val CHANNEL = "approvals"
        const val TIMEOUT_MS = 60_000L

        /** Mirrors `MainActivity.EXTRA_TAB` (the app component is not on :policy's classpath, G2/A1). */
        const val EXTRA_TAB = "tab"

        /** Mirrors `MainActivity.EXTRA_APPROVAL_ID`: the pending id the tapped notification was posted for. */
        const val EXTRA_APPROVAL_ID = "approval_id"

        /** The `EXTRA_TAB` value that opens the chat screen, where the approval card lives. */
        const val TAB_CHAT = "CHAT"
        const val EXTRA_ID = "id"
        const val EXTRA_ALLOW = "allow"
        const val EXTRA_FULL_OFF = "fullOff"
        const val EXTRA_NONCE = "nonce"

        /** The working notification's actions (D.14), checked against the nonce of its latest post. */
        const val EXTRA_WORKING = "working"
        const val WORKING_KEY = "working"
        const val WORKING_PAUSE = "pause"
        const val WORKING_RESUME = "resume"
        const val WORKING_STOP = "stop"
    }
}

/** What a scoped-grant trial decided: a final [outcome] for [ApprovalCenter.ask], or the raw answers. */
private data class GrantTrial(
    val outcome: ApprovalAnswer?,
    val explicit: GrantAnswer,
    val task: GrantAnswer,
)

/** The two ladder steps that settle a call before any card or grant is read (ADR-0064 §5 rungs 6-7). */
private fun earlyAnswer(
    step: GrantLadder.Step,
    tool: String,
    title: String,
    tag: String,
    log: (String, String) -> Unit,
): ApprovalAnswer? =
    when (step) {
        GrantLadder.Step.ALLOW -> {
            log(tag, "Auto-approved $tool: $title")
            ApprovalAnswer.ALLOWED
        }
        GrantLadder.Step.DENY -> {
            log(tag, "Task call $tool denied: not on the task's allow-list")
            ApprovalAnswer.refused(Refusal.TASK_ALLOW_LIST)
        }
        else -> null
    }

/** Maps a settled card wait to its answer; [withdrawnHit] says [ApprovalCenter.expire] withdrew it. */
private fun answerFor(
    answered: Boolean?,
    shown: Boolean,
    withdrawnHit: Boolean,
): ApprovalAnswer =
    when {
        answered == true -> ApprovalAnswer.ALLOWED
        answered == false && withdrawnHit -> ApprovalAnswer.refused(Refusal.TURN_ENDED)
        answered == false -> ApprovalAnswer.refused(Refusal.USER_DENIED)
        shown -> ApprovalAnswer.refused(Refusal.NOT_ANSWERED)
        else -> ApprovalAnswer.refused(Refusal.UNSEEN)
    }

/** The card can reach the user: Clavent is on screen, or its approval notifications are allowed. */
private fun canShowCard(
    manager: NotificationManager,
    channel: String,
): Boolean {
    val me =
        ActivityManager.RunningAppProcessInfo()
            .also { ActivityManager.getMyMemoryState(it) }
    val foreground = me.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    val channelOk = manager.getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE
    return foreground || (manager.areNotificationsEnabled() && channelOk)
}

/** Creates (or refreshes) the grant the user picked on the card and resets a rate-limit counter. */
private fun applyGrantChoice(
    grants: ApprovalGrants,
    miniGrants: MiniAppGrants,
    createdGrants: MutableMap<Int, String>,
    p: ApprovalCenter.Pending,
    grantSpan: GrantSpan,
) {
    p.rateLimitedGrantId?.let { grants.resetSends(it) }
    when {
        grantSpan == GrantSpan.ONCE -> Unit
        // Stitch 38: "always" on a mini-app card remembers only this app's tool in the mini-app book —
        // never a chat scoped grant — and eligibility is re-checked here, so no caller can remember money.
        p.miniApp != null -> {
            if (grantSpan == GrantSpan.ALWAYS && MiniAppGrants.eligible(p.tool)) {
                miniGrants.remember(p.miniApp.id, p.tool)
            }
        }
        grantSpan !in p.options -> Unit
        p.scope == null -> Unit
        else -> createdGrants[p.id] = grants.create(p.scope, grantSpan, p.turnKey, p.title).id
    }
}

/**
 * Stitch 38: a mini-app call is answered only by that app's remembered tools — never by a chat scoped
 * grant, never by the quiet window, and never while the card must ask (AlwaysAsk/UserOnly). Hardline,
 * AppAccess OFF and the money card already ran in PolicyEngine before this point.
 */
private fun miniAppAnswers(
    miniApp: TaskCalls.MiniApp?,
    alwaysAsk: Boolean,
    userOnly: Boolean,
    tool: String,
    grants: MiniAppGrants,
): Boolean {
    val remembered = miniApp != null && MiniAppGrants.eligible(tool) && grants.allows(miniApp?.id.orEmpty(), tool)
    return remembered && !alwaysAsk && !userOnly
}

/** The stopped-turn refusal settled before any card; null while the asking turn still runs. */
private fun staleTurnAnswer(
    tool: String,
    turn: TaskCalls.ChatTurn?,
    chatTurns: ChatTurns,
    tag: String,
    log: (String, String) -> Unit,
): ApprovalAnswer? {
    val stale = turn != null && !chatTurns.isCurrent(turn.session, turn.generation)
    if (stale) log(tag, "Approval for $tool denied: its chat turn was stopped")
    return if (stale) ApprovalAnswer.refused(Refusal.TURN_ENDED) else null
}

/** A mini-app card offers "always" only for a rememberable tool; every other such card stays once-only. */
private fun cardOptions(
    ctx: CoroutineContext,
    alwaysAsk: Boolean,
    miniApp: TaskCalls.MiniApp?,
    tool: String,
): List<GrantSpan> =
    if (miniApp != null && !alwaysAsk && MiniAppGrants.eligible(tool)) {
        listOf(GrantSpan.ONCE, GrantSpan.ALWAYS)
    } else {
        GrantLadder.options(ctx[TaskCalls.ApprovalScope], alwaysAsk || miniApp != null, GrantLadder.turnKeyOf(ctx))
    }

/** Not exported: only our own PendingIntents (i.e. the user tapping the notification) can answer. */
class ApprovalReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        // G2/A1: the app registers itself as the ApprovalHost at startup; without one there is
        // nothing safe to answer through, so the tap is dropped.
        val host = ApprovalHosts.current ?: return
        intent.getStringExtra(ApprovalCenter.EXTRA_WORKING)?.let { name ->
            if (!ActionNonce.shared.check(ApprovalCenter.WORKING_KEY, intent.getStringExtra(ApprovalCenter.EXTRA_NONCE))) {
                host.log("approval", "Working action ignored: stale notification")
                return
            }
            when (name) {
                ApprovalCenter.WORKING_PAUSE -> PauseGate.shared.pause()
                ApprovalCenter.WORKING_RESUME -> PauseGate.shared.resume()
                ApprovalCenter.WORKING_STOP -> host.stopEverything()
            }
            return
        }
        if (intent.getBooleanExtra(ApprovalCenter.EXTRA_FULL_OFF, false)) {
            host.approvals.setFull(false)
            return
        }
        ApprovalCenter.resolveFromNotification(
            host.approvals,
            intent.getIntExtra(ApprovalCenter.EXTRA_ID, -1),
            intent.getBooleanExtra(ApprovalCenter.EXTRA_ALLOW, false),
            intent.getStringExtra(ApprovalCenter.EXTRA_NONCE),
        )
    }
}

/** The approval card countdown (UX bulgusu 5): what is left of [ApprovalCenter.TIMEOUT_MS] since a card was shown. */
object ApprovalCountdown {
    /** Milliseconds left on a card shown at [startedAt], clamped to `[0, timeoutMs]`. */
    fun remainingMs(
        startedAt: Long,
        now: Long,
        timeoutMs: Long = ApprovalCenter.TIMEOUT_MS,
    ): Long = (timeoutMs - (now - startedAt)).coerceIn(0L, timeoutMs)

    /** [remainingMs] as a fraction of the timeout, for the card's countdown bar. */
    fun remainingFraction(
        startedAt: Long,
        now: Long,
        timeoutMs: Long = ApprovalCenter.TIMEOUT_MS,
    ): Float = if (timeoutMs <= 0L) 0f else remainingMs(startedAt, now, timeoutMs).toFloat() / timeoutMs
}
