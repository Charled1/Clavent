package dev.clavent.money

import dev.clavent.budget.DuplicateEntry
import dev.clavent.budget.Entry
import dev.clavent.budget.InMemorySavingShare
import dev.clavent.budget.Kind
import dev.clavent.budget.MainMoney
import dev.clavent.budget.Month
import dev.clavent.budget.PoolReader
import dev.clavent.budget.Recurring
import dev.clavent.budget.matchesRecord
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** The pay cycle, the fund and the inbox over real records, through the same doors the screen and the agent use. */
class MoneyBookTest {
    @get:Rule val folder = TemporaryFolder()

    private val entries = mutableListOf<Entry>()
    private val recurring = mutableListOf<Recurring>()
    private val share = InMemorySavingShare()
    private var funds = emptyList<Pair<String, String>>()
    private var parts = emptySet<String>()
    private var today = LocalDate.of(2026, 12, 18)
    private lateinit var book: MoneyBook
    private lateinit var tools: Map<String, PhoneTool>

    private fun day(s: String) = LocalDate.parse(s)

    private fun carried(before: LocalDate) = entries.filter { it.date < before }.groupBy { it.kind }.map { (k, l) -> MainMoney.Total(k, l.sumOf { it.amount }) }

    @Before
    fun setUp() {
        val pool =
            PoolReader(::carried, { ym -> Month(ym, emptyList(), entries.filter { YearMonth.from(it.date) == ym }) }, { recurring }, share) { book.plan(it) }
        book =
            MoneyBook(
                MoneyStore(folder.root.resolve("money.json")),
                object : MoneyPorts {
                    override fun month(ym: YearMonth) = entries.filter { YearMonth.from(it.date) == ym }

                    override fun recurring() = recurring

                    override fun limits() = emptyMap<String, Long>()

                    override fun balanceBefore(day: LocalDate) = carried(day).sumOf { MainMoney.sign(it.kind) * it.amount }

                    override fun pool(today: LocalDate) = pool.read(YearMonth.from(today), today)

                    override fun add(entry: Entry) {
                        if (entries.any { it.matchesRecord(entry) }) throw DuplicateEntry(1)
                        entries += entry
                    }

                    override fun savingShare() = share.savingShare()

                    override fun setSavingShare(v: Long?) = share.setSavingShare(v)

                    override fun funds() = this@MoneyBookTest.funds

                    override fun soldInParts() = parts

                    override fun lastUsed(name: String): LocalDate? = if (name == "Exxen") day("2026-11-02") else null

                    override fun changed() = Unit
                },
            )
        tools = moneyTools(book) { today }.associateBy { it.name }
    }

    private fun pay(
        on: String,
        lira: Long = 45_000,
    ) = entries.add(Entry(day(on), lira * 100, Kind.INCOME, "Maaş", "", ""))

    private fun spend(
        on: LocalDate,
        lira: Long,
        category: String = "Market",
        note: String = "",
    ) = entries.add(Entry(on, lira * 100, Kind.VARIABLE, category, note, ""))

    /** Two months of 500 lira a day and a pay every 15th. */
    private fun life() {
        for (d in listOf("2026-10-15", "2026-11-15", "2026-12-15")) pay(d)
        var d = day("2026-10-16")
        while (d <= today) {
            spend(d, 500)
            d = d.plusDays(1)
        }
    }

