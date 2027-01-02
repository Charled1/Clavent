package dev.clavent.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.chat.CardPart
import dev.clavent.chat.ChatItem
import dev.clavent.chat.OwnCard
import dev.clavent.chat.StreamEvent
import dev.clavent.chat.buildChatItems
import dev.clavent.chat.rowResult
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import dev.clavent.policy.TaskCalls
import dev.clavent.settings.AppSettings
import dev.clavent.tools.area.AreaCardTool
import dev.clavent.tools.area.CardShowTool
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w360dp-h800dp")
class OwnCardTest {
    private val title = CardPart("title", text = "Uçak bu kez daha rahat")
    private val table =
        CardPart(
            "table",
            items = listOf("", "Süre", "Tutar"),
            rows = listOf(listOf("Uçak", "3 sa", "1.850 ₺"), listOf("Tren", "14 sa", "780 ₺"), listOf("Otobüs", "9 sa", "950 ₺")),
        )
    private val choice = CardPart("choice", label = "Hangisi", items = listOf("Uçak", "Tren", "Otobüs"))
    private val answer = CardPart("button", action = "answer")
    private val source = CardPart("source", label = "Sefer listesi", url = "https://www.bilet.example/izmir")

    private fun card(vararg parts: CardPart) = OwnCard(plain = "İzmir'e en rahat yol uçak.", parts = parts.toList())

    private val trip = card(title, table, source, choice, answer)

