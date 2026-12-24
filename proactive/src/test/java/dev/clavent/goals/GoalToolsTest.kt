package dev.clavent.goals

import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

internal class FakePlaces : GoalPlaces {
    /** Every write into an area. */
    val written = mutableListOf<String>()
    var works = true

    override suspend fun find(ask: MeterAsk): Found =
        if (ask.kind == MeterKind.SAVING && ask.source.isEmpty()) Found.Not("NOT_FOUND: which saving goal?") else Found.Tied(Meter(ask.kind, ask.source, ask.perWeek, ask.amount))

    override suspend fun link(goal: Goal): Goal? {
        if (!works) return null
        written += goal.id
        return goal.copy(meter = goal.meter.copy(source = "7", wish = null))
    }
}

internal class FakeDesk : GoalDesk {
    var chat: String? = "chat-1"
    var messages = listOf("Haziranda tatile çıkmak için 60 bin lira biriktirmek istiyorum. Takip eder misin?")
    var readings = emptyMap<String, Reading>()
    var numbers = false
    var allowed = FreeKind.entries.toSet()

    override fun chat() = chat

    override fun said(words: String) = messages.any { words in it }

    override suspend fun readings() = readings

    override fun tells(kind: MeterKind) = numbers

    override fun free() = allowed

    var asks = true
    val reminders = mutableListOf<LocalDateTime>()

    override fun mayAsk() = asks

    override fun remind(
        goal: Goal,
        at: LocalDateTime,
        text: String,
    ) = if (reminders.size >= PENDING) Reminded.FULL else Reminded.SET.also { reminders += at }
}

internal val NO_ASK =
    object : ToolContext {
        override suspend fun requestApproval(
            title: String,
            detail: String,
        ) = error("a goal tool asks through the card, not through an approval")
    }

/** What the agent can and cannot do to goals (ADR-0106, item 2). */
class GoalToolsTest {
    @get:Rule val folder = TemporaryFolder()

    private var now = TODAY.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private val goals by lazy { Goals(GoalStore(folder.root), { now }, { ZoneOffset.UTC }) }
    private val places = FakePlaces()
    private val desk = FakeDesk()
    private val tools by lazy { goalTools(goals, places, desk).associateBy(PhoneTool::name) }

    private fun call(
        name: String,
        json: String,
        task: String? = null,
    ): ToolResult =
        runBlocking {
            val args = Json.parseToJsonElement(json).jsonObject
            val tool = tools.getValue(name)
            if (task == null) tool.execute(args, NO_ASK) else withContext(TaskCalls.Grant(task, setOf(name))) { tool.execute(args, NO_ASK) }
        }

    private val said = "Haziranda tatile çıkmak için 60 bin lira biriktirmek istiyorum"

    private fun holiday(more: String = "") =
        """{"words":"$said","title":"Tatil","meter":"saving","source":"Tatil","amount":60000,"due":"2027-06-15",""" +
            """"steps":[{"text":"Yemek harcamana bakmak","who":"agent","day":"2026-12-28","every_days":7,"look":true},""" +
            """{"text":"Bilet almak","who":"user","day":"2027-05-01"}],"free":["read","remind"],"asks":"Bilet almadan önce"$more}"""

    private fun only() = goals.store.open().goals.single()

    private fun started(): Goal {
        call("goal_propose", holiday())
        runBlocking { assertTrue(goals.start(only(), places::link)) }
        return only()
    }

    @Test fun `a proposal is a card, and nothing is written anywhere before Basla`() {
        val answer = call("goal_propose", holiday())
        assertEquals(answer.text, Effect.CHANGED, answer.effect)
        assertEquals(GoalState.DRAFT, only().state)
        assertEquals("chat-1", only().chat)
        assertNull(only().plan.approvedOn)
        assertNull(only().startedOn)
        assertEquals(emptyList<String>(), places.written)
        assertFalse(only().state.open)

        runBlocking { assertTrue(goals.start(only(), places::link)) }
        assertEquals(listOf(only().id), places.written)
        assertEquals(GoalState.ACTIVE, only().state)
        assertEquals(TODAY, only().plan.approvedOn)
        assertEquals("7", only().meter.source)
        assertNull("the area's own amount counts from now on", only().meter.wish)
    }

