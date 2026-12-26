package dev.clavent.ui.chat

import dev.clavent.chat.ChatItem
import dev.clavent.chat.JobInfo
import dev.clavent.chat.StreamParser
import dev.clavent.memory.MemoryRecall
import dev.clavent.ui.groupTools
import dev.clavent.ui.typedText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Design plan Faz 2: steps in plain words, the result first, next-step buttons, and a hint while typing. */
class ChatLookTest {
    @Test fun workStaysTogetherWithoutLosingDetailsOrCrossingAnAnswer() {
        val work =
            listOf(
                ChatItem.Reasoning("a", "checking"),
                ChatItem.Tool("b", "read", "record"),
                ChatItem.Reasoning("c", "saving"),
                ChatItem.Tool("d", "write", "record"),
            )
        val messages = work + ChatItem.Assistant("e", "Saved") + ChatItem.Reasoning("f", "next")
        val groups = groupTools(messages)
        assertEquals(listOf(4, 1, 1), groups.map { it.size })
        assertEquals(messages, groups.flatten())
        assertTrue(groupTools(listOf(work[0], work[2])).all { it.size == 1 })
    }

    /** 2026-12-26: every command cut the steps in two and stood between them in a box of its own. */
    @Test fun `a command stays inside the steps it belongs to`() {
        val ended = JobInfo("j", "bash", "ls -la; command -v ffprobe", 0, "completed", 0, "exit code: 0")
        val work =
            listOf(
                ChatItem.Tool("a", "dsh_bash", "ls", result = "ok"),
                ChatItem.Job("b", ended),
                ChatItem.Tool("c", "file_list", "Download", result = "ok"),
                ChatItem.Job("d", ended.copy(id = "k", status = JobInfo.RUNNING, finishedAt = null)),
            )
        assertEquals(listOf(4, 1), groupTools(work + ChatItem.Assistant("e", "Bitti")).map { it.size })
        assertEquals("a job alone is a line of its own", 1, groupTools(listOf(work[1])).single().size)
        val tools = work.filterIsInstance<ChatItem.Tool>()
        assertEquals(WorkEnd.FINE, workEnd(tools, listOf(ended)))
        assertEquals("a command that broke after its step still shows", WorkEnd.SOME_FAILED, workEnd(tools, listOf(ended.copy(status = "failed"))))
    }

    @Test fun introductionAloneDoesNotHideWhatWasSaved() {
        assertNull(ResultFirst.split("Kaydettim:\n\n" + "Market harcaması. ".repeat(30) + "\n\nBitti."))
    }

    @Test fun `a series says which steps it did`() {
        fun line(steps: String) = StepText.arg(StreamParser.summarize(Json.parseToJsonElement("""{"steps":$steps}""") as JsonObject))
        assertEquals(
            "Ayarlar › Pil",
            line("""[{"action":"open","app":"Ayarlar"},{"action":"scroll","direction":"down"},{"action":"tap","target":"Pil"},{"action":"collect"}]"""),
        )
        assertNull(line("""[{"action":"scroll","direction":"down"}]"""))
        assertNull("a list sent as text is not shown raw", line("\"[{}]\""))
    }

    @Test fun `a long reply opens with its first paragraph as the result`() {
        val text = "BEKLE: teyit gelmeden giriş yok. Test geçti, 5 rol çalıştı.\n\n" + "## Ayrıntı\n\n" + "Uzun açıklama ".repeat(40)
        val (head, rest) = ResultFirst.split(text)!!
        assertEquals("BEKLE: teyit gelmeden giriş yok. Test geçti, 5 rol çalıştı.", head)
        assertTrue(rest.startsWith("## Ayrıntı"))
        assertNull(ResultFirst.split("Tamam, sesi açtım."))
        assertNull(ResultFirst.split("## Başlık\n\n" + "metin ".repeat(100) + "\n\nson"))
    }

    @Test fun `a first line without the numbers does not hide the ones below it`() {
        val numbers = "- **FIL:** 77.411 adet, yaklaşık 32.393 TL.\n- **Kira:** 24.000 TL, 25 Aralık.\n- **Günde:** yaklaşık 44 TL.\n\n"
        assertNull(ResultFirst.split("Hiçbir kayıt yazılmadı; sadece okundu.\n\n" + numbers + "Açıklama ".repeat(40)))
        assertEquals("Günde 44 TL harcayabilirsin.", ResultFirst.split("Günde 44 TL harcayabilirsin.\n\n" + numbers + "Açıklama ".repeat(40))!!.first)
    }

    @Test fun `an offer at the end of a reply becomes buttons`() {
        assertEquals(
            listOf("Senaryoyu değiştir", "Grafiği aç"),
            NextSteps.from("Analiz bitti.\n\nSenaryoyu değiştirmek ya da grafiği açmak istersen söyle."),
        )
        assertEquals(listOf("Shorten it", "Translate it"), NextSteps.from("Done.\n\nIf you want me to shorten it or translate it, tell me."))
        assertEquals(emptyList<String>(), NextSteps.from("Tamamdır, kapattım."))
    }

    @Test fun `messages that go out of the phone are spotted while typing`() {
        assertTrue(ComposePreview.outward("Annemi ara, gelemiyorum de"))
        assertTrue(ComposePreview.outward("Büşra'ya WhatsApp'tan naber yaz"))
        assertTrue(ComposePreview.outward("send mom a text"))
        assertFalse(ComposePreview.outward("Pil yüzde kaç, sonra webde Ankara hava durumunu ara ve kısaca söyle"))
        assertFalse(ComposePreview.outward("Google'da en uzun nehri ara"))
        assertFalse(ComposePreview.outward("fotoğraflarda faturayı ara"))
        assertTrue("a search in one sentence hides no call in the next", ComposePreview.outward("Webde numarasını ara. Sonra ustayı ara"))
        assertFalse(ComposePreview.outward("YouTube Music'i aç"))
        assertFalse(ComposePreview.outward("bu ay ne kadar harcadım?"))
        assertTrue(ComposePreview.outward("anneme gelemiyorum yaz"))
        assertFalse("a word to the agent itself", ComposePreview.outward("Bütçemi kontrol et ama hiçbir şey yazma. Kısa yaz."))
        assertFalse(ComposePreview.outward("Bütçeme şunları işle. Bitince günlük tutarı söyle."))
        assertFalse(ComposePreview.outward("bunu da yap, de ki bitti"))
        assertFalse(ComposePreview.outward("tell me the balance"))
    }

    @Test fun fallbackHidesStructuredData() {
        assertEquals("maps", StepText.arg("""{"query":"maps"}"""))
        assertNull(StepText.arg("items: [{"))
        assertNull(StepText.arg("<untrusted>secret</untrusted>"))
        assertEquals(48, StepText.arg("x".repeat(100))?.length)
        assertEquals("only the site", "example.com", StepText.page("url: https://www.example.com/a?q=secret"))
    }

    @Test fun recallIsPromptOnly() {
        val header = MemoryRecall.HEADER
        assertEquals("hello", typedText("$header\n- private\n\nhello"))
        assertEquals("say $header", typedText("say $header"))
    }

    @Test fun structuredArgumentsReadAsPlainWords() {
        assertEquals("maps", StepText.arg("""{"package":"maps"}"""))
        assertEquals("hello", StepText.arg("""{"text":"hello"}"""))
        assertNull(StepText.arg("""{"text":"""))
    }
}
