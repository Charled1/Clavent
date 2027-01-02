package dev.clavent.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.R
import dev.clavent.budget.BudgetDraft
import dev.clavent.budget.DraftBasis
import dev.clavent.budget.DraftLimit
import dev.clavent.budget.DraftState
import dev.clavent.chatgpt.ChatGptState
import dev.clavent.country.Country
import dev.clavent.country.CountryDoc
import dev.clavent.engine.Crew
import dev.clavent.engine.CrewCard
import dev.clavent.engine.CrewState
import dev.clavent.engine.StartArea
import dev.clavent.ledger.HomeStory
import dev.clavent.ledger.LedgerBasis
import dev.clavent.ledger.LedgerEntry
import dev.clavent.ledger.ThinkingToday
import dev.clavent.settings.AppSettings
import dev.clavent.social.AccountState
import dev.clavent.social.Network
import dev.clavent.social.Post
import dev.clavent.social.PostActs
import dev.clavent.social.PostRules
import dev.clavent.social.PostState
import dev.clavent.social.PostView
import dev.clavent.social.Poster
import dev.clavent.social.SocialActs
import dev.clavent.social.SocialState
import dev.clavent.social.SocialView
import dev.clavent.ui.futures.VadeliDoor
import dev.clavent.ui.home.AreaCardUi
import dev.clavent.ui.home.AreaCardView
import dev.clavent.ui.home.BudgetDraftView
import dev.clavent.ui.home.HeroUi
import dev.clavent.ui.home.HomeHero
import dev.clavent.ui.settings.AccountActs
import dev.clavent.ui.settings.AccountsView
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.LocalUnderTitle
import dev.clavent.ui.theme.UnderTitle
import dev.clavent.ui.theme.page
import dev.clavent.ui.theme.pageGround
import dev.clavent.ui.welcome.AreasPage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** The new version's own pages with made-up records, to be laid beside the design. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h844dp-xhdpi")
class NewPagesShotsTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val day = LocalDate.of(2026, 12, 31)

    private fun at(
        hour: Int,
        minute: Int = 0,
    ): Instant = day.atTime(hour, minute).atZone(zone).toInstant()

    private val lines =
        listOf(
            LedgerEntry("1", at(3, 12), "risk", "futures_close", "Örnek işlem kapandı", LedgerBasis.OWN_RULE, money = true),
            LedgerEntry("2", at(7), "ayiklayici", "", "Posta ayıklandı, 2 cevap taslağı hazır", LedgerBasis.TASK_RULE),
            LedgerEntry("3", at(7, 30), "kayitci", "budget_add", "Market, örnek fiş", LedgerBasis.YOU, undo = "u"),
            LedgerEntry("4", at(8, 5), "gunkuran", "calendar_add", "Diş randevusu", LedgerBasis.YOU, undo = "v"),
        )

    private fun shoot(
        name: String,
        theme: AppSettings.Theme = AppSettings.Theme.DARK,
        content: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/yeni-$name.png")) {
        ClaventTheme(theme) { Surface(Modifier.page(), color = pageGround, contentColor = Cp.colors.labelPrimary) { content() } }
    }

    @Composable
    private fun Home() = HomeHero(HeroUi("Günaydın", HomeStory(true, 7, lines.take(3)), setOf("arastirmaci")), {})

    @Test fun home() = shoot("ev") { Home() }

    @Test
    @Config(qualifiers = "tr-w390dp-h1200dp-xhdpi")
    fun socialArea() =
        shoot("sosyal") {
            SocialView(
                SocialState(
                    mapOf(Network.X to PostRules(Poster.AGENT, tell = true)),
                    listOf(
                        Post("a", Network.INSTAGRAM, "Örnek gönderi: hafta sonu yürüyüşü", subject = "yürüyüş", at = at(9).toEpochMilli(), state = PostState.READY),
                        Post("b", Network.X, "Örnek gönderi: yeni bir kitap", subject = "kitap", at = at(19).toEpochMilli(), state = PostState.WAITING),
                    ),
                ),
                mapOf(Network.X to AccountState("@ornek")),
                at(10).toEpochMilli(),
                SocialActs(),
            )
        }

    @Test
    fun phoneTrial() =
        shoot("telefon-denemesi") {
            Column(Modifier.padding(16.dp)) {
                PhoneTrialView(
                    listOf(
                        TrialLine(R.string.phone_trial_bubble, "Açık, deneyebilirsin", dev.clavent.ui.settings.SettingsPage.PHONE_CONTROL),
                        TrialLine(R.string.phone_trial_accounts, "Bluesky", dev.clavent.ui.settings.SettingsPage.ACCOUNTS),
                        TrialLine(R.string.phone_trial_chain, "42 / 300 dokunuş, 0 yanlış", dev.clavent.ui.settings.SettingsPage.DECISION),
                    ),
                )
            }
        }

    @Test
    fun areaCardsInChat() =
        shoot("alan-kartlari") {
            Column(Modifier.padding(16.dp)) {
                AreaCardView(AreaCardUi("Bütçe", "Hesabında" to "12.400 ₺", rows = listOf("Bugün harcayabileceğin" to "620 ₺", "Maaşa kadar" to "8.060 ₺"))) {}
                AreaCardView(AreaCardUi("Yatırım", "Toplam değeri" to "48.250 ₺")) {}
                AreaCardView(AreaCardUi("Vadeli", say = "Kapalı. Açmadan önce bir kez uyarırım.")) {}
            }
        }

    private val plan =
        BudgetDraft(
            1,
            "2026-12",
            DraftBasis(2, 64, 2_140_000, 4_000_000, 5_500_000, 2),
            listOf(DraftLimit("Market", 900_000, 600_000, 742_000), DraftLimit("Eğlence", null, 150_000, 231_000)),
            saving = 400_000,
            savingWas = 100_000,
            why = "Market ve eğlence iki aydır artıyor.",
        )

    @Test
    fun budgetPlanInChat() =
        shoot("butce-plani") {
            Column(Modifier.padding(16.dp)) {
                BudgetDraftView(plan, old = false, hidden = false, failed = false, {}, {}, {}, open = true)
                BudgetDraftView(plan.copy(id = 2, state = DraftState.APPLIED, kept = listOf("Market")), old = false, hidden = true, failed = false, {}, {}, {})
            }
        }

    @Test fun homeLight() = shoot("ev-acik", AppSettings.Theme.LIGHT) { Home() }

    @Test
    @Config(qualifiers = "tr-w390dp-h1200dp-xhdpi", fontScale = 1.6f)
    fun homeLarge() = shoot("ev-buyuk") { Home() }

    @Composable
    private fun Record() = LedgerPage(LedgerUi(lines, day, zone, ThinkingToday(12, 48_000, 0.42, 0.21f)), LedgerActs(stopAll = {}))

    @Test fun ledger() = shoot("kayit") { Record() }

    @Test
    @Config(fontScale = 1.6f)
    fun ledgerLarge() = shoot("kayit-buyuk") { Record() }

    private val crew = CrewState(mapOf("spiker" to CrewCard(out = true), "koc" to CrewCard(pausedUntil = CrewCard.FOREVER)))

    @Test
    @Config(qualifiers = "tr-w390dp-h2600dp-xhdpi")
    fun crew() = shoot("kadro") { CrewPage(CrewUi(crew, 1), CrewActs()) }

    @Test fun card() = shoot("ajan-karti") { CrewCardBody(Crew.byId("kayitci")!!, CrewUi(crew, 1, lessons = listOf("image_ocr", "budget_add", "web_fetch")), CrewActs(plan = {})) }

    @Test
    fun team() =
        shoot("ekip") {
            Column {
                CpTopBar(stringResource(R.string.nav_budget))
                TeamPage(Room.BUDGET, TeamUi(crew, mapOf("kayitci" to lines[2])), 1, onCrew = {})
            }
        }

    private val rooms =
        AreaUi("Son bir haftada 3 paylaşım çıktı", "Son yedi günde yayınlanan" to "3", listOf(AreaRow("Sıradaki", "perşembe 19.30"), AreaRow("Örnek gönderi hazırlandı", "2 saat önce")), TeamUi(crew))

    @Test fun rooms() = shoot("alanlar") { AreasView(Room.SOCIAL, false, rooms, 1, {}, {}, {}, AreaActs({})) }

    @Test fun roomsTeam() = shoot("alanlar-ekip") { AreasView(Room.CODE, true, rooms.copy(say = "Burada henüz bir kayıt yok"), 1, {}, {}, {}, AreaActs()) }

    @Test
    @Config(fontScale = 1.6f)
    fun roomsLarge() = shoot("alanlar-buyuk") { AreasView(Room.GOALS, false, rooms.copy(say = "Tatil: yolunda", big = null), 1, {}, {}, {}, AreaActs({})) }

    @Test fun country() = shoot("ulke") { CountryPage(Country.of(Locale("tr", "TR"), zone, "DE")!!, CountryDoc(), day) }

    @Test
    @Config(qualifiers = "tr-w390dp-h1300dp-xhdpi")
    fun accounts() =
        shoot("hesaplar") {
            Column(Modifier.padding(20.dp)) { AccountsView(mapOf(Network.X to AccountState("@ornek")), SocialState(), null, {}, { it.agent }, AccountActs(), ChatGptState()) }
        }

    @Test fun account() =
        shoot("hesap-x") {
            Column(Modifier.padding(20.dp)) {
                AccountsView(mapOf(Network.X to AccountState("@ornek")), SocialState(mapOf(Network.X to PostRules(Poster.AGENT))), Network.X, {}, { it.agent }, AccountActs())
            }
        }

    @Test fun github() =
        shoot("github") {
            Column(Modifier.padding(20.dp)) {
                dev.clavent.ui.settings.GithubView(dev.clavent.github.GithubState.Out(null), linked = false, busy = false, dev.clavent.ui.settings.GithubActs())
            }
        }

    private val pc = dev.clavent.ui.pc.pcSample()

    @Composable
    private fun Computer(state: dev.clavent.pc.PcState) = dev.clavent.ui.pc.PcScreenView(state, null, false, dev.clavent.ui.pc.PcActs())

    @Test fun computer() = shoot("bilgisayarim") { Computer(pc) }

    @Test fun computerCalm() = shoot("bilgisayarim-sakin", AppSettings.Theme.LIGHT) { Computer(pc.copy(view = pc.view!!.copy(works = pc.view!!.works.drop(1)))) }

    @Test fun computerJob() = shoot("bilgisayarim-is") { Computer(pc.copy(work = pc.view!!.works[1])) }

    @Test fun computerNone() = shoot("bilgisayarim-yok") { Computer(dev.clavent.pc.PcState()) }

    @Test
    @Config(qualifiers = "tr-w390dp-h844dp-xhdpi", fontScale = 1.5f)
    fun computerLarge() = shoot("bilgisayarim-buyuk") { Computer(pc) }

    @Test fun notOpen() = shoot("hesap-girissiz") { Column(Modifier.padding(20.dp)) { AccountsView(emptyMap(), SocialState(), Network.X, {}, { false }, AccountActs()) } }

    @Test fun post() = shoot("paylas") { PostView(Post("p", Network.X, "Örnek gönderi: bu hafta neler öğrendim?", subject = "örnek", at = at(19).toEpochMilli()), true, PostActs()) }

    @Test fun door() = shoot("vadeli-kapi") { Column(Modifier.padding(horizontal = 20.dp)) { VadeliDoor {} } }

    @Test fun areas() = shoot("acilis") { AreasPage(setOf(StartArea.BUDGET, StartArea.MORNING), {}, {}) }

    @Test fun switch() =
        shoot("oda") {
            CompositionLocalProvider(LocalUnderTitle provides UnderTitle("Bütçe") { RoomSwitch(Room.BUDGET, false) {} }) { CpTopBar("Bütçe") }
        }
}