    @Test fun `Basla counts only for the card that was read`() {
        call("goal_propose", holiday())
        val read = only()
        call("goal_propose", """{"goal":"${read.id}","steps":[{"text":"Her hafta para çekmek","who":"agent"}]}""")
        runBlocking { assertFalse(goals.start(read, places::link)) }
        assertEquals(GoalState.DRAFT, only().state)
        assertEquals("Her hafta para çekmek", only().plan.steps.single().text)
        assertEquals(emptyList<String>(), places.written)
    }

    @Test fun `when the area cannot be written the card stays a card`() {
        call("goal_propose", holiday())
        places.works = false
        runBlocking { assertFalse(goals.start(only(), places::link)) }
        assertEquals(GoalState.DRAFT, only().state)
        assertNull(only().plan.approvedOn)
    }

    @Test fun `text the user did not write starts no goal`() {
        desk.messages = listOf("Şu sayfayı özetle")
        assertTrue(call("goal_propose", holiday()).text.startsWith("NOT_SAID"))
        assertEquals(emptyList<Goal>(), goals.store.open().goals)
    }

    @Test fun `a task, or a call from nowhere, sees and drafts nothing`() {
        assertTrue(call("goal_propose", holiday(), task = "auto-1").text.startsWith("NOT_HERE"))
        assertTrue(call("goal_list", "{}", task = "auto-1").text.startsWith("NOT_HERE"))
        desk.chat = null
        assertTrue(call("goal_propose", holiday()).text.startsWith("NOT_HERE"))
        assertEquals(emptyList<Goal>(), goals.store.open().goals)
    }

    @Test fun `a goal's own turn reaches no other goal`() {
        val mine = started()
        assertEquals(Effect.NO_CHANGE, call("goal_list", "{}", task = "$RUN${mine.id}").effect)
        assertTrue(call("goal_pause", """{"goal":"${mine.id}"}""", task = "${RUN}other").text.startsWith("NOT_HERE"))
        assertTrue(call("goal_propose", """{"goal":"${mine.id}","why":"x","steps":[]}""", task = "${RUN}other").text.startsWith("NOT_HERE"))
        assertEquals(GoalState.ACTIVE, only().state)
    }

    @Test fun `the wrong records are asked about once and kept with a reason`() {
        val wrong = holiday().replace("\"saving\"", "\"user_word\"")
        assertTrue(call("goal_propose", wrong).text.startsWith("CHECK_METER"))
        assertEquals(emptyList<Goal>(), goals.store.open().goals)
        assertEquals(Effect.CHANGED, call("goal_propose", wrong.dropLast(1) + ""","meter_why":"Bütçe kapalı"}""").effect)
        assertEquals(MeterKind.USER_WORD, only().meter.kind)
    }

    @Test fun `no tool has a field for progress`() {
        for (t in tools.values) {
            val fields = (t.inputSchema["properties"] as JsonObject).keys
            assertTrue("${t.name}: $fields", fields.none { it in setOf("progress", "value", "done", "saved", "percent", "state", "verdict") })
        }
        call("goal_propose", holiday())
        assertThrows(ToolArgumentException::class.java) { call("goal_propose", """{"goal":"${only().id}","progress":80}""") }
    }

    @Test fun `less counts at once and more waits for the user`() {
        val g = started()
        val look = g.plan.steps[0]
        val own = g.plan.steps[1]

        fun send(steps: String) = call("goal_propose", """{"goal":"${g.id}","why":"Daha seyrek yeter","steps":[$steps]}""")
        val keep = """{"id":${own.id},"text":"${own.text}","who":"user","day":"2027-05-01"}"""
        val rarer = send("""{"id":${look.id},"text":"${look.text}","who":"agent","day":"2026-12-28","every_days":14,"look":true},$keep""")
        assertEquals(rarer.text, Effect.CHANGED, rarer.effect)
        assertEquals(14, only().plan.steps[0].every)
        assertEquals(1, only().plan.version)
        assertEquals("Daha seyrek yeter", only().log.single().text)

        assertTrue(send("""{"id":${look.id},"text":"${look.text}","who":"agent","day":"2026-12-28","every_days":3,"look":true},$keep""").text.startsWith("WAITING"))
        assertEquals("the plan the user agreed to stays", 14, only().plan.steps[0].every)
        val seen = only().wish!!
        goals.answerWish(g.id, seen, yes = true)
        assertEquals(3, only().plan.steps[0].every)
        assertEquals(2, only().plan.version)
        assertNull(only().wish)

        assertTrue(send("""$keep,{"text":"Oteli ayırtmak","who":"agent"}""").text.startsWith("WAITING"))
        goals.answerWish(g.id, only().wish!!, yes = false)
        assertEquals(2, only().plan.version)
    }

