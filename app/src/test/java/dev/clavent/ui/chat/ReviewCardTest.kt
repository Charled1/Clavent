package dev.clavent.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.R
import dev.clavent.chat.ChatItem
import dev.clavent.chat.NoticeAction
import dev.clavent.chat.SkillDrafts
import dev.clavent.settings.AppSettings
import dev.clavent.tools.own.OwnShelf
import dev.clavent.tools.own.OwnTool
import dev.clavent.tools.own.OwnTry
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** ADR-0156: what the agent wrote is decided where the user is, in the chat. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w360dp-h1100dp")
class ReviewCardTest {
    private val tool =
        OwnTool(
            "fis-bolen",
            "Fiş bölen",
            "Fişi kişilere böler ve istersen senin payını bütçene yazar.",
            may = listOf("budget_add"),
            code = "run",
            check = "check",
            tries = listOf("a", "b", "c").map { OwnTry(it, true) },
        )
    private val skill = ReviewUi("“haftalik” adında bir beceri yazdım. Kullanayım mı?", "Haftalık özeti hazırlar.", yes = "Kullan", body = "1. Bütçeyi oku.\n2. Üç satır yaz.")

    private fun texts(content: @Composable () -> Unit): List<String> {
        val harness = ComposeRenderHarness()
        return try {
            harness.allTexts(harness.render(content))
        } finally {
            harness.dispose()
        }
    }

    @Test fun `only what the agent wrote is decided on this card`() {
        assertTrue(ChatItem.Notice("n", "x", action = NoticeAction.OPEN_TOOL, actionArg = "a").asksReview())
        assertTrue(ChatItem.Notice("n", "x", action = NoticeAction.OPEN_SKILL_DRAFT, actionArg = "a").asksReview())
        assertFalse(ChatItem.Notice("n", "x", action = NoticeAction.OPEN_GAP, actionArg = "a").asksReview())
        assertFalse(ChatItem.Notice("n", "x").asksReview())
    }

    @Test fun `it says what the tool reaches, and what is new in a next version`() {
        val first = texts { toolReview(OwnShelf("fis-bolen", waiting = tool))?.let { Card(it) } }
        assertTrue(first.toString(), first.any { it.startsWith("Ulaştığı yerler:") } && first.none { it.startsWith("Şimdiki sürümden farkı") })
        val next = texts { toolReview(OwnShelf("fis-bolen", live = tool, waiting = tool.copy(may = tool.may + "sms_read", version = 2)))?.let { Card(it) } }
        assertTrue(next.toString(), next.any { it.startsWith("Şimdiki sürümden farkı") })
        val closed = texts { toolReview(OwnShelf("x", waiting = tool.copy(may = emptyList())))?.let { Card(it) } }
        assertTrue(closed.toString(), closed.any { "hiçbir kayda ulaşmaz" in it })
    }

    @Test fun `each answer does one thing, and a skill can be read to its end before the yes`() {
        val heard = mutableListOf<String>()
        val harness = ComposeRenderHarness()
        try {
            val activity = harness.render { ReviewCard(skill, null, true, { heard += "yes" }, { heard += "open" }, { heard += "no" }) }
            assertFalse(skill.body!! in harness.allTexts(activity))
            harness.click(activity, "Tamamını oku")
            assertTrue(skill.body in harness.allTexts(activity))
            listOf("Kullan", "İstemiyorum").forEach { harness.click(activity, it) }
        } finally {
            harness.dispose()
        }
        assertEquals(listOf("yes", "no"), heard)
    }

    @Test fun `a yes that could not be carried out says why`() {
        assertNull(skillTrouble(SkillDrafts.Activation.DONE))
        listOf(SkillDrafts.Activation.EXISTS, SkillDrafts.Activation.CHANGED, SkillDrafts.Activation.BLOCKED, null).map { assertNotNull(skillTrouble(it)) }
        assertEquals(R.string.review_busy, skillTrouble(null))
    }

    @Composable
    private fun Card(
        ui: ReviewUi,
        trouble: Int? = null,
    ) = ReviewCard(ui, trouble, true, {}, {}, {})

    private fun shot(
        name: String,
        content: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        ClaventTheme(AppSettings.Theme.DARK) { Box(Modifier.width(360.dp).page().padding(Space.page)) { Column { content() } } }
    }

    @Test fun looks() =
        shot("review-card") {
            toolReview(OwnShelf("fis-bolen", waiting = tool))?.let { Card(it) }
            Card(skill, R.string.review_skill_exists)
            ReviewDone("“Fiş bölen” artık kullanımda.")
        }

    @Test
    @Config(fontScale = 2f, qualifiers = "tr-w360dp-h1600dp")
    fun looksInLargeLetters() = shot("review-card-large") { toolReview(OwnShelf("fis-bolen", waiting = tool))?.let { Card(it) } }
}
