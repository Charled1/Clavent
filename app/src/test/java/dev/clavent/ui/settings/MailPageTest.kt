package dev.clavent.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.mail.MailTrouble
import dev.clavent.mail.Mailbox
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Locale

/** The page where the user connects a mailbox (ADR-0116). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "tr-rTR-w392dp-h2600dp", sdk = [35], application = dev.clavent.ui.ScreenshotTestApplication::class)
class MailPageTest {
    private val screen = ComposeRenderHarness()
    private val two = listOf(Mailbox("a1", "deniz@example.com"), Mailbox("a2", "is@example.org", MailTrouble.SIGN_IN))

    @Before
    fun setUp() = Locale.setDefault(Locale("tr", "TR"))

    @After
    fun tearDown() = screen.dispose()

    private fun shot(
        name: String,
        tall: Int = 760,
        theme: AppSettings.Theme = AppSettings.Theme.DARK,
        page: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/mail-$name.png")) {
        ClaventTheme(theme) { Box(Modifier.width(392.dp).height(tall.dp).background(Cp.colors.bgBase).padding(horizontal = Space.page)) { page() } }
    }

    private fun said(
        boxes: List<Mailbox>,
        typed: String = "",
    ) = screen.allTexts(screen.render { ClaventTheme(AppSettings.Theme.DARK) { MailView(boxes, MailActs(), typed) } }).joinToString("\n")

    @Test
    fun shots() {
        shot("new") { MailView(emptyList(), MailActs()) }
        shot("gmail") { MailView(emptyList(), MailActs(), "deniz@googlemail.com") }
        shot("other", theme = AppSettings.Theme.LIGHT) { MailView(emptyList(), MailActs(), "deniz@example.com") }
        shot("two", theme = AppSettings.Theme.LIGHT) { MailView(two, MailActs()) }
    }

    @Test
    @Config(fontScale = 1.5f)
    fun large() = shot("large", 1200) { MailView(two, MailActs(), "deniz@googlemail.com") }

    @Test
    fun `the form asks only for what the address leaves open`() {
        val gmail = said(emptyList(), "deniz@googlemail.com")
        assertTrue(gmail, "Gmail uygulama parolası oluştur" in gmail)
        assertFalse(gmail, "Posta sunucusu" in gmail)
        assertTrue("Posta sunucusu" in said(emptyList(), "deniz@example.com"))
        val outlook = said(emptyList(), "deniz@hotmail.com")
        assertTrue(outlook, "bu yolu kapattı" in outlook)
        assertFalse(outlook, "Bağla\n" in outlook || "Uygulama parolası" in outlook)
    }

    @Test
    fun `a mailbox that no longer opens is the headline`() {
        val said = said(two)
        assertTrue(said, "Bir posta kutun artık açılmıyor" in said && "Parola geçmiyor" in said && "Bir kutu daha bağla" in said)
        assertFalse(said, "E-posta adresin" in said)
    }
}
