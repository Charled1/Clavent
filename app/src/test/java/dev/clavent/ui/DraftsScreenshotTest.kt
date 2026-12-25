package dev.clavent.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.proactive.*
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.page
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.*

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w392dp-h1400dp")
class DraftsScreenshotTest {
    private val screen = ComposeRenderHarness()

    @After fun dispose() = screen.dispose()

    private fun shot(
        name: String,
        light: Boolean = false,
        tall: Int = 844,
        content: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        ClaventTheme(if (light) AppSettings.Theme.LIGHT else AppSettings.Theme.DARK) {
            Box(Modifier.width(392.dp).height(tall.dp).page()) { content() }
        }
    }

    private val time = LocalDateTime.parse("2026-12-23T12:41").atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val drafts =
        draftActionsOf(
            listOf(
                ProactiveCard(
                    "message", CardSource.RULE, Kinds.UNREAD, "Mehmet", "", "Mesajlarımı özetle.",
                    time - 3600000, Route.FEED, excerpt = "Yarın 10 gibi konuşalım mı?", replyKey = "example",
                ),
                ProactiveCard(
                    "call", CardSource.RULE, Kinds.MISSED_CALL, "Cevapsız arama", "", "Aramalarımı göster.",
                    time, Route.FEED, action = "tel:05550000000",
                ),
            ),
        )
    private val edits = ReplyEdits()
    private val taps = mutableListOf<String>()
    private val actions =
        DraftActions(
            { taps += "chat" },
            { taps += "edit" },
            { taps += "dial" },
            { taps += "dismiss" },
            { taps += "all" },
            { _, text -> taps += text },
        )

    @Composable private fun replyPage(empty: Boolean = false) {
        DraftsContent(if (empty) emptyList() else drafts, actions, { taps += "back" }, { taps += "settings" }, replies = edits)
    }

    private fun record(
        name: String,
        light: Boolean = false,
        tall: Int = 844,
    ) {
        edits[drafts.first()] = "Olur, 10’da ararım."
        shot(name, light, tall) { replyPage() }
    }

    @Test fun dark() = record("replies-dark")

    @Test fun light() = record("replies-light", true)

    @Test
    @Config(fontScale = 1.5f)
    fun large() = record("replies-large", tall = 1250)

    @Test fun empty() = shot("replies-empty", tall = 350) { replyPage(true) }

    @Test fun editingNeverSends() {
        val activity = screen.render { replyPage() }
        edits[drafts.first()] = "Yarın olur."
        screen.idleMain()
        assertTrue(taps.isEmpty())
        screen.click(activity, "Gönder")
        assertEquals(listOf("Yarın olur."), taps)
        assertEquals("", edits[drafts.first().copy(replyKey = "different")])
    }

    @Test fun detailsRevealTheSeparateChatActions() {
        val activity = screen.render { replyPage() }
        screen.assertTextGone(activity, "Mesajlarımı özetle.")
        screen.click(activity, "Ayrıntılar")
        screen.assertTextShown(activity, "Mesajlarımı özetle.")
        assertTrue(taps.isEmpty())
    }
}
