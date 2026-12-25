package dev.clavent.ui.owntools

import dev.clavent.tools.own.OwnInput
import dev.clavent.tools.own.OwnRun
import dev.clavent.tools.own.OwnShelf
import dev.clavent.tools.own.OwnTool
import dev.clavent.tools.own.OwnTry
import dev.clavent.tools.own.OwnTurn
import dev.clavent.tools.own.OwnWork
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.memory.MemoryClock
import dev.clavent.ui.settings.SettingsShots
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** The pages of the agent's own tools (maketler-9) with invented jobs. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h1900dp-xhdpi")
class OwnToolsScreenshotTest {
    private val zone = ZoneId.of("Europe/Istanbul")

    private fun day(day: Int) = LocalDate.of(2026, 12, day).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    private val clock = MemoryClock(day(23), zone, Locale.forLanguageTag("tr"))
    private val dir = File("src/main/assets/own-tools/fis-bolen")
    private val bill =
        OwnTool(
            "fis-bolen", "Fiş bölen", "Fişi kişilere böler, kişi başı tutarı kuruşuna kadar tutturur ve istersen senin payını bütçene yazar.",
            listOf(OwnInput("total", "", "number")), listOf("budget_add"), File(dir, "run.js").readText(), File(dir, "check.js").readText(), 1, day(12),
        )
    private val tried = bill.copy(tries = listOf("Üç kişi, eşit", "İndirimli fiş", "Ayrı yenenler", "Tek kuruş artan", "Uzun fiş", "KDV satırı ayrı").map { OwnTry(it, true) })
    private val pharmacy =
        OwnTool("nobetci", "Nöbetçi eczane", "İlçendeki açık eczaneyi bulur.", listOf(OwnInput("town", "", "text")), listOf("site_api_call"), "run", "check", 2, day(18))
    private val runs =
        listOf(12 to 4_100L, 13 to 3_900L, 15 to 5_200L, 17 to 4_400L).map { (d, ms) -> OwnRun(day(d), 1, ms, true) } +
            OwnRun(day(18), 1, 9_300, false, "liste sayfada bulunamadı") +
            listOf(18 to 6_100L, 20 to 4_000L, 21 to 3_800L, 22 to 4_050L).map { (d, ms) -> OwnRun(day(d), 2, ms, true) }
    private val used = OwnShelf("nobetci", pharmacy, older = listOf(pharmacy.copy(version = 1, writtenAt = day(12))), runs = runs)
    private val acts = OwnToolActs()

    @Test fun list() =
        SettingsShots.shots("own-tools") {
            OwnToolsView(listOf(OwnShelf("fis-bolen", waiting = tried), used, OwnShelf("bos", live = bill.copy(name = "Boş saat bulucu"))), acts, NightUi(2, 4, 11), day(23))
        }

    @Test fun resting() =
        SettingsShots.shots("own-tools-resting") {
            val slept = used.copy(id = "eski", live = pharmacy.copy(id = "eski", name = "Fatura toplayan", writtenAt = 0), runs = used.runs.map { it.copy(at = it.at - 90 * 86_400_000L) })
            OwnToolsView(listOf(used.copy(live = pharmacy.copy(version = 1), turned = OwnTurn(2, 1, day(22))), slept), acts, NightUi(2, 4, 11), day(23))
        }

    @Test fun wentBack() =
        SettingsShots.shots("own-tool-back") {
            val stops = listOf(20, 21, 22).map { OwnRun(day(it), 2, 5_000, false, "sayfanın biçimi değişmiş") }
            OwnToolView(used.copy(live = pharmacy.copy(version = 1, writtenAt = day(12)), older = listOf(pharmacy), runs = runs.take(6) + stops, turned = OwnTurn(2, 1, day(22))), clock, acts)
        }

    @Test fun empty() = SettingsShots.shots("own-tools-empty") { OwnToolsView(emptyList(), acts, NightUi(perWeek = 0)) }

    @Test fun decision() = SettingsShots.shots("own-tool-new") { NewToolView(OwnShelf("fis-bolen", waiting = tried), acts, "Fişi kişilere bölmek") }

    @Test fun `the month counts its nights and minutes, without what the user asked for`() {
        val work = listOf(OwnWork(day(3), 90_000), OwnWork(day(3) + 1, 60_000), OwnWork(day(9), 210_000), OwnWork(day(9), 600_000, byUser = true))
        val before = OwnWork(LocalDate.of(2026, 11, 30).atTime(3, 0).atZone(zone).toInstant().toEpochMilli(), 900_000)
        assertEquals(NightUi(2, 2, 6), NightUi.of(work + before, 2, day(23), zone))
    }

    @Test fun fromTheApp() = SettingsShots.shots("own-tool-seed") { NewToolView(OwnShelf("fis-bolen", waiting = bill), acts) }

    @Test fun moreDoors() =
        SettingsShots.shots("own-tool-version") {
            val next = pharmacy.copy(version = 3, may = listOf("site_api_call", "notify_user"), tries = tried.tries)
            NewToolView(used.copy(waiting = next), acts)
        }

    @Test fun inside() = SettingsShots.shots("own-tool-one") { OwnToolView(used, clock, acts) }
}
