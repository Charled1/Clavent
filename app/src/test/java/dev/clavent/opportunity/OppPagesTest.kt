package dev.clavent.opportunity

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.opportunity.ui.HowPage
import dev.clavent.opportunity.ui.IdeaPage
import dev.clavent.opportunity.ui.LedgerPage
import dev.clavent.opportunity.ui.OppActions
import dev.clavent.opportunity.ui.OppUi
import dev.clavent.opportunity.ui.OverPage
import dev.clavent.opportunity.ui.StartPage
import dev.clavent.opportunity.ui.TrialPage
import dev.clavent.opportunity.ui.WeekPage
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.page
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

/** The opportunity corner's pages: what speaks for and against an idea stands side by side (ADR-0112). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "tr-rTR-w392dp-h2600dp", sdk = [35], application = ScreenshotTestApplication::class)
class OppPagesTest {
    @get:Rule val folder = TemporaryFolder()

    // A Monday.
    private val today = LocalDate.of(2027, 3, 1)
    private val now = today.atTime(8, 10).toInstant(ZoneOffset.UTC).toEpochMilli()
    private val corner by lazy { Corner(OppStore(folder.root), { now }, { ZoneOffset.UTC }) }
    private val screen = ComposeRenderHarness()

    @Before
    fun setUp() = Locale.setDefault(Locale("tr", "TR"))

    @After
    fun tearDown() = screen.dispose()

    private fun proof(
        text: String,
        host: String,
        kind: SourceKind,
        day: LocalDate = LocalDate.of(2027, 2, 11),
    ) = Proof(text, "https://$host/x", "", kind, day)

    private val worth =
        Idea(
            "a",
            "Daire teslim tutanağı",
            "Kiracı girerken ve çıkarken evin halini yazan, fotoğraf yeri hazır iki sayfa.",
            listOf(
                proof("Kiracı, eve girerken dolduracağı bir örnek arıyor", "forum.example", SourceKind.FORUM),
                proof("Evi teslim ederken neyi yazacağını soranlar var", "sorular.example", SourceKind.FORUM, LocalDate.of(2027, 1, 20)),
                proof("Tutanak yapmadığı için depozitosunu alamayan biri anlatıyor", "social.example", SourceKind.SOCIAL),
            ),
            listOf(proof("Benzeri 90 ₺'ye satılıyor", "shop.example", SourceKind.SHOP, LocalDate.of(2027, 2, 28))),
            Way.THREADS,
            hands = 0.5,
            desk = 2.0,
            money = 0,
            foundOn = today,
            state = IdeaState.READY,
            against =
                listOf(
                    Against("Aramada çıkan ilk on örneğin yedisi bedava", "https://arama.example/y"),
                    Against("İnsana yılda bir kez lazım olur, aynı kişi geri gelmez"),
                    Against("Satan site kaç tane satmış?", unknown = true),
                ),
        )

    private val thin =
        worth.copy(
            id = "b",
            title = "Kahve makinesi bakım takvimi",
            what = "Hangi ay neyin temizleneceğini gösteren tek sayfalık çizelge.",
            money = 120,
            hands = 0.0,
            askers = worth.askers.take(1),
            against =
                listOf(
                    Against("Üreticiler aynı takvimi kutuda veriyor"),
                    Against("Soranların çoğu tamirci arıyor"),
                    Against("Uygulaması bedava var"),
                    Against("Yılda kaç kişi arıyor?", unknown = true),
                ),
        )

    private val gone =
        listOf(
            Dropped("Yapay zekâ ile her gün beş kısa video", "YouTube şablonla çoğaltılan videoya para vermiyor", today),
            Dropped("TikTok'ta izlenme başına kazanmak", "Ödül programı sekiz ülkede açık, Türkiye yok", today),
            Dropped("Sınav soruları kanalı", "", today, Barred.OTHERS_WORK),
            Dropped("Hazır mağaza açmak", "", today, Barred.MONEY),
            Dropped("Takipçi satışı", "", today, Barred.PLATFORM),
        )

    private val looked = listOf(Look("s", LookKind.SEARCH, now, LookState.DONE, 24, 41_400), Look("c", LookKind.COUNTER, now, LookState.DONE, 10, 300))
    private val week =
        OppDoc(
            on = true,
            topics = listOf("apartman işleri", "kahve"),
            startedOn = today.minusDays(20),
            ideas = listOf(thin, worth),
            dropped = gone,
            looks = looked,
            wishes = listOf("Otoparkta boş yerleri kiraya vermek"),
        )

    private val plan by lazy { corner.plan(week, worth) }

    private fun time(
        hours: Double,
        day: LocalDate,
        by: LineBy = LineBy.PAGE,
    ) = Line("t$day", LineKind.TIME, (hours * 3_600).toLong(), "", day, by)

    private fun ran(
        id: String,
        title: String,
        from: LocalDate,
        days: Long,
        state: TrialState,
        end: TrialEnd,
        came: Int,
        vararg lines: Line,
    ) = Trial(id, plan.copy(title = title), from, from.plusDays(13), state, endedOn = from.plusDays(days), end = end, counts = listOf(Count(from.plusDays(days), 460, came)), lines = lines.toList())

    /** Day nine: five came, 265 saw it. */
    private val running by lazy {
        val from = today.minusDays(8)
        Trial(
            "t",
            plan,
            from,
            from.plusDays(13),
            counts = listOf(Count(from.plusDays(2), 70, 1), Count(from.plusDays(5), 180, 3), Count(from.plusDays(8), 265, 5)),
            lines =
                listOf(
                    time(0.75, from),
                    time(0.5, from.plusDays(3)),
                    Line("m", LineKind.SPENT, 3_000, "Yazı tipi", from.plusDays(4), LineBy.HAND),
                    time(0.25, from.plusDays(7)),
                ),
            posts =
                listOf(
                    Post("p1", "Eski yazı", PostState.SHARED, from),
                    Post(
                        "p2",
                        "Evden çıkarken depozitoyu geri almanın en kolay yolu, girerken duvarların fotoğrafını çekmek.\n\nSiz girerken neyi yazmadığınıza pişman oldunuz?",
                        PostState.READY,
                        today,
                    ),
                ),
        )
    }

    private val past by lazy {
        listOf(
            ran(
                "x", "Sınav takvimi",
                today.minusDays(
                    60,
                ),
                13, TrialState.FAILED, TrialEnd.DAYS, 3, time(1.0, today.minusDays(58)), Line("a", LineKind.SPENT, 4_500, "Baskı", today.minusDays(55), LineBy.HAND), time(1.5, today.minusDays(50)),
            ),
            ran("y", "Apartman duyuruları", today.minusDays(40), 6, TrialState.FAILED, TrialEnd.HOURS, 2, time(2.5, today.minusDays(39)), time(1.5, today.minusDays(35))),
            ran(
                "z", "Bütçe tablosu",
                today.minusDays(
                    25,
                ),
                13, TrialState.PASSED, TrialEnd.DAYS, 11,
                time(
                    1.0,
                    today.minusDays(24),
                ),
                Line("e", LineKind.EARNED, 18_000, "Satış", today.minusDays(15), LineBy.BUDGET, 7), time(0.5, today.minusDays(14)),
            ),
        )
    }

    private val trying by lazy { week.copy(trials = past + running) }

    private fun ui(
        doc: OppDoc,
        halt: Halt? = null,
    ) = OppUi(doc, corner, halt)

    private fun shot(
        name: String,
        tall: Int,
        theme: AppSettings.Theme = AppSettings.Theme.DARK,
        wide: Int = 392,
        page: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/opp-$name.png")) {
        ClaventTheme(theme) { Box(Modifier.width(wide.dp).height(tall.dp).page()) { page() } }
    }

    private fun text(page: @Composable () -> Unit): String = screen.allTexts(screen.render { ClaventTheme(AppSettings.Theme.DARK) { page() } }).joinToString("\n")

    @Test
    fun shots() {
        shot("start", 860) { StartPage(OppDoc(), OppActions()) }
        shot("week", 1500) { WeekPage(ui(week), OppActions()) }
        shot("week-light", 1500, AppSettings.Theme.LIGHT) { WeekPage(ui(week), OppActions()) }
        shot("first", 620) { WeekPage(ui(OppDoc(on = true, startedOn = today)), OppActions()) }
        shot("wait", 620) { WeekPage(ui(OppDoc(on = true, startedOn = today, wanted = true), Halt("Modelin anahtarı yok.", true)), OppActions()) }
        shot("idea", 1300) { IdeaPage(worth, ui(week), OppActions()) }
        shot("idea-thin", 1000, AppSettings.Theme.LIGHT) { IdeaPage(thin, ui(week), OppActions()) }
        shot("trial", 1900) { TrialPage(running, ui(trying), OppActions()) }
        shot("trial-light", 1900, AppSettings.Theme.LIGHT) { TrialPage(running, ui(trying), OppActions()) }
        shot("trial-new", 1500) { TrialPage(running.copy(startedOn = today, lastDay = today.plusDays(13), counts = emptyList(), lines = emptyList(), posts = emptyList()), ui(trying), OppActions()) }
        shot("ledger", 1150) { LedgerPage(ui(trying), OppActions()) }
        shot("ledger-light", 1150, AppSettings.Theme.LIGHT) { LedgerPage(ui(trying), OppActions()) }
        shot("over", 1050) { OverPage(past[1], ui(trying), OppActions()) }
        shot("over-passed", 1050, AppSettings.Theme.LIGHT) { OverPage(past[2], ui(trying), OppActions()) }
        shot("rest", 1200) { WeekPage(ui(trying.copy(on = false, rest = true, trials = past)), OppActions()) }
        shot("how", 1200) { HowPage(ui(week), OppActions()) }
    }

    @Test
    @Config(qualifiers = "tr-rTR-w320dp-h2600dp", fontScale = 1.5f)
    fun large() {
        shot("week-large", 2300, wide = 320) { WeekPage(ui(week), OppActions()) }
        shot("trial-large", 2600, wide = 320) { TrialPage(running, ui(trying), OppActions()) }
        shot("ledger-large", 2000, wide = 320) { LedgerPage(ui(trying), OppActions()) }
    }

    @Test
    fun `the week says what is left, what is worth a trial and what it read`() {
        val said = text { WeekPage(ui(week), OppActions()) }
        assertTrue(said, "2 fikir kaldı. Yalnız 1 tanesi denemeye değer." in said)
        assertTrue(said, "34 sayfa okudum. 5 fikri eledim." in said)
        assertTrue(said, "Başkasının içeriğini kullanır" in said)
        assertEquals("the one worth a trial comes first", listOf("a", "b"), ui(week).ideas.map(Idea::id))
    }

    @Test
    fun `an idea without its other side is never shown as one`() {
        val said = text { WeekPage(ui(week.copy(ideas = listOf(worth.copy(state = IdeaState.FOUND)))), OppActions()) }
        assertFalse(said, worth.title in said)
    }

    @Test
    fun `a look that cannot run says why and never looks like an empty week`() {
        val waits = OppDoc(on = true, startedOn = today, wanted = true)
        val said = text { WeekPage(ui(waits, Halt("Modelin anahtarı yok.", true)), OppActions()) }
        assertTrue(said, "Modelin anahtarı yok." in said && "Model ayarları" in said)
        assertFalse(said, "bulamadım" in said)
        assertFalse("a look is asked for once", ui(waits).may)
    }

    @Test
    fun `the marks of a trial are read before it starts`() {
        val said = text { IdeaPage(worth, ui(week), OppActions()) }
        assertTrue(said, "En az 400 kez görülür ve 8 yeni kişi takip ederse sürdürürüm" in said)
        assertTrue(said, "250" in said && "4 saat dolarsa" in said)
        assertTrue(said, "Bu fikri dene" in said)
        val busy = text { IdeaPage(worth, ui(trying), OppActions()) }
        assertTrue(busy, "Aynı anda tek deneme" in busy)
    }

    @Test
    fun `a running trial says where it stands and never promises`() {
        val said = text { TrialPage(running, ui(trying), OppActions()) }
        assertTrue(said, "9. gün. 5 kişi geldi, 8 gerekiyor." in said)
        assertTrue(said, "Böyle giderse son gün 7 olur ve bırakırım. Kararı yine de son gün veririm." in said)
        assertTrue(said, "265 / 400" in said)
        assertTrue(said, "Ben paylaşamam" in said)
    }

    @Test
    fun `the ledger's lines add up and the unknown is not a zero`() {
        val said = text { LedgerPage(ui(trying), OppActions()) }
        // 180 came in, 75 went out; nine and a half hours at 125.
        assertTrue(said, "Cebine 105\u00a0₺ girdi. Saatlerini sayınca 1.083\u00a0₺ eksideyiz." in said)
        assertTrue(said, "\u22121.082,50\u00a0₺" in said)
        assertTrue(said, "bilinmiyor" in said)
        assertTrue(said, "9 saat 30 dakika emeğin" in said)
    }

    @Test
    fun `hours that ran out blame the way and not the idea`() {
        val said = text { OverPage(past[1], ui(trying), OppActions()) }
        assertTrue(said, "Saatlerin doldu" in said && "Fikir kötü demiyorum" in said)
        assertFalse(said, "Tutmadı" in said)
    }

    @Test
    fun `the week's nine runs are the limit of asking`() {
        assertTrue(ui(week).may)
        assertFalse(ui(week.copy(looks = List(OppWork.PER_WEEK) { looked[0].copy(id = "$it") })).may)
        assertFalse(ui(week.copy(on = false)).may)
    }
}
