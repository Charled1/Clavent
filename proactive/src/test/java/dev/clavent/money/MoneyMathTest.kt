package dev.clavent.money

import dev.clavent.budget.BudgetPool
import dev.clavent.budget.Cycle
import dev.clavent.budget.Due
import dev.clavent.budget.Entry
import dev.clavent.budget.Kind
import dev.clavent.budget.MainMoney
import dev.clavent.budget.Paydays
import dev.clavent.budget.PoolPlan
import dev.clavent.budget.Recurring
import dev.clavent.signal.DaySeries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.YearMonth

class MoneyMathTest {
    @get:Rule val folder = TemporaryFolder()

    private fun d(s: String) = LocalDate.parse(s)

    private fun lira(l: Long) = l * 100

    private fun e(
        day: LocalDate,
        amount: Long,
        category: String = "Yemek",
        note: String = "",
        kind: Kind = Kind.VARIABLE,
    ) = Entry(day, lira(amount), kind, category, note, "")

    private fun fund(
        vararg moves: FundMove,
        prices: List<PriceOf> = emptyList(),
    ) = Fund("AAA", moves.toList(), prices)

    // ---- the fund

    @Test fun `putting money into the fund leaves the balance alone and only the gain after tax adds to it`() {
        val prices = listOf(PriceOf(d("2026-12-01"), 100.0), PriceOf(d("2026-12-31"), 103.0))
        val l = FundLedger(fund(FundMove(d("2026-12-01"), lira(10_000)), prices = prices), Facts(tax = Fact(20.0)))
        assertEquals(lira(10_240), l.value(d("2026-12-31")))
        assertEquals(lira(240), l.pocket(d("2026-12-31")))
        assertEquals(lira(240), l.gain(d("2026-12-01"), d("2026-12-31")))
    }

    @Test fun `taking money out keeps the gain it already made`() {
        val prices = listOf(PriceOf(d("2026-12-01"), 100.0), PriceOf(d("2026-12-11"), 101.0), PriceOf(d("2026-12-21"), 102.01))
        val l = FundLedger(fund(FundMove(d("2026-12-01"), lira(10_000)), FundMove(d("2026-12-11"), -lira(5_000)), prices = prices), Facts(tax = Fact(0.0)))
        assertEquals(lira(5_151), l.value(d("2026-12-21")))
        assertEquals(lira(5_000), l.paidIn(d("2026-12-21")))
        assertEquals(lira(151), l.pocket(d("2026-12-21")))
    }

    @Test fun `money that was already there does not empty the account`() {
        val on = d("2026-12-10")
        val f = fund()
        val told = FundLedger(f, Facts()).correction(lira(31_240), on)
        val l = FundLedger(f.copy(moves = listOf(told)), Facts())
        assertEquals(lira(31_240), l.value(on))
        assertEquals(0, l.paidIn(on))
        assertEquals(lira(31_240), l.pocket(on))
    }

    @Test fun `without prices the yearly yield is used, and with neither nothing is made up`() {
        val f = fund(FundMove(d("2026-01-01"), lira(1_000)))
        assertEquals(lira(1_000), FundLedger(f, Facts()).value(d("2026-12-31")))
        assertNull(FundLedger(f, Facts()).daily)
        val year = FundLedger(f, Facts(tax = Fact(0.0), yearly = Fact(40.0))).value(d("2027-01-01"))
        assertEquals(lira(1_400).toDouble(), year.toDouble(), 20.0)
    }

    @Test fun `days after the last price keep earning at the last pace`() {
        val prices = (0L..30L).map { PriceOf(d("2026-11-01").plusDays(it), 100 * Math.pow(1.001, it.toDouble())) }
        val l = FundLedger(fund(FundMove(d("2026-11-01"), lira(10_000)), prices = prices), Facts(tax = Fact(0.0)))
        assertEquals(10_000 * Math.pow(1.001, 40.0) * 100, l.value(d("2026-12-11")).toDouble(), 5.0)
    }

    // ---- the payday plan

    private val pay = d("2027-02-01")
    private val next = d("2027-03-01")
    private val dues = listOf(Due(d("2027-02-08"), "Kart", lira(5_400)), Due(d("2027-02-25"), "Kira", lira(11_000)))

