package dev.clavent.ui.pc

import dev.clavent.LaunchIntent
import dev.clavent.LaunchNav
import dev.clavent.pc.PcAppRules
import dev.clavent.pc.PcAsk
import dev.clavent.pc.PcFolder
import dev.clavent.pc.PcLane
import dev.clavent.pc.PcLink
import dev.clavent.pc.PcPair
import dev.clavent.pc.PcQuery
import dev.clavent.pc.PcSaid
import dev.clavent.pc.PcState
import dev.clavent.pc.PcStep
import dev.clavent.pc.PcTrial
import dev.clavent.pc.PcView
import dev.clavent.pc.PcWord
import dev.clavent.pc.PcWork
import dev.clavent.pc.TrialNow
import dev.clavent.pc.TrialStep
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.settings.SettingsNav
import dev.clavent.ui.theme.ClaventTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale

internal fun pcSample() =
    PcState(
        pair = PcPair("a1", "k", listOf("192.168.1.5"), 8791, "MASA"),
        view =
            PcView(
                "done",
                "MASA",
                now = 8_200_000,
                works =
                    listOf(
                        PcWork(
                            1,
                            "Duman efekti ekle",
                            "oyun",
                            "asks",
                            asks = listOf(PcAsk("card", "1-1", "Claude Code bir komut çalıştırsın mı?", "Kendi kopyasında", "npm test", "Bir kez izin ver", look = "claude")),
                            lanes = listOf(PcLane("Claude Code", "Bir sorusu var", 720_000, true, "claude")),
                            steps = 5,
                            made = 3,
                            at = 1_000_000,
                        ),
                        PcWork(
                            2,
                            "Sayfayı hızlandır",
                            "site",
                            "works",
                            lanes = listOf(PcLane("Codex", "index.html dosyasını okuyor", 250_000, true, "codex")),
                            steps = 3,
                            made = 2,
                            plan = listOf(PcStep("Resimleri küçült", "done"), PcStep("Yazı tipini içeri al", "changed", "Zaten içerideydi"), PcStep("Yeniden ölç")),
                            talk = listOf(PcSaid(true, text = "Sayfa yavaş açılıyor"), PcSaid(false, "Codex", "Önce resimlere bakıyorum.", "codex")),
                        ),
                        PcWork(3, "Testleri yaz", "oyun", "done", 1_000_000, lanes = listOf(PcLane("OpenCode", "Bitti", 90_000, look = "opencode"))),
                    ),
                folders = listOf(PcFolder("C:/p/oyun", "oyun"), PcFolder("C:/p/site", "site")),
                agent = "Claude Code",
            ),
    )

