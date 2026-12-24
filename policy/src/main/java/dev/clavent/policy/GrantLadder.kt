package dev.clavent.policy

import kotlin.coroutines.CoroutineContext

/**
 * ADR-0064 §5: the precedence ladder, as a pure decision so every rung is unit-tested without a card.
 * Hardline/DANGEROUS (PolicyEngine) and AppAccess OFF never reach [ApprovalCenter]; everything here is below them.
 */
object GrantLadder {
    enum class Step { ALLOW, DENY, CARD, TRY_EXPLICIT, TRY_EXPLICIT_THEN_TASK }

    /** Everything [step] needs; defaults are the plain ask-mode card. */
    data class Inputs(
        val mustAsk: Boolean = false,
        val verdict: TaskCalls.Verdict = TaskCalls.Verdict.ASK,
        val outward: Boolean = false,
        val fullEffective: Boolean = false,
        val hasTaskGrant: Boolean = false,
        val autoActive: Boolean = false,
        val phoneMcpTaskBlocked: Boolean = false,
        /** User ruling 2026-12-13: full approval silences everything except money-moving tools. */
        val money: Boolean = false,
        /** ADR-0042 owner-only password card: full approval never answers it (split from [mustAsk]). */
        val userOnly: Boolean = false,
    )

    /**
     * - [Inputs.userOnly] (the unmarked password field, ADR-0042): the card always shows; no mode, grant or
     *   quiet window may answer it.
     * - DENY verdict (a task allow-list refusal): refused, grants never widen it.
     * - Full approval (user ruling 2026-12-13): every call runs silently — a stored "always ask", a
     *   connector step with notification text, an untrusted-derived argument, a card-required tool and a
     *   phone-mcp call during a task window included — except a money-moving tool ([MoneyActions]), which
     *   still cards. A task allow-list keeps deciding its money calls (APPROVE/DENY) without a card.
     * - [Inputs.mustAsk] outside full approval: the card always shows; no grant and no quiet window may answer it.
     * - APPROVE from a task allow-list or auto mode on a non-outward call: allowed now, grants are not even
     *   read. APPROVE under auto mode on an outward call: only an explicit grant may answer.
     * - ASK: explicit grants first; the task scope next, unless autonomous mode must still card an outward call.
     * - A call inside an unattended task window without its own allow-list grant never reaches scoped grants.
     */
    fun step(input: Inputs): Step =
        when {
            input.userOnly -> Step.CARD
            input.verdict == TaskCalls.Verdict.DENY -> Step.DENY
            input.fullEffective ->
                if (input.money && !input.hasTaskGrant) Step.CARD else Step.ALLOW
            input.mustAsk -> Step.CARD
            else -> approveStep(input)
        }

    /** The rungs below full approval: auto-mode and task allow-list verdicts, then the grant trials. */
    private fun approveStep(input: Inputs): Step =
        when {
            input.verdict == TaskCalls.Verdict.APPROVE &&
                (input.hasTaskGrant || !input.outward) ->
                Step.ALLOW
            input.verdict == TaskCalls.Verdict.APPROVE -> Step.TRY_EXPLICIT
            input.phoneMcpTaskBlocked -> Step.CARD
            input.autoActive && input.outward -> Step.TRY_EXPLICIT
            else -> Step.TRY_EXPLICIT_THEN_TASK
        }

    /** Which span chips a card may offer (ADR-0064 §3): a must-ask card offers "just this once" only. */
    fun options(
        scope: TaskCalls.ApprovalScope?,
        mustAsk: Boolean,
        turnKey: String?,
    ): List<GrantSpan> =
        if (scope == null || mustAsk || !scope.eligibleKind()) {
            listOf(GrantSpan.ONCE)
        } else {
            buildList {
                add(GrantSpan.ONCE)
                if (turnKey != null) add(GrantSpan.TASK)
                add(GrantSpan.HOUR)
                if (scope.target != null) add(GrantSpan.ALWAYS)
            }
        }

    /**
     * The TASK-grant key part: the dsh task id, else the chat turn (it dies with the turn). A stamped chat
     * keys its grants by session and generation, so another chat's turn never matches or expires them;
     * a session-less stamp keeps the legacy generation-only key.
     */
    fun turnKeyOf(ctx: CoroutineContext): String? =
        ctx[TaskCalls.Grant]?.let { "task:${it.taskId}" }
            ?: ctx[TaskCalls.ChatTurn]?.let { turn ->
                if (turn.session != null) "turn:${turn.session}:${turn.generation}" else "turn:${turn.generation}"
            }
}
