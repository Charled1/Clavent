package dev.clavent.money

import dev.clavent.assistant.SuggestionRules
import dev.clavent.budget.BudgetPool
import dev.clavent.budget.Cycle
import dev.clavent.budget.Dues
import dev.clavent.budget.DuplicateEntry
import dev.clavent.budget.Entry
import dev.clavent.budget.EntrySource
import dev.clavent.budget.Kind
import dev.clavent.budget.MainMoney
import dev.clavent.budget.Money
import dev.clavent.budget.Paydays
import dev.clavent.budget.Pool
import dev.clavent.budget.PoolPlan
import dev.clavent.budget.Recurring
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.util.Locale

/** What the budget's second half needs from the app; everything blocking runs off the main thread. */
interface MoneyPorts {
    /** Every record of a month. */
    fun month(ym: YearMonth): List<Entry>

    fun recurring(): List<Recurring>

    fun limits(): Map<String, Long>

    /** The records' balance at the start of [day]. */
    fun balanceBefore(day: LocalDate): Long

    fun pool(today: LocalDate): Pool

    /** @throws DuplicateEntry when the same record is already there. */
    fun add(entry: Entry)

    fun savingShare(): Long?

    fun setSavingShare(v: Long?)

    /** Funds the user already tracks: code to name. */
    fun funds(): List<Pair<String, String>>

    /** Codes of funds that are cashed in little by little, the way a purse is used and an investment is not. */
    fun soldInParts(): Set<String> = emptySet()

    /** When an installed app with this name was last in front; null: no such app, or Android does not say. */
    fun lastUsed(name: String): LocalDate?

    /** Runs after every change. */
    fun changed()
}

/** A paid subscription nobody has opened for a while. */
data class UnusedPayment(
    val name: String,
    val amount: Long,
    val last: LocalDate,
)

/** Everything the budget pages show, read once. */
data class MoneyView(
    val today: LocalDate,
    val doc: MoneyDoc,
    val pool: Pool,
    val entries: List<Entry>,
    val recurring: List<Recurring>,
    val inFund: Long,
    /** What the fund gains on one lira a day, after tax. */
    val daily: Double?,
    /** The fund's gain since the last pay. */
    val gain: Long,
    /** An ordinary day's spending; null with too few days. */
    val habit: Long?,
    /** The fund against the days' own spending, and against rent and bills too. */
    val freedom: Freedom?,
    val freedomAll: Freedom?,
    val categories: List<CategoryUse>,
    val found: List<FoundPayment>,
    val raised: List<RaisedPayment>,
    val unused: List<UnusedPayment>,
    val questions: List<MoneyQuestion>,
    val inbox: List<Slip>,
    val lastPay: Long?,
    val stale: List<String>,
) {
    val cycle: Cycle get() = pool.cycle ?: Paydays.calendar(today)
    val account: Long get() = pool.balance - inFund

    fun outlook(trial: Trial = Trial()): CycleOutlook = Outlooks.of(pool, entries, today, trial)

    /** While a late pay is waited for, plans still reach to the payday after it. */
    val nextPay: LocalDate
        get() {
            val payday = cycle.payday
            if (!cycle.late || payday == null) return cycle.next
            val ym = YearMonth.from(today)
            return (0L..2L).map { Paydays.dateOf(ym.plusMonths(it), payday, BankDays(doc.facts.holidays)::open) }.first { it > today }
        }

    /** What can be spent at most until the next pay once the known payments are out. */
    val free: Long get() = (pool.balance - pool.kept - pool.dues.sumOf { it.amount }).coerceAtLeast(0)

    /** "Spend this much, that much stays"; without [spend] the usual days are taken. */
    fun plan(spend: Long? = null): PaydayPlan {
        val days = ChronoUnit.DAYS.between(today, nextPay).coerceAtLeast(1)
        val usual = if (doc.plan != null) pool.freeNow else habit?.let { it * days } ?: pool.freeNow
        val wanted = spend ?: (usual.coerceAtMost(free) / LIRA * LIRA)
        return PaydayPlan.of(pool.balance, inFund, pool.kept, today, nextPay, wanted, pool.dues, daily.takeIf { doc.fund != null }, doc.facts)
    }

    private companion object {
        val LIRA: Long get() = Money.one
    }

    /** The next move of the plan the user said yes to. */
    val nextMove: PlanMove? get() = doc.plan?.let { p -> p.moves.filter { it.day !in p.done }.minByOrNull { it.day } }
}

