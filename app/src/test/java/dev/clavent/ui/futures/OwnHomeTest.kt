package dev.clavent.ui.futures

import dev.clavent.futures.FuturesAccount
import dev.clavent.futures.RuleSet
import dev.clavent.futures.WalletRead
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.settings.SettingsPart
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Vadeli ayarı (maketler-13): what needs the user is said with a way to mend it, what works takes no room. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h1400dp-xhdpi")
class OwnHomeTest {
    private val screen = ComposeRenderHarness()

    @After fun tearDown() = screen.dispose()

    private val fine =
        OwnView(
            demo = false, auto = false, scanning = true, rules = RuleSet(), realKey = true, demoKey = false,
            wallet = WalletRead.Ok(FuturesAccount(3_462.0, 3_440.0, 1_800.0, 22.0)), equity = 3_462.0, peak = null, open = 2, waiting = 0,
            changes = emptyList(), switching = null, stopped = null, busy = false,
        )
    private val quiet = OwnActions({}, {}, {}, { _, _ -> }, {}, {})

    @Test fun `what works is not spoken of`() {
        val page = screen.render { OwnHome(fine, quiet) }
        screen.assertTextShown(page, "Çalışıyor")
        screen.assertTextGone(page, "Piyasayı taramıyorum")
        screen.assertTextGone(page, "Düzelt")
    }

    @Test fun `the account in use without a key says so and leads to the keys`() {
        val opened = mutableListOf<SettingsPart>()
        val page = screen.render { OwnHome(fine.copy(demo = true, wallet = WalletRead.NoKey), OwnActions({}, {}, {}, { _, _ -> }, {}, { opened += it })) }
        screen.assertTextShown(page, "Demo hesabın anahtarı yok")
        screen.click(page, "Düzelt")
        assertEquals(listOf(SettingsPart.FUTURES_KEYS), opened)
    }

    @Test fun `a key the exchange refuses is not called working`() {
        screen.assertTextShown(screen.render { OwnHome(fine.copy(wallet = WalletRead.Refused(-2015)), quiet) }, "Binance bu anahtarı kabul etmiyor")
    }

    @Test fun `the brake needs two taps and works while something else runs`() {
        var stopped = 0
        val page = screen.render { OwnHome(fine.copy(busy = true), OwnActions({}, {}, {}, { _, _ -> }, { stopped++ }, {})) }
        screen.click(page, "Acil durdur")
        assertEquals(0, stopped)
        screen.click(page, "Evet, durdur")
        assertEquals(1, stopped)
    }

    @Test fun `a page name leads to its part and back`() {
        listOf(SettingsPart.FUTURES_KEYS, SettingsPart.FUTURES_LIMITS, SettingsPart.FUTURES_RULES).forEach { assertEquals(it, VadeliRoute.partOf(VadeliRoute.own(it))) }
        assertNull(VadeliRoute.partOf(VadeliRoute.OWN))
    }
}
