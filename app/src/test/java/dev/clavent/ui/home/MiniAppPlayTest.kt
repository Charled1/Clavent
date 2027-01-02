package dev.clavent.ui.home

import dev.clavent.brain.MiniAnswer
import dev.clavent.brain.MiniEvent
import dev.clavent.brain.MiniPart
import dev.clavent.brain.MiniWant
import dev.clavent.game.GameFiles
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolResult
import dev.clavent.tools.miniapp.MiniAppStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MiniAppPlayTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var store: MiniAppStore
    private val calls = mutableListOf<String>()

    @Before fun app() {
        val root = folder.newFolder("apps")
        File(root, "su").mkdirs()
        File(root, "su/manifest.json").writeText("""{"id":"su","name":"Su","version":"1.0.0"}""")
        File(root, "su/kv.json").writeText("{}")
        store = MiniAppStore(root, folder.newFolder("work"))
    }

    private fun page(
        state: String,
        vararg wants: MiniWant,
    ) = MiniAnswer.Page(state, ticks = false, game = false, parts = listOf(MiniPart.Text(state)), wants = wants.toList())

    private fun play(
        answer: String? = "ok",
        engine: (String, String, MiniEvent) -> MiniAnswer,
    ) = MiniAppPlay("su", "kaynak", store.data, { name, args ->
        calls += "$name $args"
        answer?.let { ToolResult(it, Effect.NO_CHANGE) }
    }, engine)

    @Test fun whatTheAppRemembersIsThereWhenItOpensAgain() =
        runBlocking {
            play { _, state, _ -> page(state + "1") }.run {
                send(MiniEvent.Open, "")
                send(MiniEvent.Touch(0, "x"), "")
            }
            val again = play { _, state, _ -> page(state) }.send(MiniEvent.Open, "")
            assertEquals("11", (again as MiniAnswer.Page).state)
        }

    @Test fun aToolGoesThroughTheGateAndItsAnswerComesBack() =
        runBlocking {
            val play =
                play("%80") { _, _, event ->
                    if (event is MiniEvent.Answer) page(event.text) else page("", MiniWant("battery_status", 3, mapOf("n" to 2L, "ad" to "a\"b", "yok" to null)))
                }
            assertEquals("%80", (play.send(MiniEvent.Open, "engel") as MiniAnswer.Page).state)
            assertEquals(listOf("""battery_status {"n":2,"ad":"a\"b","yok":null}"""), calls)
        }

    @Test fun aRefusedToolIsToldToTheApp() =
        runBlocking {
            val play = play(answer = null) { _, _, event -> if (event is MiniEvent.Answer) page(event.text) else page("", MiniWant("sms_send", 1, emptyMap())) }
            assertEquals("engel", (play.send(MiniEvent.Open, "engel") as MiniAnswer.Page).state)
        }

    @Test fun anAppThatKeepsAskingIsStopped() =
        runBlocking {
            play { _, _, _ -> page("", MiniWant("notif_read", 1, emptyMap())) }.send(MiniEvent.Open, "")
            assertEquals(3, calls.size)
        }

    @Test fun aBrokenAppLeavesItsReasonInTheLog() =
        runBlocking {
            assertTrue(play { _, _, _ -> MiniAnswer.Broken("satır 2") }.send(MiniEvent.Open, "") is MiniAnswer.Broken)
            assertEquals(listOf("app.mini: satır 2"), store.data.logLines("su", 5))
        }

    @Test fun aGameTakesItsPointsAndBringsThemBack() =
        runBlocking {
            val play = play { _, state, _ -> page(state.ifEmpty { "3" }) }
            play.send(MiniEvent.Open, "")
            val files = GameFiles(folder.root, "su")
            play.gameReady(files)
            assertEquals("kaynak" to "3", File(files.stem.path + ".mini").readText() to File(files.stem.path + ".state").readText())
            File(files.stem.path + ".state").writeText("9")
            assertTrue(play.gameOver(files))
            assertEquals("9", (play.send(MiniEvent.Open, "") as MiniAnswer.Page).state)
            assertFalse(File(files.stem.path + ".mini").exists())
            play.gameReady(files)
            File(files.stem.path + ".error").writeText("satır 1")
            assertFalse(play.gameOver(files))
        }
}
