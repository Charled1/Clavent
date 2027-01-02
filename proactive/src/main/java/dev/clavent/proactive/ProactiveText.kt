package dev.clavent.proactive

import dev.clavent.budget.Money

/** Card and notification wording from string resources; [res] resolves an id with its arguments (Context.getString). */
class ProactiveText(private val res: (Int, List<Any>) -> String) {
    private fun s(
        id: Int,
        vararg args: Any,
    ) = res(id, args.toList())

    private fun n(
        c: Candidate,
        i: Int,
    ) = c.numbers.getOrNull(i).orEmpty()

    private fun money(
        c: Candidate,
        i: Int,
    ) = c.amounts.getOrNull(i)?.let(Money::full).orEmpty()

    fun title(c: Candidate): String =
        when (c.kind) {
            Kinds.FOLLOW_UP -> s(R.string.follow_up_title, c.pkg.orEmpty())
            Kinds.UNREAD -> s(R.string.proactive_title_unread, c.subject.orEmpty(), n(c, 0))
            Kinds.MISSED_CALL -> s(R.string.proactive_title_missed_call, n(c, 0))
            Kinds.CAMPAIGN -> s(R.string.proactive_title_campaign, c.subject.orEmpty())
            Kinds.BILL -> s(R.string.proactive_title_bill, c.subject.orEmpty())
            Kinds.MONTH_SAVING -> s(R.string.proactive_title_month_saving, money(c, 0))
            Kinds.REAL_BALANCE -> s(R.string.proactive_title_real_balance, n(c, 0))
            else -> c.subject.orEmpty()
        }

    /** The card's detail line: may name people and amounts, so it only ever shows inside the app. */
    fun body(c: Candidate): String =
        when (c.kind) {
            Kinds.FOLLOW_UP -> s(R.string.follow_up_body, c.pkg.orEmpty())
            Kinds.UNREAD -> s(R.string.proactive_body_unread, n(c, 1))
            Kinds.MISSED_CALL -> s(R.string.proactive_body_missed_call, c.subject.orEmpty())
            Kinds.CAMPAIGN, Kinds.BILL -> c.excerpt.orEmpty()
            Kinds.MONTH_SAVING -> s(R.string.proactive_body_month_saving, money(c, 1))
            Kinds.REAL_BALANCE -> s(R.string.proactive_body_real_balance, n(c, 1))
            else -> ""
        }

    /** What "Open in chat" sends. */
    fun prompt(c: Candidate): String? =
        when (c.kind) {
            Kinds.FOLLOW_UP -> s(R.string.follow_up_prompt, c.pkg.orEmpty())
            Kinds.UNREAD -> s(R.string.proactive_prompt_unread, c.subject.orEmpty())
            Kinds.MISSED_CALL -> s(R.string.proactive_prompt_missed_call)
            Kinds.CAMPAIGN -> s(R.string.proactive_prompt_campaign, c.excerpt.orEmpty())
            Kinds.BILL -> s(R.string.proactive_prompt_bill, c.excerpt ?: c.subject.orEmpty())
            Kinds.MONTH_SAVING -> s(R.string.proactive_prompt_month_saving)
            Kinds.REAL_BALANCE -> s(R.string.proactive_prompt_real_balance)
            else -> null
        }

    fun taskPrompt(summary: String): String = s(R.string.proactive_prompt_task, summary)

    /** The lock-screen-safe line: the kind only, never a name, an amount or message text. */
    fun notificationLine(kind: String): String =
        s(
            when (kind) {
                Kinds.UNREAD -> R.string.proactive_notify_unread
                Kinds.MISSED_CALL -> R.string.proactive_notify_missed_call
                Kinds.CAMPAIGN -> R.string.proactive_notify_campaign
                Kinds.BILL -> R.string.proactive_notify_bill
                Kinds.MONTH_SAVING -> R.string.proactive_notify_month_saving
                Kinds.REAL_BALANCE -> R.string.proactive_notify_real_balance
                else -> R.string.proactive_notify_task
            },
        )
}
