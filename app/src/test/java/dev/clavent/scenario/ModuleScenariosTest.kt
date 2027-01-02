package dev.clavent.scenario

import dev.clavent.brain.BrainDesk
import dev.clavent.brain.BrainNative
import dev.clavent.brain.ModelPlace
import dev.clavent.chat.ChatItem
import dev.clavent.chat.DshEventMapper
import dev.clavent.chat.StreamEvent
import dev.clavent.chat.buildChatItems
import dev.clavent.engine.BrainChat
import dev.clavent.engine.DshRoute
import dev.clavent.mcp.Effect
import dev.clavent.mcp.FakeApprovals
import dev.clavent.mcp.McpHandler
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.testPolicy
import dev.clavent.policy.AutoPolicy
import dev.clavent.tools.area.AreaCardTool
import dev.clavent.ui.chat.turnCards
import dev.clavent.ui.home.AREA_PLACES
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Every area from the user's words to the card (#50 §5-6): the real brain, the real permission gate and the real cards.
 * The model is scripted and the areas' tools are stand-ins under their real names, so this shows the path of a request,
 * not that a model picks the right tool for it.
 */
class ModuleScenariosTest {
    private class Row(
        val title: String,
        val ask: String,
        val read: String,
        val write: String,
        val area: String,
        /** The tools serve many areas, so the model names this one itself. */
        val named: Boolean = false,
    )

    private val rows =
        listOf(
            Row("Vadeli", "Açık işlemim ne durumda, stopu yukarı al", "futures_account", "futures_stop_propose", "futures"),
            Row("Bütçe", "Bu ay market için 4000 lira ayır", "budget_status", "budget_plan", "budget"),
            Row("Sağlık", "Dün nasıl uyudum, baş ağrımı da not et", "health_week", "health_note_add", "health", named = true),
            Row("Spor", "Bugünkü maçı bana haber ver", "sports_today", "sports_watch", "sports"),
            Row("Yatırım", "Fonlarım ne oldu, hedefimi yüzde 40 yap", "portfolio_status", "portfolio_set_target", "invest"),
            Row("Fırsatlar", "Fikirlerimden hangisi tuttu, sonucu yaz", "opp_list", "opp_record", "opportunity"),
            Row("Takvim", "Cuma dişçiyi takvime ekle", "calendar_events", "calendar_add", "calendar"),
            Row("Sosyal", "Bu hafta ne paylaştım, yenisini hazırla", "social_status", "social_draft", "social"),
            Row("İletişim", "Ev sahibinin mesajına yanıt yaz", "mail_read", "notif_reply", "mail"),
            Row("Araştırma", "Isı pompası işe yarar mı, rapor yaz", "web_fetch", "doc_create", "research", named = true),
            Row("Belgeler", "Kira sözleşmesini bul, özetini kaydet", "document_text", "doc_create", "docs"),
            Row("Hedefler", "Koşu hedefimde bu haftayı tamamladım", "goal_list", "goal_step", "goals"),
            Row("Görevler", "Her sabah hava durumunu söyle", "task_list", "task_create", "tasks"),
            Row("Hafıza", "Kahveyi şekersiz içtiğimi unutma", "memory_search", "memory_save", "memory", named = true),
            Row("Mini uygulamalar", "Su sayacı uygulaması yap", "miniapp_list", "miniapp_install", "miniapps"),
            Row("Kod", "Şu hatayı düzelt", "diff_create", "diff_apply", "code"),
            Row("Seyahat", "İzmir'e tren mi uçak mı, takvime ekle", "web_fetch", "calendar_add", "travel", named = true),
            Row("Alışveriş", "Kulaklık karşılaştır, listeme ekle", "web_fetch", "list_save", "shopping", named = true),
            Row("Haberler", "Bugünün haberlerini her sabah özetle", "web_fetch", "task_create", "news", named = true),
            Row("Alışkanlıklar", "Her akşam yaptığımı otomatikleştir", "proactive_look", "proactive_settings", "habits", named = true),
            Row("Listeler", "Pazar listeme süt ekle", "list_find", "list_save", "lists"),
            Row("Arşiv", "Geçen yılki faturayı bul, listeme yaz", "archive_search", "list_save", "archive"),
            Row("Tarayıcı", "Şu formu doldur", "browser_read", "browser_fill", "browser", named = true),
            Row("API bulma", "Döviz kuru için bir servis bul", "api_services", "api_service_propose", "research", named = true),
        )

    private class Stand(
        override val name: String,
        override val risk: Risk,
        val fails: () -> Boolean = { false },
    ) : PhoneTool {
        val runs = CopyOnWriteArrayList<JsonObject>()
        override val description = name
        override val inputSchema = JsonObject(mapOf("type" to JsonPrimitive("object")))
        override val needsUnlock = false
        override val group = name.substringBefore('_')

        override suspend fun execute(
            args: JsonObject,
            ctx: ToolContext,
        ): ToolResult {
            if (fails()) return ToolResult("UNAVAILABLE: no connection", Effect.FAILED)
            runs += args
            return ToolResult("$name ok", if (risk == Risk.READ) Effect.NO_CHANGE else Effect.CHANGED)
        }
    }

    @get:Rule val tmp = TemporaryFolder()

    @Before fun library() {
        if (java.lang.Boolean.getBoolean("clavent.requireBrain")) check(BrainNative.available) { "Missing host brain. Run bash native/beyin/build.sh host" }
        assumeTrue("no brain library for this machine", BrainNative.available)
    }