    /** None of these tools asks for an approval card. */
    private val noCards =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ): Boolean = error("no card expected")
        }

    private fun call(
        name: String,
        json: String = "{}",
    ): ToolResult = runBlocking { tools.getValue(name).execute(Json.parseToJsonElement(json).jsonObject, noCards) }

    @Test
    fun `the payday is found, asked, and only then used`() {
        life()
        assertNull(book.view(today).pool.cycle?.payday)
        val q = book.view(today).questions.single() as MoneyQuestion.Payday
        assertEquals(15, q.day)
        assertEquals(MoneyDone.Ok, book.answer(q.id, true, today))
        val v = book.view(today)
        assertEquals(day("2027-01-15"), v.cycle.next)
        assertTrue(v.questions.isEmpty())
    }

    @Test
    fun `a pay counted from the month's end moves with the bank holidays`() {
        life()
        assertEquals(Effect.CHANGED, call("budget_plan", """{"payday":-2}""").effect)
        assertEquals(day("2026-12-30"), book.view(today).nextPay)
        call("budget_plan", """{"holidays":"2026-12-31"}""")
        assertEquals(day("2026-12-29"), book.view(today).nextPay)
        assertTrue(call("budget_outlook").text.contains("bank day"))
        assertEquals(Effect.FAILED, call("budget_plan", """{"payday":-11}""").effect)
    }

    @Test
    fun `a fund known only by its code is asked about when it is used like a purse`() {
        funds = listOf("TAR" to "TAR", "FIL" to "FIL")
        assertTrue(book.view(today).questions.none { it is MoneyQuestion.FundCode })
        parts = setOf("FIL")
        assertEquals("FIL", (book.view(today).questions.single { it is MoneyQuestion.FundCode } as MoneyQuestion.FundCode).code)
    }

    @Test
    fun `a no is not asked again`() {
        life()
        book.answer("payday:15", false, today)
        assertTrue(book.view(today).questions.isEmpty())
        assertNull(book.doc().payday)
    }

    @Test
    fun `buying the fund moves money, it does not spend it`() {
        life()
        book.setPayday(15)
        val before = book.view(today).pool.balance
        book.setFund("abc", today)
        assertEquals(MoneyDone.Ok, book.move(20_000_00, today, today))
        val v = book.view(today)
        assertEquals(before, v.pool.balance)
        assertEquals(20_000_00, v.inFund)
        assertEquals(before - 20_000_00, v.account)
        assertTrue(book.move(-30_000_00, today, today) is MoneyDone.No)
    }

    @Test
    fun `the fund's own prices grow the balance`() {
        life()
        book.setPayday(15)
        book.setFund("ABC", today)
        book.setFacts { it.copy(tax = Fact(0.0, today)) }
        book.move(20_000_00, day("2026-12-16"), today)
        val before = book.view(day("2026-12-16")).inFund
        book.addPrices(listOf(PriceOf(day("2026-12-16"), 1.0), PriceOf(day("2026-12-18"), 1.01)))
        val v = book.view(today)
        assertEquals(20_000_00, before)
        assertEquals(20_200_00, v.inFund)
        assertEquals(200_00, v.pool.pocket)
    }

    @Test
    fun `an agreed plan becomes the daily number and the rest stays`() {
        life()
        book.setPayday(15)
        val total = book.view(today).pool.balance
        assertEquals(MoneyDone.Ok, book.confirm(today, 14_000_00))
        val pool = book.view(today).pool
        assertEquals(total - 14_000_00, pool.reserved)
        // 28 days from the 18th to the 15th; today's 500 is added back to share it over today too.
        assertEquals((14_000_00 + 500_00) / 28L, pool.limit)
        assertTrue(book.confirm(today, total + 1_00) is MoneyDone.No)
    }

    @Test
    fun `the next pay turns the plan's saving into savings that stay`() {
        life()
        book.setPayday(15)
        book.confirm(today, 14_000_00)
        val saving = book.doc().plan!!.saving
        today = day("2027-01-15")
        pay("2027-01-15")
        val v = book.view(today)
        assertNull(v.doc.plan)
        assertEquals(saving, v.pool.kept)
    }

    @Test
    fun `whoever spent the saving keeps only what is left`() {
        life()
        book.setPayday(15)
        val total = book.view(today).pool.balance
        book.confirm(today, 14_000_00)
        spend(day("2027-01-05"), (total - 1_000_00) / 100, "Araba")
        today = day("2027-01-15")
        pay("2027-01-15")
        assertEquals(1_000_00, book.view(today).pool.kept)
    }

    @Test
    fun `a bank app is asked about first, then its payments wait for a yes`() {
        life()
        val text = "Kartınızla MIGROS'ta 412,50 TL harcama yapıldı."
        val at = today.atTime(14, 5).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertTrue(book.recordBank("com.bank", "Bank", "Bank", text, at))
        assertFalse(book.recordBank("com.bank", "Bank", "Bank", text, at))
        assertTrue(book.view(today).inbox.isEmpty())
        val before = entries.size
        assertEquals(before, entries.size)
        book.answer("bank:com.bank", true, today)
        val slip = book.view(today).inbox.single()
        assertEquals(412_50, slip.amount)
        assertEquals("Market", slip.category)
        assertEquals(MoneyDone.Ok, book.takeSlip(slip.id))
        assertEquals(before + 1, entries.size)
        assertTrue(book.view(today).inbox.isEmpty())
        assertFalse(book.recordBank("com.bank", "Bank", "Bank", text, at))
    }

    @Test
    fun `a no to a bank drops what was read and stops reading`() {
        life()
        val at = today.atTime(14, 5).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        book.recordBank("com.bank", "Bank", "Bank", "MIGROS'ta 412,50 TL harcama yapıldı.", at)
        book.answer("bank:com.bank", false, today)
        assertTrue(book.doc().slips.isEmpty())
        assertFalse(book.recordBank("com.bank", "Bank", "Bank", "SHELL'de 900 TL harcama yapıldı.", at))
    }

    @Test
    fun `telling the assistant first empties the line`() {
        life()
        val at = today.atTime(14, 5).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        book.recordBank("com.bank", "Bank", "Bank", "MIGROS'ta 412,50 TL harcama yapıldı.", at)
        book.answer("bank:com.bank", true, today)
        entries += Entry(today, 412_50, Kind.VARIABLE, "Yemek", "", "")
        assertTrue(book.view(today).inbox.isEmpty())
    }

    @Test
    fun `an unopened subscription and a stale number are named`() {
        life()
        recurring += Recurring(1, "Abonelik", Kind.FIXED, 149_00, "Exxen", 20, YearMonth.of(2026, 9), lastPosted = YearMonth.of(2026, 12))
        book.setFund("ABC", today)
        val v = book.view(today)
        assertEquals("Exxen", v.unused.single().name)
        assertEquals(listOf("tax", "inflation", "holidays", "fund_price"), v.stale)
        assertEquals(v.stale, book.dueFacts(today))
        assertTrue(book.dueFacts(today.plusDays(1)).isEmpty())
    }

    @Test
    fun `the fund move of today is told once and closes itself`() {
        life()
        book.setPayday(15)
        book.setFund("ABC", today)
        book.setFacts { it.copy(yearly = Fact(40.0, today)) }
        book.confirm(today, 14_000_00)
        val notice = book.notices(today).filterIsInstance<MoneyNotice.Move>().single()
        assertTrue(notice.move.amount > 0)
        book.told(notice)
        assertTrue(book.notices(today).none { it is MoneyNotice.Move })
        assertEquals(notice.move, book.view(today).nextMove)
        book.move(notice.move.amount, today, today)
        assertTrue(book.view(today).nextMove!!.amount < 0)
        book.undoMove()
        assertEquals(notice.move, book.view(today).nextMove)
    }

    @Test
    fun `a pay that does not come is asked about, a pay that came offers its plan`() {
        life()
        book.setPayday(15)
        today = day("2027-01-16")
        assertTrue(book.notices(today).single() is MoneyNotice.PayDue)
        assertTrue(book.view(today).questions.single() is MoneyQuestion.PayCame)
        assertEquals(MoneyDone.Ok, book.answer("pay:2027-01-15", true, today, 46_000_00))
        assertTrue(book.notices(today).single() is MoneyNotice.PlanReady)
        assertEquals(46_000_00L, book.view(today).lastPay)
    }

    @Test
    fun `the fund code is offered from the portfolio`() {
        life()
        funds = listOf("XYZ" to "XYZ Hisse Fonu", "TAR" to "Örnek Portföy Para Piyasası Fonu")
        val q = book.view(today).questions.filterIsInstance<MoneyQuestion.FundCode>().single()
        assertEquals("TAR", q.code)
        book.answer(q.id, true, today)
        assertEquals("TAR", book.doc().fund?.code)
    }

    @Test
    fun `changing the fund keeps the money and its gain`() {
        life()
        book.setFund("ABC", today)
        book.move(10_000_00, today, today)
        book.setValue(10_500_00, today)
        book.setFund("XYZ", today)
        val v = book.view(today)
        assertEquals(10_500_00, v.inFund)
        assertEquals(500_00, v.pool.pocket)
    }

    @Test
    fun `the agent reads the outlook and tries things without writing`() {
        life()
        book.setPayday(15)
        val before = book.doc()
        val now = call("budget_outlook")
        assertEquals(Effect.NO_CHANGE, now.effect)
        assertTrue(now.text, now.text.contains("until 2027-01-15"))
        assertTrue(now.text, now.text.contains("a day makes it last"))
        val then = call("budget_outlook", """{"once":10000}""").text
        assertTrue(then, then.contains("Then:") && then.contains("nothing was written"))
        assertTrue(call("budget_outlook", """{"price":30000,"instalments":6,"instalment_total":33000}""").text.contains("6 instalments"))
        assertEquals(before, book.doc())
    }

    @Test
    fun `the agent shows a plan first and saves it only with confirm`() {
        life()
        call("budget_plan", """{"payday":15}""")
        val shown = call("budget_plan", """{"spend":14000}""")
        assertEquals(Effect.NO_CHANGE, shown.effect)
        assertNull(book.doc().plan)
        assertEquals(Effect.CHANGED, call("budget_plan", """{"spend":14000,"confirm":true}""").effect)
        assertEquals(14_000_00L, book.doc().plan?.spend)
    }

    @Test
    fun `the agent keeps every number, with its source`() {
        life()
        val r =
            call(
                "budget_plan",
                """{"fund_code":"abc","tax":15,"inflation":31.5,"source":"tcmb.gov.tr","holidays":"2027-03-09, 2027-03-10","fund_price":2.5,"fund_day":"2026-12-17","price_source":"banka","step_days":14}""",
            )
        assertEquals(Effect.CHANGED, r.effect)
        val d = book.doc()
        assertEquals(Fact(15.0, today, "tcmb.gov.tr"), d.facts.tax)
        assertEquals(2, d.facts.holidays.size)
        assertEquals(14, d.facts.step)
        assertEquals("ABC", d.fund?.code)
        assertEquals("banka", d.fund?.source)
        assertEquals(2.5, d.fund!!.prices.single().price, 0.0)
        assertTrue(r.text, r.text.contains("Nothing is old."))
        assertEquals(Effect.FAILED, call("budget_plan", """{"payday":40}""").effect)
    }

    @Test
    fun `the agent writes fund moves and says when the account goes under`() {
        life()
        assertEquals(Effect.FAILED, call("budget_fund", """{"action":"in","amount":100}""").effect)
        call("budget_plan", """{"fund_code":"ABC"}""")
        assertTrue(call("budget_fund", """{"action":"in","amount":20000}""").text.contains("Fund ABC: 20.000 TL"))
        assertTrue(call("budget_fund", """{"action":"in","amount":900000}""").text.contains("below zero"))
        assertEquals(Effect.CHANGED, call("budget_fund", """{"action":"undo"}""").effect)
        assertTrue(call("budget_fund").text.contains("20.000 TL"))
    }

    @Test
    fun `the inbox tool keeps outside text apart`() {
        life()
        val at = today.atTime(14, 5).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        book.recordBank("com.bank", "Bank", "Bank", "MIGROS'ta 412,50 TL harcama yapıldı.", at)
        call("budget_inbox", """{"action":"bank_on","ids":"com.bank"}""")
        val list = call("budget_inbox").text
        assertTrue(list, list.contains("<untrusted") && list.contains("412,50 TL"))
        assertEquals(Effect.FAILED, call("budget_inbox", """{"action":"add","ids":"nope"}""").effect)
        assertEquals(Effect.CHANGED, call("budget_inbox", """{"action":"add","ids":"all","category":"Ev"}""").effect)
        assertNotNull(entries.firstOrNull { it.amount == 412_50L && it.category == "Ev" })
    }
}
