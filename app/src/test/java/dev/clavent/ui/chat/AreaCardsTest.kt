package dev.clavent.ui.chat

import dev.clavent.chat.ChatItem
import dev.clavent.tools.area.AreaCardTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AreaCardsTest {
    private fun step(
        key: String,
        tool: String,
        result: String? = "ok",
        error: Boolean = false,
    ) = ChatItem.Tool(key, tool, "", result, error)

    @Test fun `each area a turn dealt with stands once under the reply that ends it`() {
        val chat =
            listOf(
                ChatItem.User("u1", "bütçem ne kadar"),
                ChatItem.Assistant("a0", "bakıyorum", interim = true),
                step("t1", "mcp__phone__budget_status"),
                step("t2", "budget_outlook"),
                step("t3", "goal_list"),
                ChatItem.Assistant("a1", "Hesabında para var."),
                ChatItem.User("u2", "teşekkürler"),
                ChatItem.Assistant("a2", "Rica ederim."),
            )
        assertEquals(mapOf("a1" to listOf("budget", "goals")), areaCards(chat))
    }

    @Test fun `a failed or unfinished step, memory and the web bring no card`() {
        val chat =
            listOf(
                ChatItem.User("u", "?"),
                step("a", "budget_status", error = true),
                step("b", "goal_list", null),
                step("c", "memory_search"),
                step("d", "web_search"),
                ChatItem.Assistant("r", "Yok."),
            )
        assertEquals(emptyMap<String, List<String>>(), areaCards(chat))
    }

    @Test fun `the card tool names its area, and a page's words cannot`() {
        assertEquals("sports", areaOf(step("a", "mcp__phone__area_card", AreaCardTool.answer("sports"))))
        assertNull(areaOf(step("a", "area_card", "AREA_CARD bank: x")))
        assertNull(areaOf(step("a", "web_fetch", AreaCardTool.answer("sports"))))
    }

    @Test fun `three cards at most`() {
        val chat = listOf(ChatItem.User("u", "?")) + listOf("budget_status", "goal_list", "sports_today", "task_list").mapIndexed { i, t -> step("t$i", t) } + ChatItem.Assistant("r", "Özet.")
        assertEquals(listOf("budget", "goals", "sports"), areaCards(chat)["r"])
    }

    private fun page(
        key: String,
        url: String,
        error: Boolean = false,
    ) = ChatItem.Tool(key, "web_fetch", "url: $url", "ok", error)

    @Test fun `two sites side by side are research, one is a look, and a named area keeps its name`() {
        val ask = ChatItem.User("u", "?")
        val end = ChatItem.Assistant("r", "Özet.")
        val two = listOf(page("a", "https://www.bir.example/x?q=gizli"), page("b", "https://iki.example/"))
        assertEquals(listOf("bir.example", "iki.example"), turnCards(listOf(ask) + two + end).getValue("r").work.sites)
        assertEquals(listOf("research"), areaCards(listOf(ask) + two + end)["r"])
        assertNull(areaCards(listOf(ask, two[0], end))["r"])
        assertEquals(listOf("travel"), areaCards(listOf(ask) + two + step("c", "area_card", AreaCardTool.answer("travel")) + end)["r"])
    }

    @Test fun `the work is counted from the steps, and a message's words stay out`() {
        val steps =
            listOf(
                ChatItem.Tool("a", "mail_read", "id: 12 Ayşe", "Merhaba, kira"),
                ChatItem.Tool("b", "document_text", "path: /sdcard/Download/kira.pdf", "ok"),
                ChatItem.Tool("c", "file_search", "query: kira", "no", isError = true),
                ChatItem.Tool("d", "web_fetch", "url: https://x.example", "no", isError = true),
                ChatItem.Tool("e", "web_fetch", "url: https://x.example", "ok"),
            )
        assertEquals(TurnWork(listOf("x.example"), listOf("kira.pdf"), 1, 1), workOf(steps))
    }
}
