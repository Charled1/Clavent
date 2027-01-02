package dev.clavent.money

import dev.clavent.assistant.SuggestionRules
import dev.clavent.budget.Cycle
import dev.clavent.budget.Dues
import dev.clavent.budget.Kind
import dev.clavent.budget.Money
import dev.clavent.country.Home
import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SchemaBuilder
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.roundToLong

/** The agent's hands on the budget's second half (ADR-0101); amounts are lira. */
fun moneyTools(
    book: MoneyBook,
    today: () -> LocalDate = LocalDate::now,
): List<PhoneTool> = listOf(OutlookTool(book, today), PlanTool(book, today), FundTool(book, today), InboxTool(book, today))

private val LIRA: Double get() = Money.one.toDouble()
private const val PERCENT = 100

private fun lira(v: Long) = Money.full(v)

private abstract class MoneyTool(
    protected val book: MoneyBook,
    private val clock: () -> LocalDate,
    name: String,
    risk: Risk,
    description: String,
    build: SchemaBuilder.() -> Unit,
) : SimpleTool(name, "budget", risk, description, build) {
    protected val today: LocalDate get() = clock()

    final override suspend fun run(args: Args): ToolResult = withContext(Dispatchers.IO) { answer(args) }

    protected abstract fun answer(args: Args): ToolResult

    protected fun Args.money(name: String): Long? =
        double(name)?.let { v ->
            if (v < 0 || v > MAX) throw ToolArgumentException("$name must be 0 or more, in lira")
            (v * LIRA).roundToLong()
        }

    protected fun Args.day(name: String): LocalDate? = str(name)?.let { runCatching { LocalDate.parse(it.trim()) }.getOrNull() ?: throw ToolArgumentException("$name must be a date like 2026-12-29") }

    protected fun Args.percent(name: String): Double? = double(name)?.also { if (it !in 0.0..MAX_PERCENT) throw ToolArgumentException("$name must be a percent from 0 to 1000") }

    protected fun Args.list(name: String): List<String> = str(name)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

    protected fun result(
        done: MoneyDone,
        text: () -> String,
    ): ToolResult =
        when (done) {
            is MoneyDone.No -> ToolResult("INVALID: ${done.why}.", Effect.FAILED)
            MoneyDone.Ok -> ToolResult(text(), Effect.CHANGED)
        }

    private companion object {
        const val MAX = 1e12
        const val MAX_PERCENT = 1000.0
    }
}