    private fun plan(
        spend: Long,
        total: Long = 42_000,
        inFund: Long = 0,
        kept: Long = 0,
        daily: Double? = 0.001,
        facts: Facts = Facts(),
    ) = PaydayPlan.of(lira(total), lira(inFund), lira(kept), pay, next, lira(spend), dues, daily, facts)

    @Test fun `what is not spent stays, and the fund adds its gain`() {
        val p = plan(12_000)
        assertEquals(lira(42_000 - 16_400 - 12_000) + p.gain, p.saving)
        assertTrue(p.gain > 0)
        assertEquals(lira(12_000) / 28, p.perDay)
        assertEquals(p.saving - p.gain, p.days.last().account + p.days.last().fund)
    }

    @Test fun `the account never runs dry between two redemptions`() {
        for (spend in listOf(4_000L, 12_000L, 20_000L)) assertTrue(plan(spend).days.all { it.account >= 0 && it.fund >= 0 })
    }

    @Test fun `redemptions are on Mondays and carry the bills of their week`() {
        val p = plan(12_000)
        assertEquals(listOf("2027-02-01", "2027-02-08", "2027-02-15", "2027-02-22").map(::d), p.moves.map { it.day })
        assertTrue(p.moves.first().amount > 0)
        assertEquals(listOf(listOf("Kart"), emptyList(), listOf("Kira")), p.moves.drop(1).map { it.covers })
        assertTrue(p.moves.all { it.amount % 1_000 == 0L })
    }

    @Test fun `a closed Monday moves the redemption before it, and pay on a holiday is invested on the next open day`() {
        val p = plan(12_000, facts = Facts(holidays = listOf(d("2027-02-01"), d("2027-02-15"))))
        assertEquals(d("2027-02-02"), p.moves.first().day)
        assertTrue(d("2027-02-12") in p.moves.map { it.day })
    }

    @Test fun `a month that does not fit says how much is missing`() {
        assertTrue(plan(30_000).saving < 0)
    }

    @Test fun `without any known yield nothing is sent to a fund`() {
        val p = plan(12_000, daily = null)
        assertEquals(emptyList<PlanMove>(), p.moves)
        assertEquals(0, p.gain)
    }

    @Test fun `kept savings are not counted as this pay's saving`() {
        assertEquals(plan(12_000).saving - lira(5_000), plan(12_000, kept = 5_000).saving)
    }

    // ---- the self-carrying amount

    @Test fun `the fund carries the days when its monthly gain equals a month of spending`() {
        val f = checkNotNull(Freedom.of(lira(50_000), lira(400), 0.001, lira(9_000), null))
        val month = Math.pow(1.001, 30.0) - 1
        assertEquals(400 * 30 / month, f.needed / 100.0, 1.0)
        assertEquals(50_000 * month / 400, f.days, 0.01)
        assertTrue(checkNotNull(f.months) in 22..25)
        assertNull(f.neededReal)
    }

    @Test fun `prices that rise faster than the fund make it never enough`() {
        assertEquals(Freedom.NEVER, Freedom.of(lira(1), lira(400), 0.0008, 0, 60.0)?.neededReal)
        val slow = checkNotNull(Freedom.of(lira(1), lira(400), 0.0012, lira(100), 20.0))
        assertTrue(checkNotNull(slow.neededReal) > slow.needed)
        assertNull(Freedom.of(lira(1), lira(400), null, 0, null))
    }

    @Test fun `without saving and without enough gain it is told as never`() {
        assertNull(Freedom.of(0, lira(400), 0.001, 0, null)?.months)
    }

    // ---- the outlook

    private val today = d("2026-12-22")
    private val spend = (1L..60L).map { e(today.minusDays(it), if (it % 7 == 0L) 900 else 300) }
    private val rent = Recurring(1, "Kira", Kind.FIXED, lira(11_000), "", 25, YearMonth.of(2026, 1), lastPosted = YearMonth.of(2026, 11))

    private fun pool(
        entries: List<Entry>,
        carried: Long,
        cycle: Cycle = Paydays.calendar(today),
        expected: List<Due> = emptyList(),
    ) = BudgetPool.compute(
        YearMonth.from(today),
        listOf(MainMoney.Total(Kind.INCOME, lira(carried))),
        entries.filter { YearMonth.from(it.date) == YearMonth.from(today) },
        listOf(rent),
        0,
        today,
        PoolPlan(cycle, expected = expected),
    )