sealed interface MoneyNotice {
    val id: String

    data class Move(val move: PlanMove, val code: String) : MoneyNotice {
        override val id get() = "move:${move.day}"
    }

    /** Payday, and no pay is written. */
    data class PayDue(val day: LocalDate) : MoneyNotice {
        override val id get() = "pay:$day"
    }

    data class PayCame(val slip: Slip) : MoneyNotice {
        override val id get() = "slip:${slip.id}"
    }

    /** The pay is in; its plan waits for a yes. */
    data class PlanReady(val start: LocalDate) : MoneyNotice {
        override val id get() = "plan:$start"
    }
}

/** The answer to one request that changes something. */
sealed interface MoneyDone {
    data object Ok : MoneyDone

    /** [why] is a plain English reason for the agent; the screen only offers what is possible. */
    data class No(val why: String) : MoneyDone
}

/**
 * The pay cycle, the fund as a second pocket and the bank inbox over the budget's records (ADR-0101). Nothing here buys,
 * sells or writes a record on its own: the user says yes, on the screen or in the chat.
 */
class MoneyBook(
    private val store: MoneyStore,
    private val ports: MoneyPorts,
) {
    val state get() = store.state

    fun doc(): MoneyDoc = store.open()

    private fun entries(
        today: LocalDate,
        months: Long = MONTHS,
    ): List<Entry> = YearMonth.from(today).let { ym -> (0..months).flatMap { ports.month(ym.minusMonths(it)) } }

    /** What the daily number needs; also closes a stretch that ended, so last month's saving never turns into spending money. */
    fun plan(today: LocalDate): PoolPlan {
        val entries = entries(today)
        val doc = settled(today, entries)
        val cycle = Paydays.cycle(doc.payday, entries, today, doc.facts.lateDays, BankDays(doc.facts.holidays)::open)
        val pocket = doc.fund?.let { FundLedger(it, doc.facts).pocket(today) } ?: 0
        return PoolPlan(cycle, pocket, doc.kept, listOfNotNull(Dues.card(entries, ports.recurring(), today, cycle)))
    }

    private fun settled(
        today: LocalDate,
        entries: List<Entry>,
    ): MoneyDoc {
        val doc = store.open()
        val old = doc.plan ?: return doc
        val cycle = Paydays.cycle(doc.payday, entries, today, doc.facts.lateDays, BankDays(doc.facts.holidays)::open)
        if (cycle.late || cycle.start < old.next.minusDays(EARLY)) return doc
        val moved = entries.filter { BudgetPool.isSavingMove(it) && it.date > old.start && it.date < cycle.start }.sumOf { it.amount }
        val eve = cycle.start.minusDays(1)
        val had = ports.balanceBefore(cycle.start) + (doc.fund?.let { FundLedger(it, doc.facts).pocket(eve) } ?: 0)
        // Whoever spent into the saving has that much less of it.
        val kept = (doc.kept + (old.saving - moved).coerceAtLeast(0)).coerceAtMost(had.coerceAtLeast(0))
        return store.update { d -> if (d.plan == old) d.copy(kept = kept, plan = null) else d }
    }

    fun view(today: LocalDate): MoneyView {
        val entries = entries(today)
        val pool = ports.pool(today)
        val doc = store.open()
        val recurring = ports.recurring()
        val ledger = doc.fund?.let { FundLedger(it, doc.facts) }
        val inFund = ledger?.value(today) ?: 0
        val cycle = pool.cycle ?: Paydays.calendar(today)
        val habit = Outlooks.perDay(entries, today)
        val saving = doc.plan?.saving ?: ports.savingShare() ?: 0
        val bills = (recurring.filter { it.active && it.kind == Kind.FIXED }.sumOf { it.amount } + (cardMonth(entries, today) ?: 0)) / MONTH_DAYS
        val inflation = doc.facts.inflation?.value

        // A yield the agent has written answers "how much would it take" before the first fund is bought.
        val daily = ledger?.daily ?: FundLedger(Fund(""), doc.facts).daily

        fun freedom(day: Long) = Freedom.of(inFund, day, daily, saving, inflation)
        return MoneyView(
            today = today,
            doc = doc,
            pool = pool,
            entries = entries,
            recurring = recurring,
            inFund = inFund,
            daily = daily,
            gain = ledger?.gain(cycle.start, today) ?: 0,
            habit = habit,
            freedom = habit?.let(::freedom),
            freedomAll = habit?.takeIf { bills > 0 }?.let { freedom(it + bills) },
            categories = Categories.of(entries, cycle, today, ports.limits()),
            found = PaymentWatch.found(entries, recurring, today).filter { "found:${it.name}" !in doc.refused },
            raised = PaymentWatch.raised(entries, recurring).filter { "raised:${it.recurringId}:${it.to}" !in doc.refused },
            unused = unused(recurring, today).filter { "unused:${it.name}:${YearMonth.from(today)}" !in doc.refused },
            questions = questions(doc, entries, today, cycle),
            inbox = inbox(doc, entries),
            lastPay = Paydays.pays(entries, today).lastOrNull()?.amount,
            stale = stale(doc, today),
        )
    }

    private fun cardMonth(
        entries: List<Entry>,
        today: LocalDate,
    ): Long? = Dues.card(entries, emptyList(), today, Cycle(today, today.plusDays(FAR)))?.amount

    private fun unused(
        recurring: List<Recurring>,
        today: LocalDate,
    ) = recurring.filter { it.active && it.kind == Kind.FIXED }.mapNotNull { r ->
        val name = r.note.ifBlank { r.category }
        val last = ports.lastUsed(name) ?: return@mapNotNull null
        if (last > today.minusDays(UNUSED_DAYS)) null else UnusedPayment(name, r.amount, last)
    }

    private fun inbox(
        doc: MoneyDoc,
        entries: List<Entry>,
    ): List<Slip> =
        doc.slips.filter { doc.banks[it.app] == BankSay.YES && BankSlips.twin(it, entries) == null }
            .map { it.copy(category = BankSlips.learned(it, entries)) }.sortedWith(compareByDescending<Slip> { it.day }.thenByDescending { it.time })

    private fun questions(
        doc: MoneyDoc,
        entries: List<Entry>,
        today: LocalDate,
        cycle: Cycle,
    ): List<MoneyQuestion> =
        buildList {
            if (doc.payday == null) Paydays.find(entries, today)?.let { add(MoneyQuestion.Payday(it.day, it.amount, it.months)) }
            // A pay waiting in the inbox asks by itself.
            if (cycle.late && inbox(doc, entries).none { it.sort != SlipSort.SPEND }) add(MoneyQuestion.PayCame(cycle.next.minusDays(doc.facts.lateDays + 1)))
            if (doc.fund == null) {
                // A fund kept only by its code says nothing about itself, but how it is used does.
                val parts = ports.soldInParts()
                val held = ports.funds()
                (held.firstOrNull { (_, name) -> MARKET.containsMatchIn(SuggestionRules.fold(name)) } ?: held.firstOrNull { it.first in parts })
                    ?.let { add(MoneyQuestion.FundCode(it.first, it.second)) }
            }
            doc.banks.filterValues { it == BankSay.ASK }.keys.forEach { app ->
                val own = doc.slips.filter { it.app == app }
                if (own.isNotEmpty()) add(MoneyQuestion.Bank(app, own.last().bank, own.size))
            }
        }.filter { it.id !in doc.refused }

    /** The numbers old enough to be looked up again; only what is in use. */
    private fun stale(
        doc: MoneyDoc,
        today: LocalDate,
    ): List<String> {
        val fund = doc.fund ?: return emptyList()
        return buildList {
            if (doc.facts.tax?.stale(today) != false) add("tax")
            if (doc.facts.inflation?.stale(today) != false) add("inflation")
            if (doc.facts.holidaysChecked?.let { it < today.minusDays(HOLIDAY_DAYS) } != false) add("holidays")
            val newest = fund.prices.maxOfOrNull { it.day }
            if (newest == null || newest < today.minusDays(PRICE_DAYS)) add("fund_price")
        }
    }

    /** The balance at the end of [day], the fund's gain included; null before the first record. */
    fun balanceAt(day: LocalDate): Long? {
        val doc = store.open()
        if (entries(day).none { it.date <= day }) return null
        return ports.balanceBefore(day.plusDays(1)) + (doc.fund?.let { FundLedger(it, doc.facts).pocket(day) } ?: 0)
    }

    /** [balanceAt] for each day of a span in one read; days before the first record are left out. */
    fun balances(
        from: LocalDate,
        to: LocalDate,
    ): Map<LocalDate, Long> {
        val doc = store.open()
        val ledger = doc.fund?.let { FundLedger(it, doc.facts) }
        val months = generateSequence(YearMonth.from(from)) { it.plusMonths(1) }.takeWhile { it <= YearMonth.from(to) }
        val moves = months.flatMap { ports.month(it) }.groupBy { it.date }.mapValues { (_, l) -> l.sumOf { MainMoney.sign(it.kind) * it.amount } }
        val before = ports.balanceBefore(from)
        var known = before != 0L
        var sum = before
        return buildMap {
            for (d in generateSequence(from) { it.plusDays(1) }.takeWhile { it <= to }) {
                known = known || d in moves
                sum += moves[d] ?: 0
                if (known) put(d, sum + (ledger?.pocket(d) ?: 0))
            }
        }
    }

    fun propose(
        today: LocalDate,
        spend: Long? = null,
    ): PaydayPlan = view(today).plan(spend)

    /** "Not now" to something the app noticed by itself. */
    fun refuse(id: String): MoneyDone = write { it.copy(refused = (it.refused + id).distinct().takeLast(SEEN)) }

    /** The user said yes to [spend]: the rest is set aside and the reminders start. */
    fun confirm(
        today: LocalDate,
        spend: Long,
    ): MoneyDone {
        if (spend < 0) return MoneyDone.No("spend must not be negative")
        if (ports.pool(today).cycle?.late == true) return MoneyDone.No("the pay is not in yet; record it first")
        val plan = propose(today, spend)
        if (plan.saving < 0) return MoneyDone.No("it does not fit: ${-plan.saving / LIRA} ${Money.unit} missing after the known payments")
        val start = ports.pool(today).cycle?.start ?: today
        val moved = entries(today, 1).filter { BudgetPool.isSavingMove(it) && it.date >= start }.sumOf { it.amount }
        store.update { it.copy(plan = plan.saved()) }
        // The gain is still to come, so it cannot be set aside today.
        ports.setSavingShare((plan.saving - plan.gain).coerceAtLeast(0) + moved)
        ports.changed()
        return MoneyDone.Ok
    }

    fun dropPlan() = write { it.copy(plan = null) }

    private fun write(change: (MoneyDoc) -> MoneyDoc): MoneyDone {
        store.update(change)
        ports.changed()
        return MoneyDone.Ok
    }

    fun setPayday(day: Int?): MoneyDone =
        if (day != null && day !in 1..LAST_DAY && day !in -Paydays.FROM_END..-1) {
            MoneyDone.No("payday must be 1 to $LAST_DAY, or -1 to -${Paydays.FROM_END} counted back from the month's last bank day")
        } else {
            write { it.copy(payday = day) }
        }

    fun setKept(amount: Long): MoneyDone = if (amount < 0) MoneyDone.No("kept must not be negative") else write { it.copy(kept = amount) }

    fun setFacts(change: (Facts) -> Facts): MoneyDone = write { it.copy(facts = change(it.facts)) }

    /** Another fund keeps what is in it: the money moved over, the old one's prices mean nothing to it. */
    fun setFund(
        code: String,
        today: LocalDate,
    ): MoneyDone {
        val clean = code.trim().uppercase(Locale.ROOT)
        if (!CODE.matches(clean)) return MoneyDone.No("fund_code is a short fund code of a few letters or digits")
        return write { d ->
            val old = d.fund
            when {
                old == null -> d.copy(fund = Fund(clean))
                old.code == clean -> d
                else -> {
                    val ledger = FundLedger(old, d.facts)
                    val paid = ledger.paidIn(today)
                    val moves =
                        listOf(FundMove(today, paid, id = 1), FundMove(today, ledger.value(today) - paid, found = true, id = 2)).filter { it.amount != 0L }
                    d.copy(fund = Fund(clean, moves, source = old.source))
                }
            }
        }
    }

    fun setSource(source: String): MoneyDone {
        if (store.open().fund == null) return NO_FUND
        return write { d -> d.copy(fund = d.fund?.copy(source = source.trim().take(TEXT).ifEmpty { Fund.TEFAS })) }
    }

    fun addPrices(prices: List<PriceOf>): MoneyDone {
        if (store.open().fund == null) return NO_FUND
        if (prices.any { !(it.price > 0 && it.price.isFinite()) }) return MoneyDone.No("a price must be above zero")
        val newest = prices.maxOfOrNull { it.day } ?: return MoneyDone.Ok
        return write { d ->
            d.copy(
                fund =
                    d.fund?.let { f ->
                        val all = (f.prices.associateBy { it.day } + prices.associateBy { it.day }).values
                        f.copy(prices = all.filter { it.day > newest.minusDays(PRICE_HISTORY) }.sortedBy { it.day })
                    },
            )
        }
    }

    /** The user bought (+) or redeemed (−) in the bank's app; here it is only written down. */
    fun move(
        amount: Long,
        day: LocalDate,
        today: LocalDate,
    ): MoneyDone {
        val doc = store.open()
        val fund = doc.fund ?: return NO_FUND
        if (amount == 0L) return MoneyDone.No("amount must not be zero")
        if (day > today) return MoneyDone.No("the day is in the future")
        val held = FundLedger(fund, doc.facts).value(day)
        if (-amount > held + LIRA) return MoneyDone.No("the fund held only ${held / LIRA} ${Money.unit} on $day; use set first if that is wrong")
        return write { d ->
            val own = d.fund ?: return@write d
            val plan = d.plan
            val done =
                plan?.moves?.filter { it.day !in plan.done && (it.amount > 0) == (amount > 0) && Math.abs(ChronoUnit.DAYS.between(it.day, day)) <= NEAR }
                    ?.minByOrNull { Math.abs(ChronoUnit.DAYS.between(it.day, day)) }?.day
            d.copy(
                fund = own.copy(moves = own.moves + FundMove(day, maxOf(amount, -held), id = own.nextId())),
                plan = if (done == null) plan else plan.copy(done = plan.done + done),
            )
        }
    }

    /** "Fonda 31.240 var": whatever is missing was gain or was already there. */
    fun setValue(
        amount: Long,
        today: LocalDate,
    ): MoneyDone {
        val doc = store.open()
        val fund = doc.fund ?: return NO_FUND
        if (amount < 0) return MoneyDone.No("amount must not be negative")
        val fix = FundLedger(fund, doc.facts).correction(amount, today)
        return if (fix.amount == 0L) MoneyDone.Ok else write { d -> d.copy(fund = d.fund?.let { it.copy(moves = it.moves + fix.copy(id = it.nextId())) }) }
    }

    /** What the user already saw in the account and has now moved: the first fill of a fund that was bought before the app knew it. */
    fun undoMove(): FundMove? {
        val last = store.open().fund?.moves?.maxByOrNull { it.id } ?: return null
        write { d ->
            val plan = d.plan
            val reopened = plan?.done?.filter { Math.abs(ChronoUnit.DAYS.between(it, last.day)) <= NEAR && !last.found }?.maxOrNull()
            d.copy(
                fund = d.fund?.let { f -> f.copy(moves = f.moves.filter { it.id != last.id }) },
                plan = if (reopened == null) plan else plan.copy(done = plan.done - reopened),
            )
        }
        return last
    }

    private fun Fund.nextId() = (moves.maxOfOrNull { it.id } ?: 0) + 1

    /** Yes or no to something the app found by itself. [amount] is only for a pay that came. */
    fun answer(
        id: String,
        yes: Boolean,
        today: LocalDate,
        amount: Long? = null,
    ): MoneyDone {
        val key = id.substringBefore(':')
        val value = id.substringAfter(':', "")
        if (key == "bank") return bank(value, yes)
        if (!yes) return write { it.copy(refused = (it.refused + id).distinct().takeLast(SEEN)) }
        return when (key) {
            "payday" -> value.toIntOrNull()?.let(::setPayday) ?: MoneyDone.No("unknown question $id")
            "fund" -> setFund(value, today)
            "pay" -> {
                val sum = amount ?: Paydays.pays(entries(today), today).lastOrNull()?.amount ?: return MoneyDone.No("amount is needed")
                record(Entry(today, sum, Kind.INCOME, PAY, "", ""))
            }
            else -> MoneyDone.No("unknown question $id")
        }
    }

    private fun bank(
        app: String,
        yes: Boolean,
    ): MoneyDone {
        if (app !in store.open().banks) return MoneyDone.No("no such bank app was seen")
        return write { d ->
            d.copy(banks = d.banks + (app to if (yes) BankSay.YES else BankSay.NO), slips = if (yes) d.slips else d.slips.filter { it.app != app })
        }
    }

    private fun record(entry: Entry): MoneyDone =
        try {
            ports.add(entry)
            ports.changed()
            MoneyDone.Ok
        } catch (_: DuplicateEntry) {
            MoneyDone.No("the same record is already there")
        }

    /** A bank notification as it arrives; true when there is something new to ask about. */
    fun recordBank(
        app: String,
        bank: String,
        title: String,
        text: String,
        at: Long,
    ): Boolean {
        val doc = store.open()
        if (doc.banks[app] == BankSay.NO) return false
        val slip = (BankSlips.read(app, bank, title, text, at) as? SlipRead.Got)?.slip ?: return false
        if (slip.id in doc.seen || doc.slips.any { it.id == slip.id }) return false
        if (BankSlips.twin(slip, entries(slip.day, 1)) != null) {
            store.update { it.copy(seen = (it.seen + slip.id).takeLast(SEEN)) }
            return false
        }
        store.update { d ->
            d.copy(banks = if (app in d.banks) d.banks else d.banks + (app to BankSay.ASK), slips = (d.slips + slip).takeLast(SLIPS))
        }
        return true
    }

    /** The user said yes to one line of the inbox; what they changed on it wins. */
    fun takeSlip(
        id: String,
        category: String? = null,
        amount: Long? = null,
        kind: Kind? = null,
    ): MoneyDone {
        val slip = store.open().slips.firstOrNull { it.id == id } ?: return MoneyDone.No("no such line in the inbox")
        val income = slip.sort != SlipSort.SPEND
        val name =
            category?.trim()?.ifEmpty { null } ?: when (slip.sort) {
                SlipSort.PAY -> PAY
                SlipSort.INCOME -> INCOME
                SlipSort.SPEND -> BankSlips.learned(slip, entries(slip.day)).ifBlank { Categories.OTHER }
            }
        val done =
            record(
                Entry(slip.day, amount ?: slip.amount, kind ?: if (income) Kind.INCOME else Kind.VARIABLE, name, slip.place, "", source = EntrySource.BANK),
            )
        if (done is MoneyDone.Ok) passSlip(id)
        return done
    }

    fun passSlip(id: String): MoneyDone {
        if (store.open().slips.none { it.id == id }) return MoneyDone.No("no such line in the inbox")
        return write { d -> d.copy(slips = d.slips.filter { it.id != id }, seen = (d.seen + id).takeLast(SEEN)) }
    }

    /** What deserves a notification now; [told] marks the ones that went out. */
    fun notices(today: LocalDate): List<MoneyNotice> {
        val doc = settled(today, entries(today))
        val entries = entries(today)
        val cycle = Paydays.cycle(doc.payday, entries, today, doc.facts.lateDays, BankDays(doc.facts.holidays)::open)
        return buildList {
            val plan = doc.plan
            val fund = doc.fund
            if (plan != null && fund != null) {
                plan.moves.filter { it.day !in plan.done && it.day in today.minusDays(OVERDUE)..today }.forEach { add(MoneyNotice.Move(it, fund.code)) }
            }
            val pay = inbox(doc, entries).firstOrNull { it.sort == SlipSort.PAY }
            if (pay != null) add(MoneyNotice.PayCame(pay))
            if (cycle.late && pay == null) {
                val day = cycle.next.minusDays(doc.facts.lateDays + 1)
                if ("pay:$day" !in doc.refused) add(MoneyNotice.PayDue(day))
            }
            // Only right after a pay: a plan offered in the middle of the month is no news.
            val paid = doc.payday != null && !cycle.late && Paydays.pays(entries, today).any { it.date == cycle.start }
            if (paid && plan == null && cycle.start >= today.minusDays(FRESH)) add(MoneyNotice.PlanReady(cycle.start))
        }.filter { it.id !in doc.told }
    }

    fun told(notice: MoneyNotice) {
        store.update { it.copy(told = (it.told + notice.id).takeLast(SEEN)) }
    }

    /** The old numbers the agent should look up now, at most once in [ASK_DAYS]; marks them asked. */
    fun dueFacts(today: LocalDate): List<String> {
        val doc = store.open()
        val stale = stale(doc, today)
        if (stale.isEmpty() || doc.asked?.let { it > today.minusDays(ASK_DAYS) } == true) return emptyList()
        store.update { it.copy(asked = today) }
        return stale
    }

    companion object {
        /** Categories as the budget tools write them. */
        const val PAY = "Maaş"
        const val INCOME = "Gelir"
        private val NO_FUND = MoneyDone.No("no fund is set; set fund_code first")
        private val MARKET = Regex("para piyasa")
        private val CODE = Regex("[A-Z0-9]{2,6}")
        private const val MONTHS = 5L
        private const val EARLY = 6L
        private const val FAR = 40L
        private const val MONTH_DAYS = 30
        private const val UNUSED_DAYS = 30L
        private const val HOLIDAY_DAYS = 180L
        private const val PRICE_DAYS = 12L
        private const val PRICE_HISTORY = 800L
        private val LIRA: Long get() = Money.one
        private const val LAST_DAY = 31
        private const val TEXT = 80
        private const val NEAR = 4L
        private const val OVERDUE = 2L
        private const val FRESH = 5L
        private const val ASK_DAYS = 7L
        private const val SLIPS = 60
        private const val SEEN = 300
    }
}