private class OutlookTool(
    book: MoneyBook,
    today: () -> LocalDate,
) : MoneyTool(
        book,
        today,
        "budget_outlook",
        Risk.READ,
        "How far the money goes until the next payday, computed on the phone from the user's own days: a day's amount, where the " +
            "balance probably ends (8 of 10 runs), the chance of running out, known payments, where the money is (account, fund, " +
            "savings), categories against their usual, payments that got dearer or are not used, and how much the fund must hold " +
            "before its own gain pays for the days. Give once, cut_category with cut_percent, or later for a what-if; give price " +
            "for a big purchase (cash, instalments or waiting compared). Nothing is written. Use it instead of doing the sums " +
            "yourself; say ranges as ranges.",
        {
            number("once", "What if: this much lira spent today")
            string("cut_category", "What if: spend less in this category from now on")
            integer("cut_percent", "How many percent less, 1 to 100")
            string("later", "What if: these payments wait until after payday; names from the list, comma separated")
            number("price", "Compare ways to buy something at this cash price, lira")
            integer("instalments", "Number of monthly instalments offered, 2 to 36")
            number("instalment_total", "All instalments together, lira; leave out when it equals the price")
        },
    ) {
    override fun answer(args: Args): ToolResult {
        val v = book.view(today)
        if (!v.pool.known) return ToolResult("No budget records yet. Money the user already has is budget_add gelir with category Devir.", Effect.NO_CHANGE)
        val price = args.money("price")
        val trial = trial(args)
        val lines =
            when {
                price != null && price > 0 -> decision(args, v, price)
                !trial.empty -> whatIf(v, trial)
                else -> all(v)
            }
        return ToolResult(untrusted("budget", lines.joinToString("\n")), Effect.NO_CHANGE)
    }

    private fun trial(args: Args): Trial {
        val category = args.str("cut_category")?.trim().orEmpty()
        val percent = args.int("cut_percent")
        if (category.isEmpty() != (percent == null)) throw ToolArgumentException("cut_category and cut_percent go together")
        if (percent != null && percent !in 1..PERCENT) throw ToolArgumentException("cut_percent must be 1 to 100")
        return Trial(args.money("once") ?: 0, if (percent == null) emptyMap() else mapOf(category to percent), args.list("later").toSet())
    }

    private fun line(o: CycleOutlook): String {
        val end = o.forecast?.days?.lastOrNull()
        val range = end?.let { "; at the usual pace instead, the day before payday ${lira((it.low * LIRA).roundToLong())} to ${lira((it.high * LIRA).roundToLong())}" }.orEmpty()
        val risk = o.risk?.let { ", chance of running out $it%" } ?: ", too few days of records for a forecast"
        return if (o.missing > 0) {
            "${lira(
                o.missing,
            )} missing for the known payments$range$risk"
        } else {
            if (o.over > 0) {
                "today is ${lira(o.over)} past its share, which is allowed; the other ${o.daysLeft - 1} days get ${lira(o.perDay)} a day$range$risk"
            } else {
                "${lira(o.todayLeft)} left for today, ${lira(o.perDay)} a day makes it last ${o.daysLeft} days (today included)$range$risk"
            }
        }
    }

    private fun whatIf(
        v: MoneyView,
        trial: Trial,
    ): List<String> {
        val known = v.pool.dues.map { it.label }
        val wanted =
            trial.later.map {
                    w ->
                known.firstOrNull { SuggestionRules.fold(it) == SuggestionRules.fold(w) } ?: throw ToolArgumentException("later: no waiting payment is called $w; there are: ${known.joinToString()}")
            }
        val then = v.outlook(trial.copy(later = wanted.toSet()))
        return listOf("Now: ${line(v.outlook())}.", "Then: ${line(then)}.", "Only a what-if; nothing was written.")
    }

    private fun decision(
        args: Args,
        v: MoneyView,
        price: Long,
    ): List<String> {
        val count = args.int("instalments") ?: DEFAULT_INSTALMENTS
        if (count !in 2..MAX_INSTALMENTS) throw ToolArgumentException("instalments must be 2 to $MAX_INSTALMENTS")
        val d =
            Decisions.of(price, count, args.money("instalment_total") ?: price, v.life(), today)
                ?: return listOf("Fewer than ${Outlooks.MIN_DAYS} days of spending are known, so nothing can be compared yet.")
        return d.ways.map { w ->
            val name =
                when (w.way) {
                    Way.CASH -> "Cash now"
                    Way.INSTALMENTS -> "$count instalments of ${lira(w.perMonth)} (${lira(w.total)} together)"
                    Way.WAIT -> w.on?.let { "Wait until $it, then cash" } ?: "Waiting: it does not fit within a year"
                }
            val low = w.points.minByOrNull { it.low }?.let { ", tightest end of month ${it.day}: ${lira(it.low)} to ${lira(it.high)}" }.orEmpty()
            "- $name: chance of running out ${w.risk}%$low"
        } + (d.best?.let { "Safest cheap way: ${it.way.name.lowercase()}." } ?: "None of these stays safe.")
    }

    private fun all(v: MoneyView): List<String> =
        buildList {
            val c = v.cycle
            add("Payday: ${c.payday?.let(::payWord) ?: "not known, so the calendar month is used"}; money has to last until ${c.next}${if (c.late) " (the pay is late)" else ""}.")
            add("Until then: ${line(v.outlook())}.")
            val fund = v.doc.fund
            add(
                "Balance ${lira(v.pool.balance)}" + (if (fund == null) "" else ": ${lira(v.account)} in the account, ${lira(v.inFund)} in the fund ${fund.code} (gained ${lira(v.gain)} since the last pay)") + ".",
            )
            if (v.pool.kept > 0) add("Savings that stay untouched: ${lira(v.pool.kept)}.")
            v.pool.dues.forEach { add("- ${it.day} ${it.label} ${lira(it.amount)}${if (it.guess) " (expected from earlier months)" else ""}") }
            v.doc.plan?.let { p -> add("Plan: spend ${lira(p.spend)} until ${p.next}, ${lira(p.saving)} stays.") }
            v.nextMove?.let { add("Next fund move ${it.day}: ${if (it.amount > 0) "buy" else "redeem"} ${lira(Math.abs(it.amount))}.") }
            v.categories.filter { it.over > 0 }.take(TOP).forEach { add("${it.name}: ${lira(it.spent)} so far, usually ${lira(it.usual ?: 0)} by this day.") }
            v.raised.forEach { add("Dearer: ${it.name} went from ${lira(it.from)} to ${lira(it.to)}, ${lira(it.yearly)} a year.") }
            v.unused.forEach { add("Paid but not opened since ${it.last}: ${it.name} ${lira(it.amount)} a month.") }
            v.found.take(TOP).forEach { add("Looks monthly but is not kept as one: ${it.name} ${lira(it.amount)} around day ${it.day}.") }
            v.freedom?.let { add("The fund's gain pays for ${"%.1f".format(java.util.Locale.ROOT, it.days)} days a month. ${needed(it, "the days' own spending")}") }
            v.freedomAll?.let { add(needed(it, "rent and bills too")) }
            v.questions.forEach { add(question(it)) }
            if (v.inbox.isNotEmpty()) add("${v.inbox.size} bank lines wait for a yes (budget_inbox).")
            if (v.stale.isNotEmpty()) add("Old numbers to look up: ${v.stale.joinToString()} (budget_plan).")
        }

    private fun needed(
        f: Freedom,
        what: String,
    ): String {
        val real =
            when (f.neededReal) {
                null -> ""
                Freedom.NEVER -> "; with rising prices no amount is enough, because the yield after tax is below inflation"
                else -> "; ${lira(f.neededReal)} if it must also keep its worth while prices rise"
            }
        val time = f.months?.let { if (it == 0) ", already reached" else ", about $it months at this saving" } ?: ", not reached at this saving"
        return "To cover $what the fund must hold ${lira(f.needed)}$time$real."
    }

    private companion object {
        const val DEFAULT_INSTALMENTS = 6
        const val MAX_INSTALMENTS = 36
        const val TOP = 3
    }
}

private fun payWord(day: Int): String =
    when {
        day > 0 -> "day $day of the month"
        day == -1 -> "the last bank day of the month"
        else -> "bank day ${-day} counted back from the month's end"
    }

private fun question(q: MoneyQuestion): String =
    when (q) {
        is MoneyQuestion.Payday -> "Ask the user: is payday day ${q.day}? (${q.months} pays agree) answer id ${q.id}"
        is MoneyQuestion.FundCode ->
            "Ask the user: is ${q.name} (${q.code}) the fund their pay waits in? answer id ${q.id}. After a yes also ask how much of it the budget " +
                "already counts in its balance (rent or pay put there): write that with budget_fund in, then the fund's whole value with set"
        is MoneyQuestion.Bank -> "Ask the user: may payments be read from ${q.name} notifications? answer id ${q.id}"
        is MoneyQuestion.PayCame -> "Ask the user: did the pay of ${q.day} come, and how much? answer id ${q.id}"
    }

/** A month of this user, for comparing ways to buy. */
fun MoneyView.life(): LifeMonth {
    val payday = cycle.payday ?: 1
    val card = Dues.card(entries, recurring, today, Cycle(today, today.plusDays(CARD_DAYS)))
    val income = entries.filter { it.kind == Kind.INCOME }.groupBy { YearMonth.from(it.date) }.filterKeys { it < YearMonth.from(today) }
    // Without a payday the month's whole income arrives with the calendar month.
    val salary = if (cycle.payday != null) lastPay ?: 0 else income.values.map { l -> l.sumOf { it.amount } }.takeIf { it.isNotEmpty() }?.average()?.roundToLong() ?: 0
    return LifeMonth(
        pool.balance - pool.kept, Outlooks.habit(entries, today), salary, payday, nextPay, recurring,
        card?.let {
            it.day.dayOfMonth to it.amount
        },
        pool.savingShare, BankDays(doc.facts.holidays)::open,
    )
}

private const val CARD_DAYS = 40L

private class PlanTool(
    book: MoneyBook,
    today: () -> LocalDate,
) : MoneyTool(
        book,
        today,
        "budget_plan",
        Risk.WRITE,
        "Keeps the pay cycle: payday, the plan (\"spend this much, that much stays\"), savings that stay untouched, and every number " +
            "the sums stand on. Those numbers change (tax on fund gains, yield, price rise, bank holidays, the fund's price and where " +
            "it comes from); keep them right with web_search and always give source. Without arguments it only reads and lists what is " +
            "old. Give spend to see a plan; add confirm=true only after the user said yes to exactly that number. When the app found " +
            "something by itself it asks: put the question to the user and send answer_id with yes. The user buys and redeems the fund " +
            "in the bank's app; never do it for them.",
        {
            integer("payday", "When the pay comes: 1 to 31 is that day of the month; -1 is the month's last bank day, -2 the bank day before it, and so on to -10; 0 forgets it")
            number("spend", "Lira the user wants to spend until the next payday")
            boolean("confirm", "true: the user agreed to this spend; the rest is set aside and reminders start")
            boolean("drop_plan", "true: forget the plan")
            number("kept", "Savings inside the balance that must stay untouched, lira")
            string("fund_code", "Code of the money market fund the pay waits in")
            number("tax", "Withholding on the fund's gain, percent")
            number("yearly", "The fund's yearly yield before tax, percent; used while no prices are known")
            number("inflation", "Yearly price rise, percent")
            integer("step_days", "Days between two redemptions, 1 to 31")
            integer("late_days", "How many days a late pay is waited for, 0 to 20")
            string("holidays", "Bank holidays of the coming year (in Turkey only those that move from year to year), dates like 2027-03-09, comma separated; replaces the list")
            number("fund_price", "One share's price in the user's currency, for fund_day")
            string("fund_day", "The day of fund_price; default today")
            string("price_source", "tefas (the app reads it every day) or where you read the price; then keep it up to date yourself")
            string("source", "Where tax, yearly or inflation was read")
            string("answer_id", "Id of a question from budget_outlook")
            boolean("yes", "The user's answer to answer_id")
            number("amount", "For a pay question: how much came, lira")
        },
    ) {
    override fun answer(args: Args): ToolResult {
        args.str("answer_id")?.let { id ->
            val yes = args.bool("yes") ?: throw ToolArgumentException("yes is required with answer_id")
            return result(book.answer(id.trim(), yes, today, args.money("amount"))) { "Noted. " + facts() }
        }
        val changes = changes(args)
        var changed = false
        for (change in changes) {
            val done = change()
            if (done is MoneyDone.No) return ToolResult("INVALID: ${done.why}.${if (changed) " What came before it was saved." else ""}", if (changed) Effect.CHANGED else Effect.FAILED)
            changed = true
        }
        val spend = args.money("spend")
        if (args.bool("confirm") == true) {
            if (spend == null) throw ToolArgumentException("confirm needs the spend the user agreed to")
            return result(book.confirm(today, spend)) { "Plan saved.\n" + plan(spend) }
        }
        val text = if (spend != null) plan(spend) + "\nNot saved; ask the user, then send confirm=true." else facts()
        return ToolResult(text, if (changed) Effect.CHANGED else Effect.NO_CHANGE)
    }

    private fun changes(args: Args): List<() -> MoneyDone> =
        buildList {
            val source = args.str("source")?.trim().orEmpty().take(SOURCE)

            fun fact(
                name: String,
                set: (Facts, Fact) -> Facts,
            ) = args.percent(name)?.let { v -> add { book.setFacts { set(it, Fact(v, today, source)) } } }
            args.int("payday")?.let { d -> add { book.setPayday(d.takeIf { it != 0 }) } }
            args.money("kept")?.let { v -> add { book.setKept(v) } }
            args.str("fund_code")?.let { v -> add { book.setFund(v, today) } }
            fact("tax") { f, v -> f.copy(tax = v) }
            fact("yearly") { f, v -> f.copy(yearly = v) }
            fact("inflation") { f, v -> f.copy(inflation = v) }
            args.int("step_days")?.let { v ->
                if (v !in 1..MAX_STEP) throw ToolArgumentException("step_days must be 1 to $MAX_STEP")
                add { book.setFacts { it.copy(step = v) } }
            }
            args.int("late_days")?.let { v ->
                if (v !in 0..MAX_LATE) throw ToolArgumentException("late_days must be 0 to $MAX_LATE")
                add { book.setFacts { it.copy(lateDays = v.toLong()) } }
            }
            args.str("holidays")?.let {
                val days = args.list("holidays").map { d -> runCatching { LocalDate.parse(d) }.getOrNull() ?: throw ToolArgumentException("holidays: $d is not a date like 2027-03-09") }
                add { book.setFacts { it.copy(holidays = days.distinct().sorted(), holidaysChecked = today) } }
            }
            args.str("price_source")?.let { v -> add { book.setSource(v) } }
            args.double("fund_price")?.let { p -> (args.day("fund_day") ?: today).let { day -> add { book.addPrices(listOf(PriceOf(day, p))) } } }
            if (args.bool("drop_plan") == true) add { book.dropPlan() }
        }

    private fun plan(spend: Long): String {
        val p = book.propose(today, spend)
        val head =
            if (p.saving < 0) {
                "Spending ${lira(spend)} until ${p.next} does not fit: ${lira(-p.saving)} missing after the known payments."
            } else {
                "Spend ${lira(spend)} until ${p.next} (${lira(p.perDay)} a day) and ${lira(p.saving)} stays, ${lira(p.gain)} of it from the fund's gain."
            }
        val moves = p.moves.map { m -> "- ${m.day}: ${if (m.amount > 0) "buy" else "redeem"} ${lira(Math.abs(m.amount))}${if (m.covers.isEmpty()) "" else " (also ${m.covers.joinToString()})"}" }
        return untrusted("budget", (listOf(head) + moves).joinToString("\n"))
    }

    private fun facts(): String {
        val d = book.doc()
        val v = book.view(today)
        return untrusted(
            "budget",
            buildList {
                add("payday ${d.payday?.let { "$it (${payWord(it)})" } ?: "not set"}; late_days ${d.facts.lateDays}; step_days ${d.facts.step}; kept ${lira(d.kept)}")
                add(
                    "fund_code ${d.fund?.code ?: "not set"}" + (
                        d.fund?.let {
                                f ->
                            "; price_source ${f.source}; newest price ${f.prices.lastOrNull()?.let { "${it.price} on ${it.day}" } ?: "none"}"
                        }.orEmpty()
                    ),
                )
                add("tax ${d.facts.tax?.let(::told) ?: "not set, so no gain is counted"}")
                add("yearly ${d.facts.yearly?.let(::told) ?: "not set"}; inflation ${d.facts.inflation?.let(::told) ?: "not set"}")
                add("holidays ${d.facts.holidays.filter { it >= today }.joinToString().ifEmpty { "none ahead" }}" + if (Home.now.code == "TR") " (the fixed national days are known)" else "")
                d.plan?.let { add("plan: spend ${lira(it.spend)} until ${it.next}, ${lira(it.saving)} stays") }
                v.questions.forEach { add(question(it)) }
                add(if (v.stale.isEmpty()) "Nothing is old." else "Old, look up again: ${v.stale.joinToString()}")
            }.joinToString("\n"),
        )
    }

    private fun told(f: Fact) = "${f.value}% (${f.checked?.let { "checked $it" } ?: "never checked"}${if (f.source.isBlank()) "" else ", ${f.source}"})"

    private companion object {
        const val SOURCE = 80
        const val MAX_STEP = 31
        const val MAX_LATE = 20
    }
}

private class FundTool(
    book: MoneyBook,
    today: () -> LocalDate,
) : MoneyTool(
        book,
        today,
        "budget_fund",
        Risk.WRITE,
        "Writes down what the user did with their money market fund in the bank's app (\"PPF aldım 20.000\", \"3.400 bozdurdum\"). It is a " +
            "second pocket: buying is not spending and not an investment record, redeeming is not income, so never use budget_add for " +
            "it. in: bought with money the budget already counts; out: redeemed; set: the fund holds exactly this much now (the " +
            "difference is gain, or money the budget never knew); undo: takes the last one back. Without action it only reads. The " +
            "code is set with budget_plan fund_code.",
        {
            string("action", "in, out, set or undo", enum = listOf("in", "out", "set", "undo"))
            number("amount", "Lira; needed for in, out and set")
            string("day", "The day it happened, default today; only for in and out")
        },
    ) {
    override fun answer(args: Args): ToolResult {
        val action = args.oneOf("action", listOf("in", "out", "set", "undo")) ?: return ToolResult(status(), Effect.NO_CHANGE)
        if (action == "undo") {
            val gone = book.undoMove() ?: return ToolResult("There is nothing to undo.", Effect.NO_CHANGE)
            return ToolResult("Taken back: ${gone.day} ${lira(gone.amount)}.\n${status()}", Effect.CHANGED)
        }
        val amount = args.money("amount") ?: throw ToolArgumentException("amount is required")
        val day = args.day("day") ?: today
        val done =
            when (action) {
                "in" -> book.move(amount, day, today)
                "out" -> book.move(-amount, day, today)
                else -> book.setValue(amount, today)
            }
        return result(done, ::status)
    }

    private fun status(): String {
        val v = book.view(today)
        val fund = v.doc.fund ?: return "No fund is set. Ask the user for its code, then budget_plan fund_code."
        val short = if (v.account < 0) "\nThe account would be below zero (${lira(v.account)}): an income may be missing, or the money came from outside the budget (then use set)." else ""
        val next = v.nextMove?.let { "\nNext in the plan: ${it.day} ${if (it.amount > 0) "buy" else "redeem"} ${lira(Math.abs(it.amount))}." }.orEmpty()
        return "Fund ${fund.code}: ${lira(v.inFund)}, account ${lira(v.account)}, gained ${lira(v.gain)} since the last pay.$short$next"
    }
}

private class InboxTool(
    book: MoneyBook,
    today: () -> LocalDate,
) : MoneyTool(
        book,
        today,
        "budget_inbox",
        Risk.WRITE,
        "Payments and pays read from bank notifications that wait for the user's yes; credit card purchases are left out because the " +
            "bill is what counts. Without action it lists them. add writes the lines (all or by id) into the budget, only after the user " +
            "agreed; skip drops them. bank_on and bank_off switch reading one bank app on or off when the user says so.",
        {
            string("action", "add, skip, bank_on or bank_off", enum = ACTIONS)
            string("ids", "Line ids, comma separated, or all; for bank_on and bank_off the app id")
            string("category", "Another category for the added lines")
            number("amount", "The right amount in lira, for a single line")
        },
    ) {
    override fun answer(args: Args): ToolResult {
        val action = args.oneOf("action", ACTIONS) ?: return ToolResult(list(), Effect.NO_CHANGE)
        val ids = args.list("ids").ifEmpty { throw ToolArgumentException("ids is required") }
        if (action == "bank_on" || action == "bank_off") {
            return result(book.answer("bank:${ids.first()}", action == "bank_on", today), ::list)
        }
        val waiting = book.view(today).inbox.map { it.id }
        val chosen = if (ids == listOf("all")) waiting else ids
        if (chosen.isEmpty()) return ToolResult("Nothing waits.", Effect.NO_CHANGE)
        chosen.firstOrNull { it !in waiting }?.let { return ToolResult("INVALID: no waiting line has the id $it.", Effect.FAILED) }
        val amount = args.money("amount")
        if (amount != null && chosen.size > 1) throw ToolArgumentException("amount only goes with a single id")
        val failed =
            chosen.mapNotNull { id ->
                val done = if (action == "add") book.takeSlip(id, args.str("category"), amount) else book.passSlip(id)
                (done as? MoneyDone.No)?.let { "$id: ${it.why}" }
            }
        val ok = chosen.size - failed.size
        val head = "${if (action == "add") "Added" else "Dropped"} $ok of ${chosen.size}." + failed.joinToString("") { "\n$it" }
        return ToolResult("$head\n${list()}", if (ok > 0) Effect.CHANGED else Effect.FAILED)
    }

    private fun list(): String {
        val v = book.view(today)
        val lines =
            v.inbox.map { s ->
                val sort =
                    if (s.sort == SlipSort.SPEND) {
                        "paid"
                    } else if (s.sort == SlipSort.PAY) {
                        "pay came"
                    } else {
                        "money came"
                    }
                "- ${s.id} ${s.day} ${s.time} $sort ${lira(s.amount)} ${s.place.ifBlank { "(place not read)" }}, category ${s.category.ifBlank { "?" }}, ${s.bank}"
            }
        val banks =
            v.doc.banks.map { (app, say) ->
                "$app: ${if (say == BankSay.YES) {
                    "on"
                } else if (say == BankSay.NO) {
                    "off"
                } else {
                    "ask the user"
                }}"
            }
        return untrusted("bank", ((lines.ifEmpty { listOf("Nothing waits.") }) + "Banks: ${banks.joinToString("; ").ifEmpty { "none seen yet" }}").joinToString("\n"))
    }

    private companion object {
        val ACTIONS = listOf("add", "skip", "bank_on", "bank_off")
    }
}