    private fun step(
        n: Int,
        tool: String,
        args: String = "{}",
    ) = """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c$n","function":{"name":"$tool","arguments":${JsonPrimitive(args)}}}]},"finish_reason":"tool_calls"}]}""" + "\n\ndata: [DONE]\n\n"

    private fun words(text: String) = """data: {"choices":[{"delta":{"content":"$text"},"finish_reason":"stop"}]}""" + "\n\ndata: [DONE]\n\n"

    /** One message and the scripted answers to it, through the real chat; the rows the user would see. */
    private fun turn(
        home: String,
        ask: String,
        tools: List<PhoneTool>,
        approvals: FakeApprovals,
        script: List<String>,
    ): List<ChatItem> =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val root = File(tmp.root, home)
            val desk = BrainDesk(scope) { BrainNative(File(root, "beyin"), it) }
            val server = MockWebServer()
            script.forEach { server.enqueue(MockResponse().setBody(it)) }
            server.start()
            val out = CopyOnWriteArrayList<Pair<String, JsonObject>>()
            val handler = McpHandler(tools, testPolicy(approvals = approvals))
            try {
                val chat =
                    BrainChat(
                        File(root, "sohbet"),
                        scope,
                        { desk },
                        { ModelPlace("openai-chat-completions", server.url("/v1").toString(), "k") },
                        { DshRoute("openai", "m") },
                        { tools },
                        { _, name, args -> handler.call(name, args) },
                        { "sys" },
                    )
                chat.attach { s, e -> out += s to e }
                chat.open("s")
                chat.prompt("s", ask, null, emptyList())
                withTimeout(20_000) { while (out.none { (it.second["type"] as? JsonPrimitive)?.content == "turn/end" }) delay(5) }
                assertEquals("the model was asked as often as the script says", script.size, server.requestCount)
                var n = 0
                buildChatItems(listOf(StreamEvent.UserText(ask)) + out.flatMap { (s, e) -> DshEventMapper.map(s, e) }.filter { it !is StreamEvent.UserText }) { "k${n++}" }
            } finally {
                desk.close()
                scope.cancel()
                server.shutdown()
            }
        }

    private fun Row.naming(n: Int) = if (named) listOf(step(n, AreaCardTool.NAME, """{"area":"$area"}""")) else emptyList()

    private fun cardsOf(items: List<ChatItem>) = turnCards(items).values.flatMap { it.areas }

    private fun each(check: (Row) -> Unit) {
        val wrong = rows.mapNotNull { row -> runCatching { check(row) }.exceptionOrNull()?.let { "${row.title}: ${it.message}" } }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test fun `every row stands on tools the phone has and a card that opens`() =
        each { row ->
            val known = AutoPolicy.AUTO_OK + AutoPolicy.CARD_REQUIRED + "web_fetch"
            assertTrue("${row.read} and ${row.write} are real", row.read in known && row.write in known)
            assertTrue("${row.area} can be named", row.area in AreaCardTool.AREAS)
            val place = AREA_PLACES.getValue(row.area)
            assertTrue("a page opens", place.to != null || row.area == "calendar")
        }

    @Test fun `what is asked for is done once and its card stands under the answer`() =
        each { row ->
            val read = Stand(row.read, Risk.READ)
            val write = Stand(row.write, Risk.WRITE)
            val approvals = FakeApprovals()
            val script = listOf(step(1, row.read), step(2, row.write)) + row.naming(3) + words("Tamam.")
            val items = turn("ok-${row.title}", row.ask, listOf(read, write, AreaCardTool()), approvals, script)
            assertEquals("read once", 1, read.runs.size)
            assertEquals("written once", 1, write.runs.size)
            assertEquals("the user was asked once", 1, approvals.asked.size)
            assertTrue("card: ${cardsOf(items)}", row.area in cardsOf(items))
        }

    @Test fun `a refusal changes nothing and the chat still answers`() =
        each { row ->
            val read = Stand(row.read, Risk.READ)
            val write = Stand(row.write, Risk.WRITE)
            val items = turn("no-${row.title}", row.ask, listOf(read, write, AreaCardTool()), FakeApprovals(answer = false), listOf(step(1, row.write), words("Yapmadım.")))
            assertEquals("nothing was written", 0, write.runs.size)
            assertEquals("the answer came", "Yapmadım.", items.filterIsInstance<ChatItem.Assistant>().last().text)
            assertFalse("no card for work that did not happen", row.area in cardsOf(items))
        }

    @Test fun `a broken read is told apart and the next try finishes the work once`() =
        each { row ->
            var broken = true
            val read = Stand(row.read, Risk.READ) { broken.also { broken = false } }
            val write = Stand(row.write, Risk.WRITE)
            val script = listOf(step(1, row.read), step(2, row.read, """{"again":"1"}"""), step(3, row.write)) + row.naming(4) + words("Oldu.")
            val items = turn("retry-${row.title}", row.ask, listOf(read, write, AreaCardTool()), FakeApprovals(), script)
            assertEquals("the second read worked", 1, read.runs.size)
            assertEquals("written once", 1, write.runs.size)
            val steps = items.filterIsInstance<ChatItem.Tool>()
            assertEquals("the broken step shows as broken", listOf(true), steps.filter { it.isError }.map { true })
            assertEquals("made up for, so nothing stays undone", 0, turnCards(items).values.single().work.unfinished)
            assertTrue("card: ${cardsOf(items)}", row.area in cardsOf(items))
        }
}
