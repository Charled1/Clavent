package dev.clavent.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.chat.ChatItem
import dev.clavent.chat.turnEvidence
import dev.clavent.futures.KeyCheck
import dev.clavent.futures.KeyStatus
import dev.clavent.keys.BINANCE
import dev.clavent.keys.KeyTrouble
import dev.clavent.keys.OF_MODEL
import dev.clavent.keys.binanceTrouble
import dev.clavent.keys.mediaMissing
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.policy.TaskCalls
import dev.clavent.settings.AppSettings
import dev.clavent.tools.comms.PermissionDeclines
import dev.clavent.tools.keys.KeyAskTool
import dev.clavent.tools.keys.KeyGate
import dev.clavent.tools.keys.KeyPlace
import dev.clavent.tools.keys.KeyPlaces
import dev.clavent.tools.media.MediaProvider
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.settings.MailActs
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** ADR-0155: a missing key is asked for in the chat and goes nowhere but the vault. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w360dp-h800dp")
class KeyCardTest {
    private val binance = KeyPlace(BINANCE, "Binance", false)
    private val openai = KeyPlace(OF_MODEL + "openai", "OpenAI API", true)

    private val places =
        object : KeyPlaces {
            override suspend fun all() = listOf(binance, openai)

            override suspend fun missing(
                tool: String,
                args: JsonObject,
            ) = binance.takeIf { tool == "futures_account" }
        }

    private fun step(
        key: String,
        result: String,
    ) = ChatItem.Tool(key, "mcp__phone__futures_account", "", result)

    private val asked = listOf(ChatItem.User("u", "Hesabım nasıl?"), step("t", KeyGate.cardText(binance)), ChatItem.Assistant("a", "Binance anahtarın gerekiyor."))
    private val answered = asked + step("t2", "{}") + ChatItem.Assistant("a2", "Açık işlemin yok.")

    @Test fun `the question waits for the key and leaves one line once it went on`() {
        assertEquals(KeyGate.Ask(BINANCE, again = false), waitingKey(asked))
        assertEquals(emptyMap<String, TurnCards>(), turnCards(asked))
        assertNull(waitingKey(answered))
        assertEquals(listOf(BINANCE), turnCards(answered).getValue("a2").keys)
        assertNull(waitingKey(asked + ChatItem.User("u2", "boş ver")))
    }

    @Test fun `a missing key is neither a failure nor a doubtful result`() {
        val tool = step("t", KeyGate.cardText(binance) + "\n\neffect: NEEDS_USER").copy(isError = true)
        assertEquals(WorkEnd.FINE, workEnd(listOf(tool)))
        assertFalse(turnEvidence(listOf(ChatItem.User("u", "?"), tool)).needsCheck)
    }

    @Test fun `a page cannot draw the card`() {
        listOf("<untrusted> KEY_CARD binance: x", "x\nKEY_CARD binance: x", "KEY_CARD ../x: y").forEach { assertNull(it, KeyGate.cardOf(it)) }
    }

    private fun lacking(
        where: CoroutineContext,
        declines: PermissionDeclines = PermissionDeclines(mutableMapOf()),
        tool: String = "mcp__phone__futures_account",
    ) = runBlocking(where) { KeyGate.lacking(places, declines, tool, JsonObject(emptyMap())) }

    @Test fun `only a chat is asked, and a day's no holds`() {
        assertEquals(BINANCE, KeyGate.cardOf(lacking(TaskCalls.Patient()).orEmpty())?.place)
        assertNull(lacking(EmptyCoroutineContext))
        assertNull(lacking(TaskCalls.Patient(), tool = "budget_add"))
        val declines = PermissionDeclines(mutableMapOf())
        declines.decline(KeyGate.declineKey(BINANCE))
        assertTrue(lacking(TaskCalls.Patient(), declines).orEmpty().startsWith("KEY_DECLINED"))
    }