    private val nobody =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ) = false
        }

    private fun run(
        args: String,
        where: CoroutineContext = EmptyCoroutineContext,
    ) = runBlocking(where) { CardShowTool().execute(Json.parseToJsonElement(args).jsonObject, nobody) }

    @Test fun `a card goes from the call to the answer it stands under`() {
        val args =
            """{"plain":"Uçak.","parts":[{"kind":"title","text":"Uçak"},{"kind":"progress","label":"Hazır","percent":"40"},
            {"kind":"choice","label":"Hangisi","items":["Uçak","Tren"]},{"kind":"button","action":"answer"}]}"""
        val said = run(args).text
        val events = listOf(StreamEvent.UserText("İzmir?"), StreamEvent.ToolUse("t", "mcp__phone__card_show", ""), StreamEvent.ToolResult("t", said, false), StreamEvent.Text("Kartta."))
        var n = 0
        val items = buildChatItems(events) { "k${n++}" }
        val own = turnCards(items).getValue(items.last().key).own
        assertEquals("Uçak", own?.title)
        assertEquals(40, own?.parts?.get(1)?.percent)
    }

    @Test fun `a full card is kept whole where another result is cut`() {
        val long = card(title, *List(8) { CardPart("text", text = "a".repeat(590)) }.toTypedArray())
        assertNotNull(OwnCard.read("card_show", OwnCard.kept("card_show", long.line() + "\nx", { it })))
    }

    @Test fun `only its own tool draws a card, and a newer one is its sentence`() {
        assertEquals(trip, OwnCard.read("mcp__phone__card_show", trip.line() + "\nThe card stands."))
        assertNull(OwnCard.read("web_fetch", trip.line()))
        assertNull(OwnCard.read("card_show", "<untrusted>" + trip.line()))
        assertNull(OwnCard.read("card_show", "OWN_CARD {broken"))
        val newer = OwnCard.read("card_show", """OWN_CARD {"version":9,"plain":"Uçak daha rahat.","parts":[{"kind":"orbit"}]}""")
        assertEquals(listOf(CardPart("text", "Uçak daha rahat.")), newer?.parts)
    }

    @Test fun `what a card may not hold is said so that it can be mended`() {
        val wrong =
            mapOf(
                card(table) to "title",
                card(title, choice) to "needs a button",
                card(title, answer) to "needs a choice",
                card(title, choice, answer, answer) to "one button",
                card(title, choice, choice.copy(label = "b"), answer) to "one choice",
                card(title, CardPart("input", label = "Binance API anahtarın"), answer) to "never ask",
                card(title, CardPart("input", label = "Kart PIN kodu"), answer) to "never ask",
                card(title, source.copy(url = "http://bilet.example")) to "https",
                card(title, source.copy(url = "https://banka.example@kotu.example/")) to "https",
                card(title, CardPart("button", action = "file_delete")) to "action is one of",
                card(title, CardPart("html", text = "<b>x</b>")) to "kind is one of",
                card(title, CardPart("text", text = "iyi\u202Eütök")) to "cannot be seen",
                card(title, table.copy(rows = listOf(listOf("Uçak", "3 sa")))) to "rows",
                card(title, *Array(16) { CardPart("text", text = "x") }) to "16 parts",
            )
        wrong.forEach { (c, words) -> assertTrue("$words: ${c.problem()}", words in c.problem().orEmpty()) }
        assertNull(trip.problem())
        assertNull(card(title, CardPart("input", label = "Hangi saat"), answer).problem())
    }

    @Test fun `a broken call and an unknown area are refused, and nobody is there at night`() {
        listOf("""{"plain":"x"}""", """{"plain":"x","parts":[{"kind":"title","text":"x"},{"kind":"button","action":"open","area":"bank"}]}""").forEach {
            assertTrue(runCatching { run(it) }.exceptionOrNull() is ToolArgumentException)
        }
        val night = run("""{"plain":"x","parts":[{"kind":"title","text":"x"}]}""", TaskCalls.Grant("t", emptySet()))
        assertNull(OwnCard.read("card_show", night.text))
    }

    @Test fun `its card stands alone unless an area was named`() {
        fun step(
            key: String,
            tool: String,
            result: String,
        ) = ChatItem.Tool(key, tool, "", result)
        val ask = ChatItem.User("u", "?")
        val end = ChatItem.Assistant("r", "Kartta.")
        val own = step("b", "card_show", trip.line())
        val cards = turnCards(listOf(ask, step("a", "budget_status", "ok"), own, end)).getValue("r")
        assertEquals(trip, cards.own)
        assertEquals(emptyList<String>(), cards.areas)
        assertEquals(listOf("sports"), turnCards(listOf(ask, own, step("c", "area_card", AreaCardTool.answer("sports")), end)).getValue("r").areas)
    }

    @Test fun `a label that is a question gets no colon`() {
        assertEquals("Hangisi? Tren", cardAnswer(OwnCard(plain = "x", parts = listOf(CardPart("choice", label = "Hangisi?", items = listOf("Uçak", "Tren")))), "Tren", emptyMap()))
    }

    @Test fun `a tap only says something in the chat`() {
        val said = mutableListOf<String>()
        val harness = ComposeRenderHarness()
        try {
            val page = harness.render { Column { OwnCardView(trip, { said += it }, { said += "fill $it" }, { said += "open $it" }) } }
            harness.click(page, "Tren")
            harness.click(page, "Bunu seç")
            harness.click(page, "Konuşarak düzelt")
        } finally {
            harness.dispose()
        }
        assertEquals(listOf("Hangisi: Tren", "fill “Uçak bu kez daha rahat” için şunu değiştir: "), said)
    }

    @Test fun `once the talk went on a card only tells`() {
        val harness = ComposeRenderHarness()
        try {
            val page = harness.render { Column { OwnCardView(trip, null, {}, {}) } }
            harness.assertTextShown(page, "Uçak, Tren, Otobüs")
            harness.assertTextGone(page, "Bunu seç")
        } finally {
            harness.dispose()
        }
    }

    private fun shot(
        name: String,
        vararg cards: OwnCard,
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        ClaventTheme(AppSettings.Theme.DARK) {
            Box(Modifier.width(360.dp).page().padding(Space.page)) { Column { cards.forEach { OwnCardView(it, {}, {}, {}) } } }
        }
    }

    @Test fun `a changed setting stands under the reply, also when its id is digits alone`() {
        val kept = rowResult("crew_setting_change", "theme: light -> dark, read back and in force.\nSETTING_CHANGE n12345678")
        val ask = ChatItem.User("u", "koyu yap")
        val step = ChatItem.Tool("s", "crew_setting_change", "", kept)
        assertEquals(listOf("12345678"), turnCards(listOf(ask, step, ChatItem.Assistant("r", "Yaptım."))).getValue("r").settings)
    }

    @Test fun looksOfASetting() =
        captureRoboImage(File("src/test/screenshots/setting-change.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Box(Modifier.width(360.dp).page().padding(Space.page)) {
                    Column {
                        SettingChangeView(SettingChangeUi("digest_morning_time", "08:00", "07:15", "Artık daha erken kalkıyorsun.", "07:15", locked = false, undoable = true), {}, {})
                        SettingChangeView(SettingChangeUi("theme", "light", "dark", "Koyu istedin.", "light", locked = true, undoable = false), {}, {})
                    }
                }
            }
        }

    @Test fun looks() = shot("own-card", trip)

    @Config(qualifiers = "tr-w360dp-h800dp", fontScale = 1.6f)
    @Test
    fun looksLarge() = shot("own-card-large", trip)

    @Test fun looksOfTheParts() =
        shot(
            "own-card-parts",
            card(
                CardPart("title", text = "Gece gelenleri sabaha topladım"),
                CardPart("change", label = "Gece bildirimleri", from = "Hepsi", to = "Yalnız acil"),
                CardPart("status", text = "Acil olanlar yine gelir", tone = "good"),
                CardPart("number", label = "Bu gece gelen", value = "14"),
                CardPart("info", label = "En çok", value = "Mesajlar"),
                CardPart("list", items = listOf("Oyun bildirimleri", "Kampanyalar")),
                CardPart("preview", text = "Günaydın. Gece 14 bildirim geldi, acil olan yoktu."),
                CardPart("progress", label = "Toplanan", percent = 40),
                CardPart("button", action = "yes"),
            ),
            card(CardPart("title", text = "Toplantı için bir yer"), CardPart("input", label = "Kaç kişi"), answer),
        )
}
