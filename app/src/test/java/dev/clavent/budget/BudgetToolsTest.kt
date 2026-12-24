package dev.clavent.budget

import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.YearMonth

class BudgetToolsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val nov = YearMonth.of(2026, 11)
    private val today = LocalDate.of(2026, 11, 14)
    private val dir by lazy { tmp.newFolder("Bütçe") }
    private val bf by lazy { BudgetFile({ dir }) }
    private var changes = 0
    private val tools by lazy {
        budgetTools(
            bf,
            { today },
            { changes++ },
        ) { folder -> "Bütçe klasörüne yazılamıyor: $folder. Ekran hafızası klasörünü Ayarlar'dan kontrol et." }.associateBy { it.name }
    }
    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ) = true
        }
    private val plan =
        listOf(
            PlanRow("Maaş", Kind.INCOME, Money.lira(45000)),
            PlanRow("Kira", Kind.FIXED, Money.lira(15000)),
            PlanRow("Elektrik", Kind.FIXED, Money.lira(600)),
            PlanRow("Birikim", Kind.SAVING, Money.lira(4500)),
        )

    private fun e(
        day: Int,
        amount: Long,
        cat: String = "Market",
    ) = Entry(LocalDate.of(2026, 11, day), Money.lira(amount), Kind.VARIABLE, cat, "", "")

    private fun call(
        name: String,
        json: String,
    ): ToolResult = runBlocking { (tools.getValue(name) as PhoneTool).execute(Json.parseToJsonElement(json).jsonObject, ctx) }

    private fun seed() = bf.update(nov) { it.copy(plan = plan, entries = listOf(e(3, 5000), e(10, 4000))) }

    @Test fun transferIsNeutralAndDecliningAnExactRepeatDoesNotChangeTheStore() {
        val json = """{"amount":"1.000,25","kind":"transfer","category":"Hesaplar arası","note":"A → B"}"""
        val saved = call("budget_add", json)
        assertEquals(dev.clavent.mcp.Verification.VERIFIED, saved.verification)
        val decline = object : ToolContext {
            override suspend fun requestApproval(title: String, detail: String) = false
        }
        val result = runBlocking { tools.getValue("budget_add").execute(Json.parseToJsonElement(json).jsonObject, decline) }
        assertEquals(Effect.NEEDS_USER, result.effect)
        assertEquals(1, changes)
        assertEquals(Kind.TRANSFER, bf.read(nov).entries.single().kind)
        assertEquals(0, MainMoney.sign(Kind.TRANSFER))
    }

    @Test fun add_variable_reports_today_left() {
        seed()
        bf.update(nov) { it.copy(entries = it.entries + Entry(LocalDate.of(2026, 11, 1), Money.lira(45000), Kind.INCOME, "Maaş", "", "")) }
        val r = call("budget_add", """{"amount":"450","kind":"değişken","category":"Market","note":"Migros"}""")
        assertEquals(Effect.CHANGED, r.effect)
        // pool: 45.000 − 9.000 = 36.000 free over 17 days → 2.117,64 a day; 450 spent today
        assertTrue(r.text, r.text.contains("Bugün kalan: 1.667,64 TL"))
        assertTrue(r.text, r.text.contains("günlük 2.117,64 TL"))
        assertEquals(4, bf.read(nov).entries.size)
        assertEquals(1, changes)
    }

    @Test fun budgetInvestEntryHintsTrade() {
        seed()
        val r = call("budget_add", """{"amount":"3000","kind":"yatırım","category":"Yatırım"}""")
        assertTrue(r.text, r.text.contains("portfolio_add_trade") && r.text.contains("entry_id"))
        val plain = call("budget_add", """{"amount":"450","kind":"değişken","category":"Market"}""")
        assertTrue(!plain.text.contains("portfolio_add_trade"))
    }

    @Test fun add_goes_to_month_of_date() {
        seed()
        call("budget_add", """{"amount":120,"kind":"değişken","category":"Yemek","date":"2026-10-31"}""")
        assertEquals(listOf(LocalDate.of(2026, 10, 31)), bf.read(YearMonth.of(2026, 10)).entries.map { it.date })
        assertEquals(2, bf.read(nov).entries.size)
    }

    @Test fun add_fixed_leaves_the_old_plan_alone() {
        seed()
        val r = call("budget_add", """{"amount":"230","kind":"sabit","category":"Netflix"}""")
        assertFalse(r.text, r.text.contains("Plan"))
        assertEquals(plan, bf.read(nov).plan)
    }

    @Test fun add_without_any_money_is_over_for_today() {
        val r = call("budget_add", """{"amount":"450","kind":"değişken","category":"Market"}""")
        assertFalse(r.text, r.text.contains("gelir"))
        assertTrue(r.text, r.text.contains("Bugün aşıldı: 450 TL"))
        assertTrue(r.text, r.text.contains("Ay sonuna yetmiyor: 450 TL"))
    }

    @Test fun add_rejects_bad_amount() {
        val r = runCatching { call("budget_add", """{"amount":"çok","kind":"değişken","category":"Market"}""") }
        assertTrue(r.isFailure)
    }

    @Test fun edit_refuses_when_amount_changed() {
        seed()
        val before = File(dir, "2026-11.md").readText()
        val r = call("budget_edit", """{"month":"2026-11","index":1,"expected_amount":999,"amount":10}""")
        assertTrue(r.text, r.text.contains("Kayıt değişmiş"))
        assertEquals(before, File(dir, "2026-11.md").readText())
    }

    @Test fun edit_changes_fields() {
        seed()
        call("budget_edit", """{"month":"2026-11","index":2,"expected_amount":4000,"amount":"3.500","category":"Giyim"}""")
        assertEquals(e(10, 3500, "Giyim"), bf.read(nov).entries[1])
    }

    @Test fun remove_by_index() {
        seed()
        val r = call("budget_remove", """{"month":"2026-11","index":1,"expected_amount":5000}""")
        assertEquals(Effect.CHANGED, r.effect)
        assertEquals(listOf(e(10, 4000)), bf.read(nov).entries)
    }

    @Test fun status_without_records_says_how_to_start() {
        val r = call("budget_status", "{}")
        assertTrue(r.text, r.text.contains("Henüz kayıt yok"))
    }

    @Test fun edit_unknown_month_creates_nothing() {
        seed()
        val r = call("budget_edit", """{"month":"2027-01","index":1,"expected_amount":5000,"amount":10}""")
        assertTrue(r.text, r.text.contains("Böyle bir kayıt yok"))
        assertFalse(File(dir, "2027-01.md").exists())
    }

    @Test fun json_number_amount_is_not_read_as_thousands() {
        seed()
        call("budget_add", """{"amount":12.5,"kind":"değişken","category":"Kahve"}""")
        assertEquals(1250L, bf.read(nov).entries.last().amount)
    }

    @Test fun amount_accepts_json_decimal_as_kurus() {
        call("budget_add", """{"amount":1250.5,"kind":"değişken","category":"Kahve"}""")
        assertEquals(125050L, bf.read(nov).entries.last().amount)
        call("budget_add", """{"amount":"1.250,50","kind":"değişken","category":"Kahve"}""")
        assertEquals(125050L, bf.read(nov).entries.last().amount)
        assertTrue(runCatching { call("budget_add", """{"amount":0,"kind":"değişken","category":"Kahve"}""") }.isFailure)
    }

    @Test fun status_counts_unreadable() {
        seed()
        val f = File(dir, "2026-11.md")
        f.writeText(f.readText().replace("| 2026-11-03", "| 2026-11-04 | ? | değişken | x | | |\n| 2026-11-03"))
        val r = call("budget_status", "{}")
        assertTrue(r.text, r.text.contains("Okunamayan satır: 1"))
        assertTrue(r.text, r.text.contains("#1 2026-11-03 5.000 Market (değişken)"))
        assertTrue(r.text, r.text.contains("<untrusted"))
    }

    @Test fun unwritable_vault_fails_clearly() {
        val blocker = tmp.newFile("dosya")
        val broken =
            budgetTools(
                BudgetFile({ File(blocker, "Bütçe") }),
                { today },
            ) { folder -> "Bütçe klasörüne yazılamıyor: $folder. Ekran hafızası klasörünü Ayarlar'dan kontrol et." }
                .single { it.name == "budget_add" }
        val r =
            runBlocking { broken.execute(Json.parseToJsonElement("""{"amount":"1","kind":"değişken","category":"x"}""").jsonObject, ctx) }
        assertEquals(Effect.FAILED, r.effect)
        assertTrue(r.text, r.text.contains("Bütçe klasörüne yazılamıyor"))
    }

    /** Keeps whole entries (the Markdown note has no source column). */
    private class MemoryStore : BudgetStore {
        var month = Month(YearMonth.of(2026, 11), emptyList(), emptyList(), 0)

        override fun folder(): File? = null

        override fun exists(ym: YearMonth) = true

        override fun read(ym: YearMonth) = month

        override fun update(
            ym: YearMonth,
            change: (Month) -> Month,
        ) = change(month).also { month = it }
    }

    private fun callOn(
        store: BudgetStore,
        json: String,
    ) = runBlocking {
        (budgetTools(store, { today }) { "fail" }.first { it.name == "budget_add" } as PhoneTool)
            .execute(Json.parseToJsonElement(json).jsonObject, ctx)
    }

    @Test fun receiptSourceIsStored() {
        val store = MemoryStore()
        callOn(store, """{"amount":120,"kind":"değişken","category":"Market","source":"receipt"}""")
        assertEquals(EntrySource.RECEIPT, store.month.entries.single().source)
    }

    @Test fun missingSourceDefaultsToChat() {
        val store = MemoryStore()
        callOn(store, """{"amount":120,"kind":"değişken","category":"Market"}""")
        assertEquals(EntrySource.CHAT, store.month.entries.single().source)
    }

    private fun statusWith(line: String?) =
        runBlocking {
            (budgetTools(bf, { today }, mainLine = { line }) { "fail" }.first { it.name == "budget_status" } as PhoneTool)
                .execute(Json.parseToJsonElement("{}").jsonObject, ctx)
        }

    @Test fun statusCarriesTheMainBalanceLineWithOrWithoutRecords() {
        assertTrue(statusWith("Ana para: 23.480 TL").text.contains("Ana para: 23.480 TL"))
        seed()
        val r = statusWith("Ana para: 23.480 TL")
        assertTrue(r.text, r.text.contains("Ana para: 23.480 TL"))
        assertFalse(statusWith(null).text.contains("23.480"))
    }

    @Test fun addDescriptionTellsCardPaymentsApartFromCardPurchases() {
        val d = (tools.getValue("budget_add") as PhoneTool).description
        assertTrue(d, d.contains("Kart ödemesi"))
    }
}
