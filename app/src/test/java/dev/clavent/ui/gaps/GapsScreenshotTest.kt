package dev.clavent.ui.gaps

import dev.clavent.memory.Gap
import dev.clavent.memory.GapNeeds
import dev.clavent.memory.GapWay
import dev.clavent.owntool.toolNeeds
import dev.clavent.tools.own.OwnAttempt
import dev.clavent.tools.own.OwnNight
import dev.clavent.tools.own.OwnShelf
import dev.clavent.tools.own.OwnTool
import dev.clavent.tools.own.OwnTry
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.memory.MemoryClock
import dev.clavent.ui.settings.SettingsPage
import dev.clavent.ui.settings.SettingsShots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** The book of gaps (maketler-9) with invented entries. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h1900dp-xhdpi")
class GapsScreenshotTest {
    private val zone = ZoneId.of("Europe/Istanbul")

    private fun day(
        month: Int,
        day: Int,
    ) = LocalDate.of(2026, month, day).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    private val clock = MemoryClock(day(12, 23), zone, Locale.forLanguageTag("tr"))

    @Suppress("LongParameterList")
    private fun gap(
        name: String,
        needs: GapNeeds,
        missing: String,
        misses: List<Long>,
        hits: List<Long> = emptyList(),
        tried: List<GapWay> = emptyList(),
        grant: String = "",
    ) = Gap(name, name, needs, missing, tried, grant, misses, hits, (misses + hits).max())

    private val ticket =
        gap(
            "E-postadaki bileti bulmak",
            GapNeeds.APP,
            "E-postaları salt okunur açan bir bağlantı",
            listOf(day(12, 5), day(12, 16)),
            tried =
                listOf(
                    GapWay("Bildirimlerde aradım", "Bildirim daha önce silinmiş"),
                    GapWay("Gmail'de ekrana dokunarak aradım", "E-postayı buldum, ekini açamadım"),
                    GapWay("Havayolunun sitesine baktım", "Giriş istedi, şifre yazmam"),
                ),
        )
    private val bus = gap("Otobüsün kaç dakikaya geleceği", GapNeeds.USER, "Otobüs uygulamasını açma izni", listOf(day(12, 11), day(12, 19)), grant = "app_access")
    private val gaps =
        listOf(
            gap(
                "Nöbetçi eczaneyi bulmak",
                GapNeeds.TOOL,
                "Eczane listesini okuyan araç",
                listOf(day(11, 28), day(12, 3), day(12, 7), day(12, 10)),
                listOf(day(12, 13), day(12, 15), day(12, 18), day(12, 22)),
            ),
            gap(
                "Fişi kişilere bölmek",
                GapNeeds.TOOL,
                "Fişi satır satır okuyup bölen araç",
                listOf(day(12, 6), day(12, 17), day(12, 22)),
                tried = listOf(GapWay("Fişi okuyup kendim böldüm", "Toplam fişle tutmadı")),
            ),
            bus,
            ticket,
            gap("Şifreyle bir siteye girmek", GapNeeds.NEVER, "Şifre yazmam", listOf(day(12, 12))),
            gap("Ekran kaydını kısaltmak", GapNeeds.APP, "Video kesme aracı", listOf(day(11, 21))),
        )
    private val ui by lazy { GapsUi(gaps, true, clock, GapNights(listOf(gaveUp))) }
    private val acts = GapActs(give = { if (grantPage(it.grant) != null) ({}) else null })

    @Test fun book() = SettingsShots.shots("gaps-book") { GapBookView(ui, acts) }

    @Test fun empty() = SettingsShots.shots("gaps-empty") { GapBookView(GapsUi(emptyList(), true, clock), acts) }

    @Test fun deadEnds() = SettingsShots.shots("gaps-one") { GapView(ticket, clock, acts) }

    @Test fun yours() = SettingsShots.shots("gaps-user") { GapView(bus, clock, acts) }

    @Test fun never() = SettingsShots.shots("gaps-never") { GapView(gaps[4], clock, acts) }

    @Test fun works() = SettingsShots.shots("gaps-works") { GapView(gaps[0], clock, acts) }

    @Test fun updates() = SettingsShots.shots("gaps-updates") { GapUpdatesView(ui, acts) }

    private val bill = gaps[1]

    private fun night(
        ok: String,
        why: String,
    ) = OwnNight(0, listOf("Üç kişi", "İndirimli", "Ayrı yenenler", "Tek kuruş", "Uzun fiş").mapIndexed { i, n -> OwnTry(n, ok[i] == '1') }, why)

    private val twoNights = OwnAttempt(bill.id, listOf(night("10010", "paylar toplamı 299,99 ediyor, fiş 300,00"), night("11010", "indirim satırı kimseye yazılmadı")))
    private val gaveUp = twoNights.copy(nights = twoNights.nights + night("11011", "ayrı yenenler iki kez sayıldı"))
    private val tool = OwnTool("bolen", "Fiş bölen", "Fişi kişilere böler.", code = "run", check = "check")

    @Test fun toolTonight() = SettingsShots.shots("gap-tool-tonight") { GapView(bill, clock, acts) }

    @Test fun toolTrying() = SettingsShots.shots("gap-tool-trying") { GapView(bill, clock, acts, GapNights(listOf(twoNights))) }

    @Test fun toolGivenUp() = SettingsShots.shots("gap-tool-given-up") { GapView(bill, clock, acts, GapNights(listOf(gaveUp))) }

    @Test fun toolWaits() =
        SettingsShots.shots("gap-tool-waits") {
            GapView(bill, clock, acts, GapNights(listOf(OwnAttempt(bill.id, tool = "bolen")), listOf(OwnShelf("bolen", waiting = tool))))
        }

    @Test fun `a tool job waits for an update only when the agent cannot write the tool`() {
        fun left(night: GapNights) = gaps.waitingForUpdate(night).map { it.name }.contains(bill.name)
        assertFalse("tonight's job", left(GapNights()))
        assertFalse("still trying", left(GapNights(listOf(twoNights))))
        assertTrue("three nights", left(GapNights(listOf(gaveUp))))
        assertTrue("switched off", left(GapNights(perWeek = 0)))
        val made = listOf(OwnAttempt(bill.id, tool = "bolen"))
        assertFalse(left(GapNights(made, listOf(OwnShelf("bolen", live = tool)))))
        assertTrue("the user said no", left(GapNights(made, listOf(OwnShelf("bolen", refused = listOf("x"))))))
    }

    @Test fun `only jobs a tool closes go to the night's writer, and none from a closed book`() {
        assertEquals(listOf("Fişi kişilere bölmek"), toolNeeds(gaps, true).map { it.name })
        assertEquals(listOf("Toplam fişle tutmadı"), toolNeeds(gaps, true).single().stops)
        assertEquals(emptyList<Any>(), toolNeeds(gaps, false))
    }

    @Test fun `the most wanted waits first and what works is not waiting`() {
        assertEquals(
            listOf("Fişi kişilere bölmek", "E-postadaki bileti bulmak", "Ekran kaydını kısaltmak"),
            gaps.waitingForUpdate(GapNights(listOf(gaveUp))).map { it.name },
        )
    }

    @Test fun `a permission leads to its page, a sign-in leads nowhere`() {
        assertEquals(SettingsPage.APP_ACCESS, grantPage("app_access"))
        assertEquals(SettingsPage.APP_ACCESS, grantPage("contacts"))
        assertEquals(SettingsPage.PHONE_CONTROL, grantPage("screen"))
        listOf("", "login", "other").forEach { assertNull(grantPage(it)) }
    }
}