/** The page of the paired computer (ADR-0149). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "tr-rTR-w392dp-h2600dp", sdk = [35], application = ScreenshotTestApplication::class)
class PcScreenTest {
    private val screen = ComposeRenderHarness()
    private val link = "clavent://pc?k=${"ab".repeat(32)}&p=8791&a=192.168.1.5&n=MASA"

    @Before
    fun setUp() = Locale.setDefault(Locale("tr", "TR"))

    @After
    fun tearDown() = screen.dispose()

    private fun said(
        state: PcState,
        badPaste: Boolean = false,
        trial: TrialNow? = null,
    ) = screen.allTexts(screen.render { ClaventTheme(AppSettings.Theme.DARK) { PcScreenView(state, trial, badPaste, PcActs()) } }).joinToString("\n")

    @Test
    fun `the square opens this page and only asks`() {
        val to = LaunchNav.resolve(LaunchIntent(link, null, "android.intent.action.VIEW", allowNewChat = true, budgetTab = 0, proposalRaw = null))
        assertEquals(Destination.PC, to.destination)
        assertNull(to.settingsPage)
        // The notification's own way in.
        assertEquals(Destination.PC, LaunchNav.resolve(LaunchIntent("clavent://open/pc", null, "android.intent.action.VIEW", allowNewChat = true, budgetTab = 0, proposalRaw = null)).destination)
        assertFalse(to.newChat)
        assertNull(SettingsNav.settingsPageFor("clavent://pc?k=1"))
        val said = said(PcState(offer = PcLink.parse(link)))
        assertTrue(said, "MASA ile eşleşilsin mi?" in said && "Eşle" in said)
    }

    @Test
    fun `a card is shown whole with both answers`() {
        val said = said(pcSample())
        listOf("npm test", "Kendi kopyasında", "Bir kez izin ver", "İzin verme", "Sayfayı hızlandır", "index.html dosyasını okuyor", "4 dk", "Testleri yaz", "Bilgisayarda yeni iş başlat").forEach {
            assertTrue("$it\n$said", it in said)
        }
    }

    @Test
    fun `what only the computer may answer has no button here, a question has its choices`() {
        val s = pcSample()

        fun with(ask: PcAsk) = said(s.copy(view = s.view!!.copy(works = listOf(PcWork(1, "İş", state = "asks", asks = listOf(ask))))))
        val here = with(PcAsk("here", "h", "Uzun", "Bilgisayarda oku."))
        assertTrue("Bilgisayarda oku." in here)
        assertFalse(here, "İzin verme" in here)
        val quest = with(PcAsk("quest", "q", "Soruyor", asks = listOf(PcQuery("Renk?", listOf("Mavi", "Yeşil")))))
        assertTrue(quest, "Mavi" in quest && "Cevapla" in quest && "İzin verme" !in quest)
        val plan = with(PcAsk("plan", "p", "Plan hazır", code = "1. Bir", yes = "Onayla, başla", print = "ab"))
        assertTrue(plan, "1. Bir" in plan && "Vazgeç" in plan)
    }

    @Test
    fun `an open job shows its plan and talk, and a broken line is not called done`() {
        val s = pcSample()
        val said = said(s.copy(work = s.view!!.works[1], word = PcWord.UNSURE, away = true))
        listOf("3 adımdan 2 tanesi tamam", "Yeniden ölç", "Önce resimlere bakıyorum.", "Bağlantı koptu", "MASA görünmüyor").forEach { assertTrue("$it\n$said", it in said) }
    }

    @Test
    fun `an app on trial is asked for by name`() {
        val s = pcSample()
        val said = said(s.copy(view = s.view!!.copy(trials = listOf(PcTrial("t", "oyun.apk", "Duman", "Codex", 9, "ab")))))
        assertTrue(said, "Codex, oyun.apk uygulamasını telefonunda denemek istiyor" in said && "İstemiyorum" in said)
    }

    @Test
    fun `the one that asks sits in front, a computer out of sight is asleep, and no agent sits twice`() {
        val works = pcSample().view!!.works
        assertEquals(listOf(Seat("claude", Mood.ASKING), Seat("codex", Mood.AWAKE), Seat("opencode", Mood.ASLEEP)), seats(works, "claude", away = false))
        assertTrue(seats(works, "claude", away = true).all { it.mood == Mood.ASLEEP })
        assertEquals(emptyList<Seat>(), seats(emptyList(), null, away = false))
    }

    @Test
    fun `without a question the page says how much is under way, and the doors say the same`() {
        val s = pcSample()
        val calm = s.copy(view = s.view!!.copy(works = s.view!!.works.drop(1)))
        val said = said(calm)
        assertTrue(said, "1 iş sürüyor" in said && "Sana soruları yok" in said)
        val idle = said(s.copy(view = s.view!!.copy(works = s.view!!.works.drop(2))))
        assertTrue(idle, "Herkes dinleniyor" in idle && "2 sa" in idle)
        val away = said(calm.copy(away = true))
        assertTrue(away, "MASA şu an görünmüyor" in away && "sürüyor" !in away)
        val door = screen.allTexts(screen.render { ClaventTheme(AppSettings.Theme.DARK) { PcDoor(calm) {} } }).joinToString("\n")
        assertTrue(door, "MASA: 1 iş sürüyor" in door)
    }

    @Test
    fun `a job from here is sent to the chosen project`() {
        val said = screen.allTexts(screen.render { ClaventTheme(AppSettings.Theme.DARK) { NewJobForm(pcSample().view!!) { _, _ -> } } }).joinToString("\n")
        listOf("Ne yapılsın?", "oyun", "site", "Claude Code başlasın").forEach { assertTrue("$it\n$said", it in said) }
    }

    @Test
    fun `Clavent is never replaced, a name is safe in a command, and only its own crash leaves the phone`() {
        listOf(null, "", "dev.clavent", "dev.clavent.yeni", "a; rm", "tek", "a.b'c").forEach { assertFalse("$it", PcAppRules.allowed(it)) }
        assertTrue(PcAppRules.allowed("com.ornek.oyun"))
        val log = "E AndroidRuntime: Process: baska.app, PID: 1\nE AndroidRuntime: gizli\nE AndroidRuntime: Process: com.ornek.oyun, PID: 2\nE AndroidRuntime: java.lang.Error: x"
        assertEquals("Process: com.ornek.oyun, PID: 2\njava.lang.Error: x", PcAppRules.crash(log, "com.ornek.oyun"))
        assertEquals("", PcAppRules.crash(log, "com.ornek"))
    }

    @Test fun `the card before an install is shown on the page where the user said yes`() {
        val src = java.io.File("src/main/java/dev/clavent/ui/pc/PcScreen.kt").readText()
        assertTrue("SharedApproval(cards.firstOrNull { it.tool == PcTrialTool.NAME }" in src)
    }

    @Test
    fun `how a try ended is told, what it lacked is not once the app is gone`() {
        val s = pcSample().let { it.copy(view = it.view!!.copy(trials = emptyList(), works = emptyList())) }
        assertTrue("resmi bilgisayara gitti" in said(s, trial = TrialNow("t", TrialStep.WELL)))
        assertFalse("Shizuku" in said(s, trial = TrialNow("t", TrialStep.NO_SHELL)))
    }
}
