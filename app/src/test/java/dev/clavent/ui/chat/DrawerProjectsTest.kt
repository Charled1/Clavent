package dev.clavent.ui.chat

import dev.clavent.ClaventApp
import dev.clavent.chat.ChatHistory
import dev.clavent.chat.shelve
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.pages.PageShotApplication
import dev.clavent.ui.settings.SettingsShots
import dev.clavent.ui.theme.ClaventTheme
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** User 2026-12-26: "Bu projede 2 sohbet diyor ama sohbetler aşağıda karışıyor". A chat stands in one place. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = PageShotApplication::class, qualifiers = "tr-w390dp-h900dp-xhdpi")
class DrawerProjectsTest {
    private val screen = ComposeRenderHarness()

    @After fun close() = screen.dispose()

    private fun entry(
        id: String,
        project: String? = null,
    ) = ChatHistory.Entry(id, id, 1L, project = project)

    @Test fun aChatIsUnderItsProjectAndNowhereElse() {
        val shelves = shelve(listOf(entry("a", "ev"), entry("b"), entry("c", "gone")), listOf(entry("old", "ev"), entry("idle")), setOf("ev"))
        assertEquals(listOf("a", "old"), shelves.inProjects["ev"].orEmpty().map { it.id })
        assertEquals("a removed project holds nothing back", listOf("b", "c"), shelves.loose.map { it.id })
        assertEquals(listOf("idle"), shelves.looseArchived.map { it.id })
        assertTrue(shelves.isArchived(entry("old")))
        assertEquals("not yet known: no flash among the others", listOf("b"), shelve(listOf(entry("a", "ev"), entry("b")), emptyList(), null).loose.map { it.id })
    }

    @Config(qualifiers = "tr-w390dp-h1600dp-xhdpi")
    @Test
    fun openingAProjectShowsItsChatsUnderIt() {
        val app = RuntimeEnvironment.getApplication() as ClaventApp
        val project = app.projects.create("Tatil")
        chat(app, "otel", "Otel bul", project.slug)
        chat(app, "oyun", "Oyun öner", null)
        app.chat.history.listing()
        val page = screen.render { ClaventTheme(AppSettings.Theme.DARK) { ChatDrawerContent(app, true, {}, {}) } }
        screen.assertTextShown(page, project.name)
        screen.assertTextShown(page, "Oyun öner")
        screen.assertTextGone(page, "Otel bul")
        screen.click(page, project.name)
        screen.assertTextShown(page, "Otel bul")
        screen.assertTextShown(page, page.getString(dev.clavent.R.string.projects_chat_here))
    }

    @Test fun picture() {
        val app = RuntimeEnvironment.getApplication() as ClaventApp
        val slug = app.projects.create("Tatil").slug
        app.projects.create("Ev taşıma")
        chat(app, "otel", "Otel bul", slug)
        chat(app, "ucak", "Uçak biletlerini karşılaştır", slug)
        chat(app, "oyun", "Oyun öner", null)
        app.chat.setProject(slug)
        app.chat.history.listing()
        SettingsShots.shots("drawer-projects") { ChatDrawerContent(app, true, {}, {}) }
    }

    private fun chat(
        app: ClaventApp,
        id: String,
        title: String,
        project: String?,
    ) {
        app.chat.dshHistory.append(
            id,
            buildJsonObject {
                put("type", "user/message")
                put("seq", 1)
                putJsonObject("data") {
                    put("id", "m-$id")
                    putJsonObject("source") { put("kind", "user") }
                    put("content", title)
                }
            },
        )
        app.chat.history.setProject(id, project)
    }
}
