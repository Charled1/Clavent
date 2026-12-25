package dev.clavent.ui.home

import dev.clavent.R
import dev.clavent.tools.miniapp.MiniAppManifest
import dev.clavent.tools.miniapp.MiniAppNetwork
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.ScreenshotTestApplication
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr")
class AppsPageTest {
    private val screen = ComposeRenderHarness()

    @After fun tearDown() = screen.dispose()

    private val rates =
        MiniAppEntryUi("kur", listOf("2.0.0"), MiniAppManifest("kur", "Kur Çevirici", "2.0.1", tools = listOf("notif_read", "x_own"), network = MiniAppNetwork(listOf("tcmb.gov.tr"))))

    @Test fun `an example writes itself in and is sent as a wish of one's own`() {
        val asked = mutableListOf<String>()
        val page = screen.render { AppsContent(emptyList(), {}, asked::add) }
        screen.clickWord(page, "döviz çevirsin")
        screen.click(page, "Gönder")
        assertEquals(listOf("Bana bir mini uygulama yap: döviz çevirsin"), asked)
    }

    @Test fun `the page about an app names what it reaches in words and hides nothing it has no word for`() {
        val page = screen.render { MiniAppAbout(rates, {}, {}) }
        listOf(page.getString(R.string.tool_notif_read), "x_own", "tcmb.gov.tr", "2.0.0 sürümüne dön").forEach { screen.assertTextShown(page, it) }
    }

    @Test fun `removing asks first and is then asked in a chat`() {
        val asked = mutableListOf<String>()
        val page = screen.render { MiniAppAbout(rates, {}, asked::add) }
        screen.click(page, "Sil")
        assertEquals(emptyList<String>(), asked)
        screen.click(page, "Sil", onTop = true)
        assertEquals(listOf("“Kur Çevirici” mini uygulamasını silmek istiyorum."), asked)
    }
}
