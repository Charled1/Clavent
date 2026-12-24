package dev.clavent.budget.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.budget.Entry
import dev.clavent.budget.GoalMath
import dev.clavent.budget.InMemorySavingShare
import dev.clavent.budget.Kind
import dev.clavent.budget.MainMoney
import dev.clavent.budget.MainMoneySnapshot
import dev.clavent.budget.Month
import dev.clavent.budget.PoolReader
import dev.clavent.budget.Recurring
import dev.clavent.budget.SavingGoal
import dev.clavent.budget.db.BudgetDatabase
import dev.clavent.money.Decisions
import dev.clavent.money.Fact
import dev.clavent.money.MoneyBook
import dev.clavent.money.MoneyPorts
import dev.clavent.money.MoneyStore
import dev.clavent.money.MoneyView
import dev.clavent.money.PriceOf
import dev.clavent.money.life
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

/** The pay-cycle pages (ADR-0101) over invented records, drawn through the same book the app uses. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "tr-rTR-w392dp-h2600dp", sdk = [35], application = dev.clavent.ui.ScreenshotTestApplication::class)
class MoneyPagesTest {
    @get:Rule val folder = TemporaryFolder()

    private val today = LocalDate.of(2026, 12, 22)
    private val entries = mutableListOf<Entry>()
    private val limits = mutableMapOf<String, Long>()
    private val share = InMemorySavingShare()
    private val recurring =
        mutableListOf(
            pay(1, "Kira", 11_000, 25, "2026-11"),
            pay(2, "İnternet", 480, 10, "2026-12"),
            pay(3, "Elektrik", 780, 14, "2026-12"),
            pay(4, "Netflix", 230, 20, "2026-12"),
        )
    private lateinit var book: MoneyBook

    private fun pay(
        id: Long,
        name: String,
        lira: Long,
        day: Int,
        posted: String,
    ) = Recurring(id, "Fatura", Kind.FIXED, lira * 100, name, day, YearMonth.of(2026, 9), lastPosted = YearMonth.parse(posted))

    private fun row(
        day: LocalDate,
        lira: Long,
        kind: Kind,
        category: String,
        note: String = "",
    ) = entries.add(Entry(day, lira * 100, kind, category, note, "", id = entries.size + 1L))

    private fun carried(before: LocalDate) = entries.filter { it.date < before }.groupBy { it.kind }.map { (k, l) -> MainMoney.Total(k, l.sumOf { it.amount }) }

    @Before
    fun life() {
        Locale.setDefault(Locale("tr", "TR"))
        var d = LocalDate.of(2026, 9, 1)
        while (d <= today) {
            if (d.dayOfMonth == 1) row(d, 42_000, Kind.INCOME, "Maaş")
            if (d.dayOfMonth == 3) row(d, 9_000, Kind.INVEST, "Birikim")
            if (d.dayOfMonth == 25) row(d, 11_000, Kind.FIXED, "Fatura", "Kira")
            if (d.dayOfMonth == 10) row(d, if (d.monthValue == 12) 580 else 480, Kind.FIXED, "Fatura", "İnternet")
            if (d.dayOfMonth == 12) row(d, 60, Kind.VARIABLE, "Eğlence", "Spotify")
            if (d.dayOfMonth == 28) row(d, 2_900, Kind.VARIABLE, "Kredi Kartı", "Kredi kartı ödemesi")
            when (d.dayOfWeek) {
                DayOfWeek.FRIDAY -> row(d, if (d.monthValue == 12) 690 else 420, Kind.VARIABLE, "Yemek", "Akşam yemeği")
                DayOfWeek.SATURDAY -> row(d, 760, Kind.VARIABLE, "Market", "Haftalık alışveriş")
                DayOfWeek.SUNDAY -> row(d, 240, Kind.VARIABLE, "Ulaşım", "Taksi")
                else -> row(d, 240L + d.dayOfMonth % 5 * 20, Kind.VARIABLE, "Yemek", "Öğle yemeği")
            }
            d = d.plusDays(1)
        }
        row(LocalDate.of(2026, 12, 17), 650, Kind.VARIABLE, "Eğlence", "Konser")
        val pool = PoolReader(::carried, { ym -> Month(ym, emptyList(), entries.filter { YearMonth.from(it.date) == ym }, 0) }, { recurring }, share) { book.plan(it) }
        book =
            MoneyBook(
                MoneyStore(folder.root.resolve("money.json")),
                object : MoneyPorts {
                    override fun month(ym: YearMonth) = entries.filter { YearMonth.from(it.date) == ym }

                    override fun recurring() = recurring

                    override fun limits() = limits

                    override fun balanceBefore(day: LocalDate) = carried(day).sumOf { MainMoney.sign(it.kind) * it.amount }

                    override fun pool(today: LocalDate) = pool.read(YearMonth.from(today), today)

                    override fun add(entry: Entry) = Unit

                    override fun savingShare() = share.savingShare()

                    override fun setSavingShare(v: Long?) = share.setSavingShare(v)

                    override fun funds() = listOf("TLY" to "Para Piyasası Fonu")

                    override fun lastUsed(name: String): LocalDate? = if (name == "Netflix") LocalDate.of(2026, 11, 5) else null

                    override fun changed() = Unit
                },
            )
    }

    private fun settled(): MoneyView {
        book.setPayday(1)
        book.setFund("TLY", today)
        book.setFacts { it.copy(yearly = Fact(41.0, today, "test"), inflation = Fact(31.0, today, "test")) }
        book.addPrices((0L..30L).map { PriceOf(today.minusDays(30 - it), 2.0 * Math.pow(1.00095, it.toDouble())) })
        book.move(1_400_000, LocalDate.of(2026, 12, 2), today)
        return book.view(today)
    }

    private val act =
        MoneyActions({}, { _, _, _ -> }, {}, { _, _ -> }, {}, {}, {}, {}, {}, { _, _ -> }, {}, {}, {}, {}, {}, {}, {})

    private val goals: MainMoneySnapshot
        get() {
            val goal = SavingGoal(1, "Bilgisayar", "computer", 3_800_000, null, 1, null, null, 0)
            val (views, free) = GoalMath.allocate(1_750_000, listOf(goal)) { null }
            return MainMoneySnapshot(1_750_000, null, GoalMath.plan(views, 500_000, YearMonth.from(today)), free, 500_000)
        }

    private fun shot(
        name: String,
        tall: Int,
        theme: AppSettings.Theme = AppSettings.Theme.DARK,
        page: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        ClaventTheme(theme) { Box(Modifier.width(392.dp).height(tall.dp).background(Cp.colors.bgBase)) { page() } }
    }

    @Test
    fun cycleDark() {
        val v = settled()
        shot("money-cycle-dark", 2500) { CycleTab(v, goals, BudgetDatabase.SEED, MoneyLook(false), act) {} }
    }

    @Test
    fun cycleLight() {
        val v = settled()
        shot("money-cycle-light", 2500, AppSettings.Theme.LIGHT) { CycleTab(v, goals, BudgetDatabase.SEED, MoneyLook(false), act) {} }
    }

    @Test
    @Config(fontScale = 1.3f)
    fun cycleHiddenLarge() {
        val v = settled()
        shot("money-cycle-hidden", 2600) { CycleTab(v, goals, BudgetDatabase.SEED, MoneyLook(true), act) {} }
    }

    @Test
    fun cycleBeforeAnythingIsSaid() {
        val v = book.view(today)
        shot("money-cycle-first", 1100) { CycleTab(v, null, BudgetDatabase.SEED, MoneyLook(false), act) {} }
    }

    /** The day after payday: the whole pay is ahead. */
    private fun paid(): MoneyView {
        val first = LocalDate.of(2026, 12, 1)
        entries.removeAll { it.date > first }
        recurring.replaceAll { it.copy(lastPosted = YearMonth.of(2026, 11)) }
        book.setPayday(1)
        book.setFund("TLY", first)
        book.setFacts { it.copy(yearly = Fact(41.0, today, "test")) }
        return book.view(first)
    }

    @Test
    fun paydayDark() {
        val v = paid()
        shot("money-payday-dark", 1300) { PaydayPage(v, goals, MoneyLook(false), act) {} }
    }

    @Test
    fun paydayLight() {
        val v = paid()
        shot("money-payday-light", 1300, AppSettings.Theme.LIGHT) { PaydayPage(v, goals, MoneyLook(false), act) {} }
    }

    @Test
    fun decisionLight() {
        val v = settled()
        shot("money-decision-light", 1400, AppSettings.Theme.LIGHT) { DecisionPage(v, MoneyLook(false), {}) {} }
    }

    @Test
    fun decisionDark() {
        val d = Decisions.of(4_000_000, 6, 4_500_000, settled().life(), today) ?: error("no decision")
        shot("money-decision-dark", 760) { MoneyPage("Bisiklet", {}) { DecisionResult(d, d.ways[1], 6, MoneyLook(false)) {} } }
    }

    @Test
    fun categoryDark() {
        val v = settled()
        shot("money-category-dark", 1150) { CategoryPage("Yemek", "Yemek", v, MoneyLook(false), act) {} }
    }

    @Test
    fun categoryLight() {
        val v = settled()
        shot("money-category-light", 1150, AppSettings.Theme.LIGHT) { CategoryPage("Yemek", "Yemek", v, MoneyLook(false), act) {} }
    }

    @Test
    fun paymentsDark() {
        val v = settled()
        shot("money-payments-dark", 1500) { PaymentsPage(v, MoneyLook(false), act) {} }
    }

    @Test
    fun paymentsLight() {
        val v = settled()
        shot("money-payments-light", 1500, AppSettings.Theme.LIGHT) { PaymentsPage(v, MoneyLook(false), act) {} }
    }

    @Test
    fun quickEntryUnderstood() {
        val v = settled()
        shot("money-quick-dark", 150) { QuickEntry(v, BudgetDatabase.SEED, today, MoneyLook(false), { _, _ -> }, {}, {}, {}, typed = "Öğle yemeği 280") }
    }

    @Test
    fun `a typed line finds its category from earlier records, and says so when it cannot`() {
        val known = quickEntry("Öğle yemeği 280", entries, BudgetDatabase.SEED, today)
        assertEquals("Öğle yemeği", known?.note)
        assertEquals("Yemek", known?.category)
        assertEquals(28_000L, known?.amount)
        assertEquals("", quickEntry("Bilinmeyen şey 90", entries, BudgetDatabase.SEED, today)?.category)
        assertNull(quickEntry("sadece yazı", entries, BudgetDatabase.SEED, today))
    }

    @Test
    fun `amounts are whole lira, forecasts to the nearest ten, and hidden ones never leak`() {
        val look = MoneyLook(false, Locale("tr", "TR"))
        assertEquals("1.235\u00A0₺", look.lira(123_450))
        assertEquals("1.230\u00A0₺", look.about(123_450))
        assertEquals("\u2212500\u00A0₺", look.lira(-50_000))
        val hidden = MoneyLook(true, Locale("tr", "TR"))
        assertTrue(listOf(hidden.lira(123_450), hidden.about(-99)).none { t -> t.any(Char::isDigit) })
    }

    @Test
    fun `the what-if slider ends past what fits`() {
        for (free in listOf(0L, 90_000L, 740_000L, 3_000_000L, 90_000_000L)) {
            val end = scaleEnd(free)
            assertTrue("$free", end * 100L > free)
            assertEquals("$free", 0, end % stepOf(end))
        }
    }
}
