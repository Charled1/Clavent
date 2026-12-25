package dev.clavent.ui.chat

import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.pages.PageShotApplication
import dev.clavent.ui.theme.ClaventTheme
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** With the keyboard open half of the drawer is left: a search keeps it for itself and gives it back when emptied. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = PageShotApplication::class, qualifiers = "tr-w390dp-h900dp")
class DrawerSearchTest {
    private val screen = ComposeRenderHarness()

    @After fun close() = screen.dispose()

    @Test fun onlyTheSearchStaysWhileAChatIsLookedFor() {
        val app = RuntimeEnvironment.getApplication() as ClaventApp
        val page = screen.render { ClaventTheme(AppSettings.Theme.DARK) { ChatDrawerContent(app, true, {}, {}) } }
        val areas = page.getString(R.string.drawer_apps_title)
        val search = page.getString(R.string.history_search)
        screen.assertTextShown(page, areas)
        screen.type(page, search, "kulaklık")
        screen.assertTextGone(page, areas)
        screen.assertTextShown(page, page.getString(R.string.history_empty))
        screen.type(page, search, "")
        screen.assertTextShown(page, areas)
    }
}