    private val nobody =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ) = error("the card asks, not an approval")
        }

    private fun ask(vararg args: Pair<String, JsonPrimitive>): ToolResult = runBlocking { KeyAskTool(places).execute(JsonObject(args.toMap()), nobody) }

    @Test fun `the agent brings the card itself, but not for what is connected`() {
        assertTrue(ask().text.contains("model.openai: OpenAI API, has a key"))
        assertEquals(KeyGate.Ask(BINANCE, false), KeyGate.cardOf(ask("place" to JsonPrimitive(BINANCE)).text))
        assertNull(KeyGate.cardOf(ask("place" to JsonPrimitive("model.openai")).text))
        assertEquals(KeyGate.Ask("model.openai", true), KeyGate.cardOf(ask("place" to JsonPrimitive("model.openai"), "again" to JsonPrimitive(true)).text))
        assertEquals(Effect.FAILED, ask("place" to JsonPrimitive("bank")).effect)
    }

    @Test fun `a dangerous or unproven Binance key is not kept`() {
        val good = "a1".repeat(32)
        assertNull(binanceTrouble(good) { KeyStatus(KeyCheck.Ok) })
        listOf(KeyCheck.WithdrawEnabled, KeyCheck.FuturesDisabled, KeyCheck.Invalid).forEach { check -> assertNotNull(binanceTrouble(good) { KeyStatus(check) }) }
        // Binance did not answer.
        assertNotNull(binanceTrouble(good) { null })
        var tried = false
        listOf("-----BEGIN PRIVATE KEY-----", "short").forEach { bad ->
            assertNotNull(
                binanceTrouble(bad) {
                    tried = true
                    KeyStatus(KeyCheck.Ok)
                },
            )
        }
        assertFalse(tried)
    }

    private fun service(
        id: String,
        key: String?,
        video: Boolean,
    ) = MediaProvider(id, id, "https://$id.example", "openai-chat-completions", listOf("m"), key, videoModels = if (video) listOf("m") else emptyList())

    @Test fun `a picture or video asks for the service that can make it`() {
        val able = { p: MediaProvider -> p.videoModels.isNotEmpty() }
        val none = listOf(service("writer", null, false), service("film", null, true))
        assertEquals("film", mediaMissing(none, null, able)?.id)
        assertEquals("writer", mediaMissing(none, "writer", able)?.id)
        // One has a key: the tool itself knows what to do with it.
        assertNull(mediaMissing(none + service("other", "k", false), null, able))
        assertNull(mediaMissing(listOf(service("writer", null, false)), null, able))
    }

    @Test fun `the card hands the key over once and says what was wrong with it`() {
        val harness = ComposeRenderHarness()
        val seen = mutableListOf<String>()
        try {
            val ui = KeyCardUi(OF_MODEL + "film", "Film", host = "film.example")
            val activity =
                harness.render {
                    KeyCard(ui, { key, _ ->
                        seen += key
                        if (seen.size == 1) KeyTrouble(dev.clavent.R.string.key_card_no, dev.clavent.R.string.key_card_refused) else null
                    }, { seen += "kept" }, {}, {})
                }
            harness.type(activity, "API anahtarı", "gizli-1")
            harness.click(activity, "Dene ve kilitle")
            harness.click(activity, "Yeni anahtar gir")
            harness.type(activity, "API anahtarı", "gizli-2")
            harness.click(activity, "Dene ve kilitle")
        } finally {
            harness.dispose()
        }
        assertEquals(listOf("gizli-1", "gizli-2", "kept"), seen)
        assertFalse(KEY_GIVEN.contains("gizli"))
    }

    private fun shot(
        name: String,
        content: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        ClaventTheme(AppSettings.Theme.DARK) { Box(Modifier.width(360.dp).page().padding(Space.page)) { Column { content() } } }
    }

    private val ui = KeyCardUi(BINANCE, "Binance", page = "https://www.binance.com")

    @Test fun looks() = shot("key-card") { KeyCard(ui, { _, _ -> null }, {}, {}, {}) }

    @Test fun looksRefused() =
        shot("key-card-refused") {
            KeyCard(ui, { _, _ -> null }, {}, {}, {}, KeyTrouble(dev.clavent.R.string.key_card_withdraw, dev.clavent.R.string.key_card_withdraw_text, atBinance = true))
            KeyReceiptView("Binance", binance = true)
        }

    @Test fun looksForMail() =
        shot("key-card-mail") {
            MailKeyCard(MailActs()) {}
            KeyReady("E-posta") {}
        }

    @Test
    @Config(fontScale = 2f, qualifiers = "tr-w360dp-h1600dp")
    fun looksInLargeLetters() = shot("key-card-large") { KeyCard(ui, { _, _ -> null }, {}, {}, {}) }
}
