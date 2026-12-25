package dev.clavent.opportunity

import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/** A trial with a fixed plan, the user's hand and a ledger that counts their hours (ADR-0112 slice 2). */
class TrialTest {
    @get:Rule val folder = TemporaryFolder()

    // A Monday.
    private val monday = LocalDate.of(2027, 3, 1)
    private var today = monday
    private var hour = 9
    private val corner by lazy { Corner(OppStore(folder.root), { today.atTime(LocalTime.of(hour, 0)).toInstant(ZoneOffset.UTC).toEpochMilli() }, { ZoneOffset.UTC }) }
    private val chat = mutableListOf<String>()
    private val tools by lazy { oppTools(corner, Pages()) { w -> chat.any { w in it } }.associateBy(PhoneTool::name) }
    private val doc get() = corner.store.open()
    private val last get() = doc.trials.last()

    private val noCards =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ) = error("the corner asks nothing here")
        }

    private fun call(
        name: String,
        json: String,
        task: String? = null,
    ): ToolResult =
        runBlocking {
            val run: suspend () -> ToolResult = { tools.getValue(name).execute(Json.parseToJsonElement(json).jsonObject, noCards) }
            if (task == null) run() else withContext(TaskCalls.Grant(task, tools.keys)) { run() }
        }

    private fun idea(id: String): Idea {
        val asks = listOf("a" to SourceKind.FORUM, "b" to SourceKind.FORUM, "c" to SourceKind.SOCIAL).map { (h, k) -> Proof("x", "https://$h.example/$id", h, k, monday) }
        return Idea(
            id, "Fikir $id", "Ne olduğu", asks,
            listOf(
                Proof("x", "https://d.example/$id", "d", SourceKind.SHOP, monday),
            ),
            Way.THREADS, 0.0, 2.0, 0, monday, IdeaState.READY, listOf(Against("a"), Against("b")),
        )
    }

    private fun started(id: String = "a"): Trial {
        corner.start(2, emptyList())
        corner.store.update { it.copy(ideas = it.ideas + idea(id)) }
        return corner.begin(id, corner.plan(doc, doc.idea(id)!!).mark)!!
    }

    private fun evening(t: Trial) {
        today = t.lastDay
        hour = 20
    }

    @Test
    fun `only the plan the user read starts, and only one at a time`() {
        corner.start(2, emptyList())
        corner.store.update { it.copy(ideas = listOf(idea("a"), idea("b"))) }
        val read = corner.plan(doc, idea("a"))
        corner.change(null, null, money = 10_000)
        assertNull("the limit changed after it was read", corner.begin("a", read.mark))
        val t = corner.begin("a", corner.plan(doc, idea("a")).mark)!!
        assertEquals(LocalDate.of(2027, 3, 14), t.lastDay)
        assertEquals(10_000L + 4 * 12_500L, t.plan.floor)
        assertEquals(IdeaState.TRIED, doc.idea("a")!!.state)
        assertNull(corner.begin("b", corner.plan(doc, idea("b")).mark))
    }

    @Test
    fun `no way leads to a changed plan`() {
        val t = started()
        corner.change(8, listOf("x"), money = 50_000, hour = 90_000)
        corner.count(500, 1)
        assertEquals(t.plan, last.plan)
        assertThrows(IllegalStateException::class.java) { corner.store.update { d -> d.with(last.copy(plan = t.plan.copy(need = 1))) } }
        assertThrows(IllegalStateException::class.java) { corner.store.update { d -> d.copy(trials = emptyList()) } }
        assertEquals(t.plan, last.plan)
    }

    @Test
    fun `money over the limit or the hours used up end it at once, whatever the numbers say`() {
        started("a")
        corner.count(1_000, 90)
        corner.line(LineKind.SPENT, 25_000, "mikrofon", LineBy.HAND)
        assertTrue("the limit itself may be spent", last.running)
        corner.line(LineKind.SPENT, 1, "kargo", LineBy.HAND)
        assertEquals(TrialState.FAILED to TrialEnd.MONEY, last.state to last.end)
        today = monday.plusMonths(1)
        started("b")
        corner.onPage(4 * 3_600L - 1)
        assertTrue(last.running)
        corner.onPage(1)
        assertEquals(TrialState.FAILED to TrialEnd.HOURS, last.state to last.end)
        assertEquals(News.RESULT, doc.news)
    }

    @Test
    fun `a good number never ends it early, and the last evening decides`() {
        val t = started()
        corner.count(420, 12)
        corner.judge()
        assertTrue(last.running)
        evening(t)
        corner.count(450, 12)
        assertEquals(TrialState.PASSED to TrialEnd.DAYS, last.state to last.end)
    }

    @Test
    fun `the share is what counts when more people saw it`() {
        assertEquals(8, started().plan.needed(120))
        assertEquals(8, last.plan.needed(400))
        assertEquals(9, last.plan.needed(401))
        evening(last)
        corner.count(2_000, 12)
        assertEquals(TrialState.FAILED, last.state)
    }

    @Test
    fun `too few who saw it is unclear, goes on once and is never a failure`() {
        val t = started()
        evening(t)
        corner.count(265, 6)
        assertEquals(TrialState.UNCLEAR, last.state)
        assertEquals(0, TrialRules.row(doc))
        corner.again(t.id)
        assertTrue(last.running)
        assertEquals(t.plan, last.plan)
        evening(last)
        corner.count(300, 6)
        assertEquals(TrialState.UNCLEAR, last.state)
        corner.again(t.id)
        assertFalse("once is all", last.running)
    }

    @Test
    fun `the last numbers are asked for once and waited for, then it is unclear`() {
        val t = started()
        corner.count(500, 20)
        evening(t)
        corner.judge()
        assertEquals(News.NUMBERS, doc.news)
        corner.told()
        corner.judge()
        assertNull(doc.news)
        assertTrue(last.running)
        today = t.lastDay.plusDays(TrialRules.LATE + 1)
        corner.judge()
        assertEquals("numbers of the first day do not speak for two weeks", TrialState.UNCLEAR, last.state)
    }

    @Test
    fun `three in a row stop the corner until the user goes on`() {
        for (id in listOf("a", "b", "c")) {
            evening(started(id))
            corner.count(600, 1)
            hour = 21
        }
        assertFalse(doc.on)
        assertTrue(doc.rest)
        assertEquals(News.REST, doc.news)
        corner.start(2, emptyList())
        assertFalse(doc.rest)
        evening(started("d"))
        corner.count(600, 1)
        assertTrue("the count begins again", doc.on)
    }

    @Test
    fun `the ledger holds to the kurus, with and without the hours`() {
        started()
        corner.line(LineKind.SPENT, 18_005, "mikrofon", LineBy.HAND)
        corner.line(LineKind.EARNED, 104_300, "satış", LineBy.BUDGET, record = 7)
        assertFalse("one income counts once", corner.line(LineKind.EARNED, 104_300, "satış", LineBy.BUDGET, record = 7))
        repeat(7) { corner.onPage(61) }
        corner.line(LineKind.TIME, 1_800, "çekim", LineBy.HAND)
        assertEquals(86_295L, last.pocket())
        // 427 + 1800 seconds at 125 TRY an hour: 77,326 TRY.
        assertEquals(86_295L - 7_733L, last.real())
        assertEquals("one line a day for the pages", 1, last.lines.count { it.by == LineBy.PAGE })
        val cost = last.lines.first { it.kind == LineKind.SPENT }
        corner.unline(last.id, cost.id)
        assertEquals(104_300L, last.pocket())
    }

    @Test
    fun `the month's limit makes the next trial's smaller`() {
        started("a")
        corner.line(LineKind.SPENT, 25_000, "a", LineBy.HAND)
        corner.leave()
        started("b")
        corner.line(LineKind.SPENT, 20_000, "b", LineBy.HAND)
        corner.leave()
        assertEquals(5_000L, corner.plan(doc, idea("c")).money)
        today = monday.plusMonths(1)
        assertEquals(25_000L, corner.plan(doc, idea("c")).money)
    }

    @Test
    fun `stopping the corner ends the trial and keeps the ledger`() {
        started()
        corner.line(LineKind.SPENT, 500, "a", LineBy.HAND)
        corner.stop()
        assertEquals(TrialState.LEFT to TrialEnd.USER, last.state to last.end)
        assertEquals(500L, last.spent)
    }

    @Test
    fun `the chat writes only numbers the user wrote`() {
        started()
        val json = """{"words":"265 kişi gördü, 4 kişi geldi","views":265,"came":4}"""
        assertTrue(call("opp_record", json).text.startsWith("NOT_SAID"))
        chat += "Bugün 265 kişi gördü, 4 kişi geldi. Mikrofona 1.250,50 ₺ verdim, 1,5 saat sürdü."
        assertEquals(Effect.CHANGED, call("opp_record", json).effect)
        assertEquals(265 to 4, last.views to last.came)
        assertTrue("another number under the same words", call("opp_record", """{"words":"265 kişi gördü, 4 kişi geldi","views":400,"came":8}""").text.startsWith("NOT_SAID"))
        assertEquals(Effect.CHANGED, call("opp_record", """{"words":"1,5 saat sürdü","minutes":90}""").effect)
        assertEquals(5_400L, last.seconds)
        val over = call("opp_record", """{"words":"Mikrofona 1.250,50 ₺ verdim","spent":1250.5,"what":"mikrofon"}""")
        assertTrue(over.text, "failed" in over.text)
        assertEquals(125_050L, last.spent)
        assertTrue(call("opp_record", json, task = "auto-1").text.startsWith("NOT_HERE"))
    }

    @Test
    fun `the agent can lower the limit and never raise it`() {
        corner.start(2, emptyList())
        assertTrue(call("opp_set", """{"money":300}""").text.startsWith("ONLY_USER"))
        assertEquals(Effect.CHANGED, call("opp_set", """{"money":100}""").effect)
        assertEquals(10_000L, doc.money)
    }

    private fun writing(): String {
        val look = Look("w1", LookKind.DRAFT, corner.millis())
        corner.store.update { it.copy(looks = it.looks + look) }
        return LOOK + look.id
    }

    private val good = "Taşınırken en çok unutulan fotoğraf: sayaçların üstündeki rakam. Anahtarı verdiğin gün üçünü de çek."

    @Test
    fun `a text for others passes the rules or is not kept`() {
        started()
        assertTrue(call("opp_draft", """{"texts":["$good"]}""").text.startsWith("NOT_HERE"))
        val run = writing()
        val bad =
            listOf(
                "Hazır form burada: form.example.com, hemen indir ve kullan",
                "Bilgi için 0532 111 22 33 numarasını ara, hemen anlatayım",
                "Ödeme TR12 0006 4000 0011 2345 6789 01 hesabına yapılır",
                "Bunu @birisi de denedi, sen de bir bak derim bence",
                "Evden ek gelir isteyenler için garanti yöntem burada",
                "Kısa",
            )
        for (t in bad) assertTrue(t, call("opp_draft", """{"texts":["$t"]}""", run).text.startsWith("CHANGE"))
        assertTrue("two of the same", call("opp_draft", """{"texts":["$good","$good Üçünü de."]}""", run).text.startsWith("CHANGE"))
        assertTrue(last.posts.isEmpty())
        assertEquals(Effect.CHANGED, call("opp_draft", """{"texts":["$good"]}""", run).effect)
        corner.post(last.posts.single().id, PostState.SHARED)
        assertEquals(PostState.SHARED, last.posts.single().state)
    }

    private class Runs : OppRuns {
        val asked = mutableListOf<Pair<Look, String>>()
        var end: LookEnd = LookEnd.Going

        override suspend fun blocked(): String? = null

        override fun mayStart() = true

        override fun enqueue(
            look: Look,
            prompt: String,
        ) = true.also { asked += look to prompt }

        override fun state(look: Look) = end
    }

    @Test
    fun `while a trial runs only its texts are written, once a day, and no new idea is searched`() {
        started()
        val runs = Runs()
        val work = OppWork(corner, runs, Pages())
        runBlocking { work.tick() }
        assertEquals(LookKind.DRAFT, runs.asked.single().first.kind)
        assertTrue("Fikir a" in runs.asked.single().second)
        assertEquals(setOf("opp_draft"), OppRights.tools(LookKind.DRAFT))
        runs.end = LookEnd.Ended(false, 3)
        repeat(3) { runBlocking { work.tick() } }
        assertEquals(1, runs.asked.size)
        today = monday.plusDays(7)
        corner.drafted(listOf(good))
        runBlocking { work.tick() }
        assertEquals("a text waits, and the Monday search waits for the trial's end", 1, runs.asked.size)
    }

    @Test
    fun `a backup carries the trials and comes back stopped`() {
        started()
        corner.line(LineKind.SPENT, 500, "a", LineBy.HAND)
        val to = File(folder.root, "yedek/${OppStore.EXPORT}")
        corner.store.export(to)
        val back = OppStore(to.parentFile!!).open()
        assertFalse(back.on)
        assertEquals(500L, back.trials.single().spent)
        assertNotNull(back.trial)
    }
}
