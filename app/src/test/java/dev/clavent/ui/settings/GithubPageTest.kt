package dev.clavent.ui.settings

import dev.clavent.R
import dev.clavent.github.DeviceCode
import dev.clavent.github.GithubState
import dev.clavent.github.GithubTrouble
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale

/** The page where the user signs in to GitHub (ADR-0129). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "tr-rTR-w392dp-h2600dp", sdk = [35], application = ScreenshotTestApplication::class)
class GithubPageTest {
    private val screen = ComposeRenderHarness()
    private val waiting = GithubState.Waiting(DeviceCode("dev-s3cr3t", "AB12-CD34", 900, 5))

    @Before
    fun setUp() = Locale.setDefault(Locale("tr", "TR"))

    @After
    fun tearDown() = screen.dispose()

    private fun show(
        state: GithubState,
        busy: Boolean = false,
        acts: GithubActs = GithubActs(),
    ) = screen.render { ClaventTheme(AppSettings.Theme.DARK) { GithubView(state, linked = false, busy = busy, acts) } }

    private fun said(state: GithubState) = screen.allTexts(show(state)).joinToString("\n")

    @Test
    fun `a build without a client id says so and offers no sign-in`() {
        val said = said(GithubState.Unset)
        assertTrue(said, "GitHub girişi henüz açık değil" in said)
        assertFalse(said, "GitHub ile giriş yap" in said)
    }

    @Test
    fun `every trouble is named beside a new try`() {
        GithubTrouble.entries.map { said(GithubState.Out(it)) }.also { assertEquals(it.size, it.toSet().size) }.forEach {
            assertTrue(it, "GitHub ile giriş yap" in it)
        }
    }

    @Test
    fun `the code is shown and carried to the browser, the device code never`() {
        var typed = ""
        val said = said(waiting)
        assertTrue(said, "AB12-CD34" in said)
        assertFalse(said, "s3cr3t" in said)
        val activity = show(waiting, acts = GithubActs(type = { typed = it }))
        screen.click(activity, activity.getString(R.string.github_open))
        assertEquals("AB12-CD34", typed)
    }

    @Test
    fun `the project a pull request goes to is named in every state and opens`() {
        listOf(GithubState.Unset, GithubState.Out(null), waiting, GithubState.In("deniz")).forEach {
            assertTrue(said(it), "github.com/Charled1/Clavent" in said(it))
        }
        var opened = 0
        val activity = show(GithubState.Out(null), acts = GithubActs(project = { opened++ }))
        screen.click(activity, "github.com/Charled1/Clavent")
        assertEquals(1, opened)
        val card = activity.getString(R.string.contribute_facts, "t", "deniz", 1, "github.com/Charled1/Clavent")
        assertTrue(card, "Nereye: github.com/Charled1/Clavent" in card)
    }

    @Test
    fun `the account is named, and nothing changes while the agent works`() {
        val said = said(GithubState.In("deniz"))
        assertTrue(said, "@deniz olarak bağlısın" in said && "Çıkış yap" in said)
        assertTrue("GitHub’a bağlısın" in said(GithubState.In("")))
        val busy = screen.allTexts(show(GithubState.In("deniz"), busy = true)).joinToString("\n")
        assertTrue(busy, "Şu an çalışıyorum" in busy)
    }
}
