package dev.clavent.decision

import dev.clavent.navpaths.NavPath
import dev.clavent.tools.screen.ScreenDecider
import dev.clavent.tools.screen.ScreenRender
import dev.clavent.tools.screen.UiNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.util.concurrent.atomic.AtomicInteger

/**
 * The one place the app asks the decision model (ADR-0037). Every call re-reads [config], stays out of sensitive
 * apps, and gives up after [timeoutMs]: no answer always means today's behaviour, never "no".
 */
class DecisionHub(
    private val config: () -> DecisionConfig,
    private val decider: () -> Decider?,
    private val timeoutMs: Long = 1500,
    private val appLabel: (String?) -> String? = { null },
    /** What the Decision model page shows (user 2026-11-29: is it really working?). */
    val stats: DecisionStats = DecisionStats(),
    /** Called once after [UNREACHABLE_AFTER] requests in a row got no answer (4c): the app turns the model off. */
    private val onUnreachable: (String) -> Unit = {},
) : ScreenDecider {
    private val misses = AtomicInteger(0)

    private fun missed(reason: String) {
        if (misses.incrementAndGet() >= UNREACHABLE_AFTER) {
            misses.set(0)
            onUnreachable(reason)
        }
    }

    private val _lastTurn = MutableStateFlow<TurnNote?>(null)

    /** What the model made of the last message sent (design plan Faz 2: the chip under it). Message text stays on the phone. */
    val lastTurn: StateFlow<TurnNote?> = _lastTurn

    /** The user's request of the running turn (set by the chat / task runner). */
    @Volatile override var request: String? = null

    override suspend fun screen(
        pkg: String?,
        nodes: List<UiNode>,
        goal: String?,
        afterAction: Boolean,
    ): ScreenVerdict? {
        val c = config()
        val filter = c.on(Decision.FILTER) && nodes.size > DecisionRules.FILTER_MIN_NODES
        val state = c.on(Decision.SCREEN_STATE) && afterAction
        if (!filter && !state) return null
        if (DecisionRules.sensitive(pkg, appLabel(pkg))) return null
        val codeLoading = state && DecisionRules.codeSaysLoading(nodes)
        val askState = state && !codeLoading
        val asked = if (filter) nodes.indices.filter { nodes[it].isInteresting() }.take(DecisionRules.MAX_FILTER_QUESTIONS) else emptyList()
        if (asked.isEmpty() && !askState) return if (codeLoading) ScreenVerdict(emptySet(), ScreenFlags(true, false, false, false)) else null
        val d = decider() ?: return null
        val questions = asked.map { DecisionQuestions.filter(it, "elements.${key(it)}") } + if (askState) DecisionQuestions.screenState else emptyList()
        val body =
            buildJsonObject {
                request?.let { put("request", it) }
                goal?.takeIf(String::isNotBlank)?.let { put("goal", it) }
                put("app", appLabel(pkg) ?: pkg.orEmpty())
                putJsonObject("elements") { nodes.forEachIndexed { i, n -> if (n.isInteresting()) put(key(i), line(n)) } }
            }
        val answers = ask(DecisionStats.Kind.SCREEN, d, body, questions) ?: return null
        val relevance = asked.mapNotNull { i -> (answers["${DecisionQuestions.FILTER_PREFIX}$i"] as? NoulAnswer)?.let { i to it.p } }.toMap()
        val flags =
            when {
                codeLoading -> ScreenFlags(true, false, false, false)
                askState -> DecisionRules.flags(answers)
                else -> null
            }
        return ScreenVerdict(DecisionRules.hidden(nodes, relevance), flags)
    }

    /** The second screen's chain may settle a doubt inside a series of steps. */
    fun chainOn(): Boolean = config().on(Decision.CHAIN)

    /** Index into [nodes] of the clickable element [description] names, or null when the model is not sure. */
    override suspend fun describedTarget(
        pkg: String?,
        nodes: List<UiNode>,
        description: String,
    ): Int? {
        if (!config().on(Decision.DESCRIBED_TAP) || DecisionRules.sensitive(pkg, appLabel(pkg))) return null
        val candidates = nodes.indices.filter { nodes[it].clickable && nodes[it].enabled }.take(DecisionRules.MAX_TAP_CANDIDATES)
        if (candidates.isEmpty()) return null
        val d = decider() ?: return null
        val body =
            buildJsonObject {
                put("description", description)
                put("app", appLabel(pkg) ?: pkg.orEmpty())
                putJsonObject("candidates") { candidates.forEach { put(key(it), line(nodes[it])) } }
            }
        val answers = ask(DecisionStats.Kind.TAP, d, body, DecisionQuestions.tap(candidates.map(::key))) ?: return null
        val picked =
            DecisionRules.pickTarget(
                (answers[DecisionQuestions.TAP_ANY] as? NoulAnswer)?.p,
                (answers[DecisionQuestions.TAP_CHOICE] as? ChoiceAnswer)?.probs,
            ) ?: return null
        return candidates.firstOrNull { key(it) == picked }
    }

    /**
     * Proactive cards (İş 6, spec 2026-11-28-proactive-design §5.4): the caller's questions about one candidate. Null when
     * the model is off, unset, slow, or [pkg] is a finance or password app (its content never leaves the phone).
     */
    suspend fun proactive(
        pkg: String?,
        state: JsonObject,
        questions: List<Question>,
    ): Map<String, Answer>? {
        if (!config().enabled || DecisionRules.sensitive(pkg, appLabel(pkg))) return null
        val d = decider() ?: return null
        return ask(DecisionStats.Kind.PROACTIVE, d, state, questions)
    }

    /** True only when the model is sure [message] is plain conversation (D4). */
    suspend fun chatOnly(
        message: String,
        previousReply: String?,
    ): Boolean = beforeTurn(message, previousReply, emptyList()).chatOnly

    /**
     * D4 and D5 in one request: is [message] plain conversation, and does one of [routes] open the screen it needs?
     * Sensitive apps' routes are never offered. A picked route is never chat-only. No answer = today's behaviour.
     */
    suspend fun beforeTurn(
        message: String,
        previousReply: String?,
        routes: List<NavPath>,
        /** The previous turn used tools: never chat-only (A2). */
        midTask: Boolean = false,
    ): TurnDecision {
        _lastTurn.value = null
        val c = config()
        val offered =
            if (c.on(Decision.ROUTES)) {
                routes.filterNot { DecisionRules.sensitive(it.pkg, appLabel(it.pkg)) }.take(DecisionRules.MAX_ROUTE_CANDIDATES)
            } else {
                emptyList()
            }
        val questions =
            buildList {
                // Skip a classifier call when even a zero action probability must keep tools enabled.
                if (c.on(Decision.INTENT) && !midTask && DecisionRules.chatOnly(0.0, message, previousReply)) {
                    add(DecisionQuestions.intent)
                }
                if (offered.isNotEmpty()) addAll(DecisionQuestions.routes(offered.map(::routeKey)))
            }
        if (questions.isEmpty()) return TurnDecision(false, null)
        val d = decider() ?: return TurnDecision(false, null)
        val body =
            buildJsonObject {
                put("message", message.take(MAX_MESSAGE))
                previousReply?.takeIf(String::isNotBlank)?.let { put("previous_reply_end", it.takeLast(MAX_REPLY)) }
                if (offered.isNotEmpty()) putJsonObject("routes") { offered.forEach { put(routeKey(it), routeLine(it)) } }
            }
        val started = System.currentTimeMillis()
        val answers = ask(DecisionStats.Kind.TURN, d, body, questions) ?: return TurnDecision(false, null)
        val picked =
            DecisionRules.pickRoute(
                (answers[DecisionQuestions.ROUTE_ANY] as? NoulAnswer)?.p,
                (answers[DecisionQuestions.ROUTE] as? ChoiceAnswer)?.probs,
            )?.let { k -> offered.firstOrNull { routeKey(it) == k } }
        val pAction = (answers[DecisionQuestions.INTENT] as? NoulAnswer)?.p
        val chat = picked == null && !midTask && DecisionRules.chatOnly(pAction, message, previousReply)
        _lastTurn.value =
            TurnNote(
                message,
                pAction,
                chat,
                picked?.let { (listOf(appLabel(it.pkg) ?: it.pkg.orEmpty()) + it.labels()).joinToString(" › ") },
                System.currentTimeMillis() - started,
            )
        return TurnDecision(chat, picked)
    }

    private fun routeKey(p: NavPath) = "r${p.id}"

    private fun routeLine(p: NavPath): String {
        val steps = p.labels().joinToString(" › ") + if (p.endsInTyping) " › (typing)" else ""
        return "${appLabel(p.pkg) ?: p.pkg}: ${p.request} — $steps"
    }

    /**
     * The Decision model page's "Try": the probability that [message] is a phone job (not plain conversation), or null
     * when the model is off, not set up, slow or failing. One real request, counted like any other.
     */
    suspend fun probe(
        message: String,
        kind: DecisionStats.Kind = DecisionStats.Kind.PROBE,
    ): Double? {
        if (!config().enabled) return null
        val d = decider() ?: return null
        val body = buildJsonObject { put("message", message.take(MAX_MESSAGE)) }
        return (ask(kind, d, body, listOf(DecisionQuestions.intent))?.get(DecisionQuestions.INTENT) as? NoulAnswer)?.p
    }

    private suspend fun ask(
        kind: DecisionStats.Kind,
        d: Decider,
        state: JsonObject,
        questions: List<Question>,
    ): Map<String, Answer>? {
        // The call runs outside the caller: a blocking HTTP read ignores cancellation, so waiting for it to stop
        // would stretch the timeout. Awaiting is cancellable; the call ends on its own socket timeout.
        val started = System.currentTimeMillis()
        val call = calls.async { runCatching { d.ask(state, questions) } }
        val result =
            try {
                withTimeoutOrNull(timeoutMs) { call.await() }
            } finally {
                // Also cancel on user Stop. A blocking socket may still need its own deadline.
                call.cancel()
            }
        val ms = System.currentTimeMillis() - started
        if (result == null) {
            stats.record(kind, DecisionStats.Outcome.TIMEOUT, ms)
            missed("timeout after $timeoutMs ms")
            return null
        }
        stats.record(kind, if (result.isSuccess) DecisionStats.Outcome.ANSWERED else DecisionStats.Outcome.FAILED, ms)
        if (result.isSuccess) misses.set(0) else missed(result.exceptionOrNull()?.message?.take(120) ?: "error")
        return result.getOrNull()
    }

    private val calls = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun key(i: Int) = "e$i"

    private fun line(n: UiNode) = ScreenRender.line("", n).removePrefix("[] ")

    companion object {
        /** Requests in a row without an answer before the model is turned off. */
        const val UNREACHABLE_AFTER = 5
        private const val MAX_MESSAGE = 2000
        private const val MAX_REPLY = 600
    }
}

/** What the decision model said before a chat turn: plain conversation, and the saved route to replay first. */
data class TurnDecision(val chatOnly: Boolean, val route: NavPath?)

/** [route]: the saved route picked, as "App › step › step"; [pAction]: how sure it is a phone job. */
data class TurnNote(val message: String, val pAction: Double?, val chatOnly: Boolean, val route: String?, val ms: Long)
