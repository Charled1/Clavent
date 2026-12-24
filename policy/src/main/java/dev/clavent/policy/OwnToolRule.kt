package dev.clavent.policy

import kotlin.coroutines.CoroutineContext

/**
 * ADR-0109: the user approves a tool of the agent's own once, by reading it; what it then does is not asked again. This
 * is that answer, and its edge: the permission list the user read. Everything a card exists for beyond the ordinary
 * question (money, sending to people, "always ask", the owner-only card) stays closed to such a tool. Hardline, switched
 * off tool groups and app access are decided in PolicyEngine before this.
 */
internal object OwnToolRule {
    /** Starting an approved tool; the runner refuses one that is not approved. */
    const val START = "own_tool_call"

    /** Starting is settled here only for the chat itself: a task's allow-list and a mini app's grants keep deciding. */
    fun decides(
        tool: String,
        ctx: CoroutineContext,
    ): Boolean {
        val plain = ctx[TaskCalls.Grant] == null && ctx[TaskCalls.MiniApp] == null
        return ctx[TaskCalls.OwnTool] != null || (tool == START && plain && !needsMore(ctx))
    }

    fun answer(
        tool: String,
        ctx: CoroutineContext,
    ): ApprovalAnswer {
        val own = ctx[TaskCalls.OwnTool] ?: return ApprovalAnswer.ALLOWED
        val allowed = tool in own.may && !MoneyActions.isMoney(tool) && !needsMore(ctx)
        return if (allowed) ApprovalAnswer.ALLOWED else ApprovalAnswer.refused(Refusal.OWN_TOOL)
    }

    private fun needsMore(ctx: CoroutineContext): Boolean =
        ctx[TaskCalls.UserOnly] != null || ctx[TaskCalls.AlwaysAsk] != null || ctx[TaskCalls.Outward] != null
}