    @Test fun `the card bill does not count as a day's habit`() {
        val bill = e(today.minusDays(10), 8_000, "Kredi Kartı")
        assertEquals(Outlooks.habit(spend, today), Outlooks.habit(spend + bill, today))
    }

    @Test fun `spending now lowers what is left a day and raises the risk`() {
        val p = pool(spend, 24_000)
        val now = Outlooks.of(p, spend, today)
        val then = Outlooks.of(p, spend, today, Trial(once = lira(3_000)))
        assertEquals(p.limit, now.perDay)
        assertEquals((now.perDay * 10 - lira(3_000)) / 9, then.perDay)
        assertTrue(checkNotNull(then.risk) > checkNotNull(now.risk))
    }

    @Test fun `once today's share is spent the daily number is what the other days can really have`() {
        val spent = listOf(e(today, 900))
        val now = Outlooks.of(pool(spent, 12_100), spent, today)
        assertEquals(10, now.daysLeft)
        assertEquals(lira(200) / 9, now.perDay)
        val little = listOf(e(today, 50))
        assertEquals(lira(1_100) / 10, Outlooks.of(pool(little, 12_100), little, today).perDay)
    }

    @Test fun `a sum tried out says what the page says once it is saved`() {
        val before = pool(emptyList(), 20_000)
        for (sum in listOf(500L, 900L, 3_000L, 9_000L)) {
            val saved = listOf(e(today, sum))
            val tried = Outlooks.of(before, emptyList(), today, Trial(once = lira(sum)))
            val then = Outlooks.of(pool(saved, 20_000), saved, today)
            assertEquals(then.perDay, tried.perDay)
            assertEquals(then.todayLeft, tried.todayLeft)
        }
    }

    @Test fun `going past today is allowed and only the other days pay for it`() {
        val inside = Outlooks.of(pool(emptyList(), 20_000), emptyList(), today, Trial(once = lira(500)))
        assertEquals(lira(900), inside.perDay)
        assertEquals(lira(400), inside.todayLeft)
        assertEquals(0, inside.over)
        val past = Outlooks.of(pool(emptyList(), 20_000), emptyList(), today, Trial(once = lira(3_600)))
        assertEquals(lira(2_700), past.over)
        assertEquals(lira(600), past.perDay)
        assertEquals(0, past.missing)
    }

    @Test fun `on the last day only what is still there can be spent`() {
        val spent = listOf(e(today, 300))
        val p = pool(spent, 20_000, Cycle(today.minusDays(5), today.plusDays(1)))
        assertEquals(p.balance - p.dues.sumOf { it.amount }, Outlooks.of(p, spent, today).perDay)
    }

    @Test fun `eating out less and paying the rent after payday both help`() {
        val p = pool(spend, 18_000)
        val base = Outlooks.of(p, spend, today)
        val less = Outlooks.of(p, spend, today, Trial(cut = mapOf("yemek" to 50)))
        val later = Outlooks.of(p, spend, today, Trial(later = setOf("Kira")))
        val end = checkNotNull(base.forecast).last.mid
        assertTrue(checkNotNull(less.forecast).last.mid > end)
        assertEquals(end + 11_000, checkNotNull(later.forecast).last.mid, 1.0)
        assertTrue(base.missing > 0 && later.missing == 0L)
    }

    @Test fun `the past line ends at today's balance`() {
        val p = pool(spend, 30_000)
        val past = Outlooks.past(p, spend, today)
        assertEquals(d("2026-12-01"), past.first().day)
        assertEquals(p.balance, past.last().balance)
        assertEquals(lira(30_000) - lira(900), past.first().balance)
    }

    @Test fun `a category is compared with the same days of earlier stretches`() {
        val old = (1L..3L).flatMap { m -> (1..20).map { e(d("2026-12-01").minusMonths(m).plusDays(it - 1L), 100, "Market") } }
        val now = (1..20).map { e(d("2026-12-01").plusDays(it - 1L), if (it > 10) 200 else 100, "Market") }
        val c = Categories.of(old + now, Paydays.calendar(today), d("2026-12-20"), mapOf("market" to lira(5_000))).single()
        assertEquals(CategoryUse("Market", lira(3_000), lira(2_000), lira(5_000)), c)
        assertEquals(lira(1_000), c.over)
        assertNull(Categories.of(now, Paydays.calendar(today), d("2026-12-20"), emptyMap()).single().usual)
    }