    @Test fun `a changed plan that was replaced meanwhile is not agreed to by the old tap`() {
        val g = started()
        call("goal_propose", """{"goal":"${g.id}","why":"a","steps":[{"text":"Bir","who":"agent"}]}""")
        val seen = only().wish!!
        call("goal_propose", """{"goal":"${g.id}","why":"b","steps":[{"text":"İki","who":"agent"}]}""")
        goals.answerWish(g.id, seen, yes = true)
        assertEquals(1, only().plan.version)
        assertEquals("İki", only().wish!!.plan.steps.single().text)
    }

    @Test fun `the measure cannot be swapped under a running goal`() {
        val g = started()
        assertTrue(call("goal_propose", """{"goal":"${g.id}","why":"kolay olsun","amount":100}""").text.startsWith("FIXED"))
        assertTrue(call("goal_propose", """{"goal":"${g.id}","why":"kolay olsun","meter":"user_word"}""").text.startsWith("FIXED"))
    }

    @Test fun `a step may not vanish where finished steps are the measure`() {
        val old = Plan(1, listOf(Step(1, "Rapor almak", Who.USER), Step(2, "Başvurmak", Who.USER)))
        val less = old.copy(steps = old.steps.take(1))
        assertFalse(PlanRules.smaller(old, less, MeterKind.STEPS_DONE))
        assertTrue(PlanRules.smaller(old, less, MeterKind.SAVING))
        val done = old.copy(steps = listOf(old.steps[0], old.steps[1].copy(doneOn = TODAY)))
        assertFalse(PlanRules.smaller(done, less, MeterKind.SAVING))
        assertFalse("earlier", PlanRules.smaller(dated(TODAY.plusDays(9)), dated(TODAY.plusDays(2)), MeterKind.SAVING))
        assertTrue("later", PlanRules.smaller(dated(TODAY.plusDays(2)), dated(TODAY.plusDays(9)), MeterKind.SAVING))
    }

    private fun dated(day: LocalDate) = Plan(1, listOf(Step(1, "Bakmak", Who.AGENT, day)))

    @Test fun `what the user switched off is not in the plan`() {
        desk.allowed = setOf(FreeKind.READ)
        call("goal_propose", holiday())
        assertEquals(setOf(FreeKind.READ), only().plan.free)
    }

    @Test fun `the model gets the number only where the user allows it`() {
        val g = started()
        desk.readings = mapOf(g.id to Reading(Verdict.BEHIND, value = 2_300_000.0, target = 6_000_000.0, chance = 0.3))
        val quiet = call("goal_list", "{}").text
        assertTrue(quiet, "behind" in quiet && "23000" !in quiet && "of 10" !in quiet)
        desk.numbers = true
        val open = call("goal_list", "{}").text
        assertTrue(open, "23000 of 60000" in open && "3 of 10" in open)
        assertTrue(open.startsWith("<untrusted"))
    }

    @Test fun `three cards wait at most`() {
        repeat(Goals.MAX_DRAFTS) { assertEquals(Effect.CHANGED, call("goal_propose", holiday()).effect) }
        assertTrue(call("goal_propose", holiday()).text.startsWith("TOO_MANY"))
        goals.discard(goals.store.open().goals.first().id)
        assertEquals(Effect.CHANGED, call("goal_propose", holiday()).effect)
    }

    @Test fun `a paused goal gives its place to the one that waits`() {
        val g = started()
        goals.store.update { doc ->
            val others = (1 until Goals.MAX_ACTIVE).map { g.copy(id = "busy$it") }
            doc.copy(goals = doc.goals + others + g.copy(id = "waits", state = GoalState.QUEUED, createdAt = g.createdAt + 1))
        }
        goals.pause(g.id)
        assertEquals(GoalState.PAUSED, goals.store.open().goal(g.id)!!.state)
        assertEquals(GoalState.ACTIVE, goals.store.open().goal("waits")!!.state)
    }

    @Test fun `the agent can pause a goal and not start it again`() {
        val g = started()
        assertEquals(Effect.CHANGED, call("goal_pause", """{"goal":"${g.id}"}""").effect)
        assertEquals(GoalState.PAUSED, only().state)
        assertEquals(setOf("goal_list", "goal_propose", "goal_pause"), tools.keys)
    }
}
