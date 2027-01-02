package dev.clavent.budget.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.budget.Kind
import dev.clavent.budget.RecurringCatchUp
import dev.clavent.money.MoneyView
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** What leaves every month before a day is lived, and the ones worth a second look. */
@Composable
internal fun PaymentsPage(
    view: MoneyView,
    look: MoneyLook,
    act: MoneyActions,
    onBack: () -> Unit,
) {
    val own = view.recurring.filter { it.active && it.kind != Kind.INCOME }.sortedBy { it.day }
    val card = view.pool.dues.firstOrNull { it.guess }
    val month = own.sumOf { it.amount } + (card?.amount ?: 0)
    MoneyPage(stringResource(R.string.money_payments_title), onBack) {
        if (month == 0L) {
            MoneyHeadline(stringResource(R.string.money_payments_none))
            MoneyText(stringResource(R.string.money_payments_none_text))
        } else {
            val pay = view.lastPay?.takeIf { it > 0 }
            MoneyHeadline(
                if (pay == null) {
                    stringResource(R.string.money_payments_head, look.lira(month))
                } else {
                    stringResource(R.string.money_payments_share, (month * PERCENT / pay).toInt())
                },
            )
            MoneyText(stringResource(R.string.money_payments_sum, look.lira(month), look.lira(month * MONTHS)))
            PaymentLine(
                own.map { PaymentDot(it.day, it.amount, it.note.ifBlank { it.category }) } + listOfNotNull(card?.let { PaymentDot(it.day.dayOfMonth, it.amount, it.label) }),
                view.today.dayOfMonth,
            )
        }
        Worth(view, look, act)
        MoneySection(stringResource(R.string.money_payments_all)) {
            val ym = YearMonth.from(view.today)
            own.forEach { r ->
                val paid = r.lastPosted?.let { it >= ym } == true
                val next = RecurringCatchUp.next(r, view.today)
                MoneyLine(
                    r.note.ifBlank { r.category },
                    stringResource(R.string.money_payment_day, r.day) + " " +
                        if (next == null) {
                            stringResource(R.string.money_payment_over)
                        } else if (paid) {
                            stringResource(R.string.money_payment_paid)
                        } else {
                            stringResource(R.string.money_payment_next, look.day(next))
                        },
                    look.lira(r.amount),
                    onClick = act.editPayments,
                )
            }
            card?.let { MoneyLine(it.label, stringResource(R.string.money_due_guess, look.day(it.day)), look.lira(it.amount)) }
            CpButton(stringResource(R.string.money_payments_edit), act.editPayments, Modifier.padding(top = Space.lg), primary = false)
        }
    }
}

private const val MONTHS = 12
private const val PERCENT = 100

@Composable
private fun Worth(
    view: MoneyView,
    look: MoneyLook,
    act: MoneyActions,
) {
    val pass = stringResource(R.string.money_pass)
    view.raised.forEach { r ->
        MoneyAsk(
            stringResource(R.string.money_raised_title, r.name, look.lira(r.from), look.lira(r.to)),
            stringResource(R.string.money_raised_text, look.lira(r.yearly)),
            stringResource(R.string.money_raised_do),
            { act.raise(r) },
            pass,
            { act.refuse("raised:${r.recurringId}:${r.to}") },
        )
    }
    view.unused.forEach { u ->
        val prompt = stringResource(R.string.money_unused_prompt, u.name)
        MoneyAsk(
            stringResource(R.string.money_unused_title, u.name, ChronoUnit.DAYS.between(u.last, view.today).toInt()),
            stringResource(R.string.money_unused_text, look.lira(u.amount), look.lira(u.amount * MONTHS)),
            stringResource(R.string.money_unused_do),
            { act.ask(prompt) },
            pass,
            { act.refuse("unused:${u.name}:${YearMonth.from(view.today)}") },
        )
    }
    view.found.forEach { f ->
        MoneyAsk(
            stringResource(R.string.money_found_title, f.name),
            stringResource(R.string.money_found_text, f.times, f.day, look.lira(f.amount)),
            stringResource(R.string.money_found_do),
            { act.keep(f) },
            pass,
            { act.refuse("found:${f.name}") },
        )
    }
}