    // ---- a big purchase

    private fun life(balance: Long) =
        LifeMonth(
            lira(balance),
            DaySeries("habit", (1L..60L).associate { today.minusDays(it) to 300.0 }),
            lira(42_000),
            1,
            d("2027-01-01"),
            listOf(rent),
            8 to lira(5_400),
            lira(5_000),
        )

    @Test fun `cash that breaks the month loses to instalments that fit`() {
        val r = checkNotNull(Decisions.of(lira(12_000), 6, lira(13_200), life(16_000), today))
        val (cash, part, wait) = r.ways
        assertEquals(100, cash.risk)
        assertEquals(0, part.risk)
        assertEquals(lira(2_200), part.perMonth)
        assertNotNull(wait.on)
        assertTrue(checkNotNull(wait.on) >= d("2027-01-01"))
        assertEquals(0, wait.risk)
        assertEquals(Way.WAIT, r.best?.way)
        assertEquals(7, cash.points.size)
    }

    @Test fun `money that is there buys it at once`() {
        assertEquals(Way.CASH, Decisions.of(lira(12_000), 6, lira(13_200), life(80_000), today)?.best?.way)
    }

    @Test fun `what never fits within a year has no day`() {
        val r = checkNotNull(Decisions.of(lira(900_000), 6, lira(990_000), life(16_000), today))
        assertNull(r.ways[2].on)
        assertNull(r.best)
    }

    // ---- payments that come back

    @Test fun `a payment that comes back every month is found once, weekly shopping is not`() {
        val music = listOf("2026-10-12", "2026-11-12", "2026-12-12").map { e(d(it), 60, "Abonelik", "Spotify") }
        val market = (1L..9L).map { e(today.minusDays(it * 7), 600, "Market", "Migros") }
        val f = PaymentWatch.found(music + market, emptyList(), today).single()
        assertEquals(listOf("Spotify", lira(60), 12, 3), listOf(f.name, f.amount, f.day, f.times))
        val kept = Recurring(3, "Abonelik", Kind.FIXED, lira(60), "Spotify", 12, YearMonth.of(2026, 1))
        assertEquals(emptyList<FoundPayment>(), PaymentWatch.found(music, listOf(kept), today))
    }

    @Test fun `a dearer bill is noticed`() {
        val net = Recurring(4, "İnternet", Kind.FIXED, lira(480), "", 10, YearMonth.of(2026, 1))
        val bills = listOf(e(d("2026-11-10"), 480, "İnternet", kind = Kind.FIXED), e(d("2026-12-10"), 580, "İnternet", kind = Kind.FIXED))
        assertEquals(RaisedPayment(4, "İnternet", lira(480), lira(580)), PaymentWatch.raised(bills, listOf(net)).single())
        assertEquals(lira(1_200), PaymentWatch.raised(bills, listOf(net)).single().yearly)
        assertEquals(emptyList<RaisedPayment>(), PaymentWatch.raised(bills.take(1), listOf(net)))
        // The user took the new amount over: told once is enough.
        assertEquals(emptyList<RaisedPayment>(), PaymentWatch.raised(bills, listOf(net.copy(amount = lira(580)))))
    }

    // ---- the file

    @Test fun `the plan and the fund survive a restart, and a broken file is set aside`() {
        val file = folder.root.resolve("budget/money.json")
        val doc = MoneyDoc(payday = 1, fund = fund(FundMove(today, lira(5), id = 7)), plan = plan(12_000).saved(), facts = Facts(tax = Fact(17.5, today, "gib")))
        MoneyStore(file).update { doc }
        assertEquals(doc, MoneyStore(file).open())
        file.writeText("{")
        assertEquals(MoneyDoc(), MoneyStore(file).open())
        assertTrue(folder.root.resolve("budget/money.json.bak").isFile)
    }

    @Test fun `a number goes stale when nobody has checked it for weeks`() {
        assertTrue(Fact(17.5).stale(today))
        assertFalse(Fact(17.5, today.minusDays(10)).stale(today))
        assertTrue(Fact(17.5, today.minusDays(60)).stale(today))
    }
}
