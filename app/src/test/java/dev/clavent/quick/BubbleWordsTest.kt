package dev.clavent.quick

import android.content.Context
import android.content.res.Configuration
import dev.clavent.bubble.bubblePillLabel
import dev.clavent.chat.ChatItem
import dev.clavent.chat.ChatWork
import dev.clavent.chat.StepState
import dev.clavent.chat.StreamEvent
import dev.clavent.chat.ToolStep
import dev.clavent.chat.TurnEnd
import dev.clavent.chat.chatWork
import dev.clavent.chat.turnEnd
import dev.clavent.chat.turnTools
import dev.clavent.chat.turnWork
import dev.clavent.mcp.AgentStatus
import dev.clavent.mcp.Doing
import dev.clavent.policy.ApprovalCenter
import dev.clavent.ui.ScreenshotTestApplication
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

/** Every sentence of the bubble while a task runs, waits and ends. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class BubbleWordsTest {
    private lateinit var words: Words

    @Before fun turkish() = speak("tr")

    private fun speak(tag: String) {
        val app = RuntimeEnvironment.getApplication()
        val context: Context =
            app.createConfigurationContext(
                Configuration(app.resources.configuration).apply {
                    setLocale(Locale.forLanguageTag(tag))
                },
            )
        words = { id, args -> context.getString(id, *args) }
        AgentStatus.init { id, args -> context.getString(id, *args) }
    }

    private fun tool(
        name: String,
        summary: String = "",
        result: String? = "ok",
        error: Boolean = false,
    ) = ChatItem.Tool("k$name$summary$result", name, summary, result, error)

    private fun user(queued: Boolean = false) = ChatItem.User("u$queued", "bir şey yap", queued = queued)

    private fun work(vararg items: ChatItem) = turnWork(turnTools(items.toList()))

    private fun pill(
        work: ChatWork,
        doing: Doing? = null,
        paused: Boolean = false,
        waiting: Boolean = false,
    ) = bubblePillLabel(bubbleRows(work, bubbleLine(work, doing, paused, words), waiting), bubbleHeader(work, waiting, paused, words))

    @Test fun `the engine's own tools show too, not only the phone's`() {
        assertEquals("İnternette aranıyor", pill(work(user(), tool("web_search", "query: hava", result = null))))
        assertEquals("WhatsApp açılıyor", pill(work(user(), tool("app_open", "name: WhatsApp", result = null))))
        assertEquals("Düşünüyor", pill(work(user(), tool("web_search"))))
    }

    @Test fun `the phone's step wins over the call that contains it`() {
        assertEquals("Metin yazılıyor", pill(work(user(), tool("screen_do", result = null)), Doing("Metin yazılıyor")))
    }

    @Test fun `paused says so, and no step is shown as running`() {
        val w = work(user(), tool("screen_tap", result = null))
        assertEquals("Duraklatıldı", pill(w, paused = true))
        assertFalse(bubbleRows(w, bubbleLine(w, null, true, words), waiting = false).any { it.state == StepState.ACTIVE })
    }

    @Test fun `while an answer is awaited no step is shown as running`() {
        val w = work(user(), tool("screen_read"), tool("notif_reply", "text: geliyorum", result = null))
        val rows = bubbleRows(w, bubbleLine(w, null, false, words), waiting = true)
        assertEquals(listOf("Ekran okundu" to StepState.DONE), rows.map { it.text to it.state })
        assertEquals("Görev beklemede", bubbleHeader(w, waiting = true, paused = false, words))
    }

    @Test fun `the header and the list never say the same`() {
        val w = work(user(), tool("screen_read"), tool("app_open", "name: WhatsApp", result = null))
        val rows = bubbleRows(w, bubbleLine(w, null, false, words), waiting = false)
        assertEquals(listOf("Ekran okundu", "WhatsApp açılıyor"), rows.map { it.text })
        assertFalse(bubbleHeader(w, false, false, words) in rows.map { it.text })
    }

    @Test fun `a step that just ended is not ticked off while it is still on show`() {
        val w = work(user(), tool("web_search"), tool("screen_read"))
        val held = BubbleLine("Ekran okunuyor", BubbleLine.Kind.STEP)
        assertEquals(listOf("İnternette arandı", "Ekran okunuyor"), bubbleRows(w, held, waiting = false).map { it.text })
    }

    @Test fun `only what worked out is ticked off, the same thing once, and nothing of the task before`() {
        val w =
            work(
                user(), tool("calendar_add"), user(), tool("screen_read"), tool("screen_tap"), tool("screen_tap", "text: a"),
                tool("web_fetch", error = true), tool("todo_write"), user(queued = true),
            )
        assertEquals(listOf("Ekran okundu", "Ekrana dokunuldu"), bubbleRows(w, null, waiting = true).map { it.text })
    }

    @Test fun `several tasks are counted, their steps and lists are not mixed`() {
        val a = work(user(), tool("web_search", result = null))
        val both = chatWork(listOf(true to a, true to a, false to a))
        assertEquals("2 görev çalışıyor", pill(both))
        assertEquals(emptyList<Any>(), bubbleRows(both, bubbleLine(both, null, false, words), waiting = false))
        assertNull(bubblePercent(StreamEvent.Steps(1, 4), running = 2))
        assertEquals("İnternette aranıyor", pill(chatWork(listOf(false to a, true to a))))
    }

    @Test fun `a percent needs a real list with something done and something left`() {
        assertNull(bubblePercent(null))
        assertNull(bubblePercent(StreamEvent.Steps(0, 0)))
        assertNull(bubblePercent(StreamEvent.Steps(0, 1)))
        assertNull(bubblePercent(StreamEvent.Steps(0, 4)))
        assertNull(bubblePercent(StreamEvent.Steps(3, 3)))
        assertEquals(67, bubblePercent(StreamEvent.Steps(2, 3)))
    }

    @Test fun `nothing runs, nothing is said`() = assertNull(bubbleLine(ChatWork(), null, false, words))

    @Test fun `a turn says how it ended`() {
        val did = listOf(user(), tool("screen_tap"))

        fun said(
            stopped: Boolean = false,
            error: Boolean = false,
            unsure: Boolean = false,
            items: List<ChatItem> = did,
        ) = words(turnEndText(turnEnd(stopped, error, unsure, items)), emptyArray())
        assertEquals("Görev tamamlandı", said())
        assertEquals("Yanıt hazır", said(items = listOf(tool("screen_tap"), user())))
        assertEquals("Durduruldu", said(stopped = true, error = true))
        assertEquals("Görev tamamlanamadı", said(error = true))
        assertEquals("Sonucu kontrol et", said(unsure = true))
    }

    @Test fun `every end has a face of its own kind`() {
        assertEquals(BubbleMood.DONE, bubbleMood(null, waiting = false, listening = false, end = TurnEnd.DONE))
        assertEquals(BubbleMood.FAILED, bubbleMood(null, waiting = false, listening = false, end = TurnEnd.FAILED))
        assertEquals(BubbleMood.IDLE, bubbleMood(null, waiting = false, listening = false, end = TurnEnd.STOPPED))
    }

    private fun ask(
        tool: String,
        detail: String,
        title: String = "Clavent: $tool",
    ) = bubbleApproval(ApprovalCenter.Pending(1, tool, title, detail, CompletableDeferred()), words)

    @Test fun `the strip asks without ids, JSON or what would be typed`() {
        val calls =
            listOf(
                ask("screen_type", """screen_type {"text":"şifrem 1234"}""") to "Metin yazılsın mı?",
                ask("screen_tap", """screen_tap {"node":"w12_n4"}""") to "Ekrana dokunulsun mu?",
                ask("mcp__phone__android_shell", "ls /sdcard") to "Komut çalışsın mı?",
                ask("notif_reply", "geliyorum", "Bu yanıt gönderilsin mi? (Ayşe)") to "Mesaj gönderilsin mi?",
                ask("some_new_tool", """some_new_tool {"id":7}""") to "Onayın gerekiyor",
            )
        calls.forEach { (ui, want) -> assertEquals(want, ui.short) }
        calls.forEach { (ui, _) ->
            assertFalse(ui.title, '_' in ui.title || '{' in ui.title)
            assertFalse(ui.detail, '{' in ui.detail)
        }
        assertEquals("", ask("screen_tap", """screen_tap {"node":"w12_n4"}""").detail)
        // What is approved stays readable in the opened card.
        assertEquals("ls /sdcard", ask("android_shell", "ls /sdcard").detail)
        assertEquals("geliyorum", ask("notif_reply", "geliyorum").detail)
    }

    @Test fun `every sentence is whole and short in both languages`() {
        listOf("tr", "en").forEach { tag ->
            speak(tag)
            val said =
                TurnEnd.entries.map { words(turnEndText(it), emptyArray()) } + bubbleHeader(ChatWork(), true, false, words) +
                    bubbleHeader(ChatWork(1), false, false, words) + pill(ChatWork(1))
            said.forEach { assertTrue(it, it.isNotBlank() && it.length <= 26 && !it.endsWith("…")) }
        }
    }

    @Test fun `the summary of a call gives its argument back`() {
        assertEquals(setOf("name"), ToolStep("app_open", "name: WhatsApp").args.keys)
        assertTrue(ToolStep("app_open", "").args.isEmpty())
    }

    // ---- steady

    private var now = 0L
    private val steady = SteadyLine { now }

    private fun step(text: String) = BubbleLine(text, BubbleLine.Kind.STEP)

    private val thinking = BubbleLine("Düşünüyor", BubbleLine.Kind.THINKING, broad = true)

    @Test fun `quick steps do not flicker, the skipped one never shows`() {
        steady.offer(step("A"))
        now = 100
        steady.offer(step("B"))
        now = 200
        steady.offer(step("C"))
        assertEquals("A", steady.shown?.text)
        assertEquals(1_000L, steady.waitMs())
        now = 1_200
        assertTrue(steady.tick())
        assertEquals("C", steady.shown?.text)
        assertNull(steady.waitMs())
    }

    @Test fun `a short gap between steps does not fall back to thinking`() {
        steady.offer(step("A"))
        now = 5_000
        steady.offer(thinking)
        now = 5_600
        steady.offer(step("B"))
        assertEquals("B", steady.shown?.text)
        now = 9_000
        steady.offer(thinking)
        now = 10_500
        steady.tick()
        assertEquals("Düşünüyor", steady.shown?.text)
    }

    @Test fun `the end, a pause and going on are told at once`() {
        steady.offer(step("A"))
        now = 10
        steady.offer(BubbleLine("Duraklatıldı", BubbleLine.Kind.PAUSED))
        assertEquals("Duraklatıldı", steady.shown?.text)
        now = 20
        steady.offer(step("B"))
        assertEquals("B", steady.shown?.text)
        steady.offer(null)
        assertNull(steady.shown)
        assertNull(steady.waitMs())
    }
}
