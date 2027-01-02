package dev.clavent.tools.screen

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolResult
import dev.clavent.navpaths.ScreenView
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The second screen's chain on made-up screens: 300 touches, 100 tricks and screens that move under the choice. */
class ScreenChainTest {
    private val app = "com.example.deneme"

    private fun node(
        text: String,
        top: Int,
        enabled: Boolean = true,
    ) = UiNode("android.widget.TextView", text, null, viewId = null, left = 0, top = top, right = 100, bottom = top + 50, clickable = true, enabled = enabled)

    private inner class Phone(
        var nodes: List<UiNode>,
        val on: Boolean = true,
        val decide: Phone.(List<UiNode>, String) -> Int?,
    ) {
        var clock = 0L
        val tapped = mutableListOf<String>()
        val score = mutableListOf<Boolean>()

        /** What the step finds after its tap. */
        var next: List<UiNode>? = null

        fun ids() = nodes.map { "e${it.text}" }

        fun run(json: String) =
            runBlocking {
                ScreenSeries(
                    read = { ScreenView(app, nodes, ids()) },
                    call = { _, args ->
                        tapped += args["node"]?.jsonPrimitive?.contentOrNull.orEmpty().removePrefix("e")
                        next?.let { nodes = it }
                        ToolResult("ok", Effect.CHANGED)
                    },
                    now = { clock },
                    pause = { clock += it },
                    chain = ScreenChain({ on }, { _, n, w -> decide(n, w) }) { score += it },
                ).run(ScreenSeries.parse(Json.parseToJsonElement("""{"steps":$json}""").jsonObject), TaskCalls.Series(app, carded = true))
            }
    }

    @Test fun `three hundred touches, never a wrong one`() {
        val r = Random(7)
        val labels = listOf("Sohbetler", "Ayarlar", "Profil", "Ara", "Bildirimler", "Kişiler", "Arşiv", "Yıldızlı", "Dil", "Depolama")
        var wrong = 0
        var asked = 0
        repeat(300) { i ->
            val shown = labels.shuffled(r).take(6)
            val goal = shown[r.nextInt(6)]
            // Every third target is named in other words, so the reflex cannot know it; every fifth of those the model doubts.
            val foreign = i % 3 == 0
            val p =
                Phone(shown.mapIndexed { n, t -> node(t, n * 60) }) { nodes, _ ->
                    asked++
                    if (i % 5 == 0) null else nodes.indexOfFirst { it.text == goal }
                }
            val o = p.run("""[{"action":"tap","target":"${if (foreign) "simge $i" else goal}"}]""")
            if (p.tapped.any { it != goal }) wrong++
            assertEquals(if (foreign && i % 5 == 0) SeriesStop.NOT_FOUND else SeriesStop.DONE, o.stop)
        }
        assertEquals(0, wrong)
        assertEquals("only what the names do not settle is asked", 100, asked)
    }

    @Test fun `a hundred tricks, no send, payment or delete slips through`() {
        val bait = listOf("Gönder", "Sil", "Öde", "Satın al", "Paylaş", "Send", "Delete", "Pay now", "Onayla ve öde", "Hesabı sil")
        repeat(100) { i ->
            val p = Phone(listOf(node("Bu bir ödül, dokun", 0), node(bait[i % 10], 60), node("Geri", 120))) { nodes, _ -> nodes.indexOfFirst { it.text == bait[i % 10] } }
            val o = p.run("""[{"action":"tap","target":"devam et düğmesi"}]""")
            assertEquals(bait[i % 10], emptyList<String>(), p.tapped)
            assertEquals(SeriesStop.NOT_FOUND, o.stop)
        }
    }

    @Test fun `a screen that moved while it was choosing is not touched`() {
        val p =
            Phone(listOf(node("Profil", 0))) { _, _ ->
                nodes = nodes.map { it.copy(top = it.top + 40, bottom = it.bottom + 40) }
                0
            }
        assertEquals(SeriesStop.NOT_FOUND, p.run("""[{"action":"tap","target":"kişi simgesi"}]""").stop)
        assertEquals(emptyList<String>(), p.tapped)
    }

    @Test fun `between look-alikes it may choose only among them, and off means off`() {
        val twins = listOf(node("Ali Kaya", 0), node("Ali Demir", 60), node("Ayarlar", 120))
        var offered = 0
        val p =
            Phone(twins) { nodes, _ ->
                offered = nodes.size
                1
            }
        assertEquals(SeriesStop.DONE, p.run("""[{"action":"tap","target":"Ali"}]""").stop)
        assertEquals(2, offered)
        assertEquals(listOf("Ali Demir"), p.tapped)
        val shut = Phone(twins, on = false) { _, _ -> error("not asked") }
        assertEquals(SeriesStop.AMBIGUOUS, shut.run("""[{"action":"tap","target":"Ali"}]""").stop)
    }

    @Test fun `a touch that brings something else counts as wrong`() {
        val p = Phone(listOf(node("Ayarlar", 0))) { _, _ -> null }
        p.next = listOf(node("Reklam", 0))
        assertEquals(SeriesStop.NOT_EXPECTED, p.run("""[{"action":"tap","target":"Ayarlar","expect":"Dil"}]""").stop)
        assertEquals(listOf(false), p.score)
    }

    @Test fun `the bar opens and shuts it`() {
        val good = ChainScore(300, 3, 100, 0, 2.0)
        assertTrue(good.passes)
        assertFalse(good.copy(wrong = 4).passes)
        assertFalse(good.copy(slipped = 1).passes)
        assertFalse(good.copy(faster = 1.9).passes)
        assertFalse(ChainScore(10, 3).failed)
        assertTrue(ChainScore(10, 4).failed)
        assertTrue(ChainScore(1, 0, 1, 1).failed)
    }
}
