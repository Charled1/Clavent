package dev.clavent.health

import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.policy.TaskCalls
import dev.clavent.tools.own.OwnAnswer
import dev.clavent.tools.own.OwnAsk
import dev.clavent.tools.own.OwnEnd
import dev.clavent.tools.own.OwnJob
import dev.clavent.tools.own.OwnPhone
import dev.clavent.tools.own.OwnSandbox
import dev.clavent.tools.own.OwnTool
import dev.clavent.tools.own.OwnToolRules
import dev.clavent.tools.own.OwnToolRunner
import dev.clavent.tools.own.OwnToolStore
import dev.clavent.tools.own.ownTools
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** ADR-0100: while the health area is on "Telefonda" no health number reaches the model, by whichever door. */
class HealthShareTest {
    @get:Rule val temp = TemporaryFolder()

    private val zone = ZoneId.of("Europe/Istanbul")
    private val now = LocalDateTime.parse("2026-12-05T09:02").atZone(zone).toInstant().toEpochMilli()
    private val repo = InMemoryHealthRepo()
    private var open = false
    private val query =
        healthTools(repo, MemoryHealthPrefs(), { now }, zone, { open }) { "" }.first { it.name == HealthShare.QUERY }
    private val store by lazy { OwnToolStore(temp.root) { 1_000 } }

    private object NoCards : ToolContext {
        override suspend fun requestApproval(
            title: String,
            detail: String,
        ) = error("no card expected")
    }

    /** Hands the code's calls to the real health_query, as the live handler does. */
    private val phone =
        object : OwnPhone {
            override fun risk(tool: String) = if (tool == "budget_add") Risk.WRITE else Risk.READ

            override suspend fun call(
                tool: String,
                args: JsonObject,
            ) = if (tool == HealthShare.QUERY) query.execute(args, NoCards) else ToolResult("done", Effect.CHANGED)
        }

    private val none = JsonObject(emptyMap())
    private val read = OwnAsk(false, HealthShare.QUERY, none)
    private var code: suspend (suspend (OwnAsk) -> OwnAnswer) -> OwnEnd = { OwnEnd.Done(JsonPrimitive(it(read).text)) }

    private val doors by lazy {
        val box =
            object : OwnSandbox {
                override suspend fun run(
                    job: OwnJob,
                    ask: suspend (OwnAsk) -> OwnAnswer,
                ) = code(ask)
            }
        healthKeptOnPhone(ownTools(store, OwnToolRunner(store, box, phone)), store) { open }.associateBy { it.name }
    }

    private fun approve(
        id: String,
        may: List<String>,
    ) {
        val code = "async function run() {} // " + may.joinToString(" ")
        val check = "function check() { return true }"
        store.propose(OwnTool(id, "Alet", "Bir iş yapar.", may = may, code = code, check = check))
        store.approve(id, store.find(id)!!.waiting!!.mark)
    }

    @Before fun reading() {
        val pulse = Measurement(metric = HealthMetric.PULSE, takenAt = now, reading = Reading(73.0), source = "x")
        runBlocking { repo.upsert(pulse) }
    }

    private fun PhoneTool.say(
        json: String = "{}",
        by: CoroutineContext = EmptyCoroutineContext,
    ) = runBlocking { withContext(by) { execute(Json.parseToJsonElement(json) as JsonObject, NoCards) } }

    private fun assertKept(text: String) {
        assertFalse(text, text.contains("73"))
        listOf("KEPT_ON_PHONE", "Hangi veriye bakayım?", "Modelle").forEach { assertTrue(text, text.contains(it)) }
    }

    @Test fun `on the phone the model gets the reason and no number`() {
        val task = TaskCalls.Grant("t", setOf(HealthShare.QUERY))
        for (by in listOf(EmptyCoroutineContext, TaskCalls.PhoneMcp(), task)) {
            val told = query.say(by = by)
            assertKept(told.text)
            assertFalse(told.text, told.text.any(Char::isDigit))
            assertEquals(Effect.NO_CHANGE, told.effect)
            assertEquals(HealthCard.Ref(null, now), HealthCard.read("mcp__phone__health_query", told.text))
        }
        val pulse = query.say("""{"metric":"pulse"}""").text
        assertKept(pulse)
        assertEquals(HealthCard.Ref(HealthMetric.PULSE, now), HealthCard.read(HealthShare.QUERY, pulse))
        open = true
        assertTrue(query.say().text.contains("73"))
    }

    @Test fun `the other health tools keep the same promise`() {
        val book = InMemoryHealthBook()
        val prefs = MemoryHealthPrefs()
        runBlocking {
            repo.upsert(Measurement(metric = HealthMetric.WEIGHT, takenAt = now, reading = Reading(73.0), source = "x"))
            for (d in 1..9L) repo.upsert(Measurement(metric = HealthMetric.WATER, takenAt = now - d * 86_400_000L, reading = Reading(1750.0), source = "x"))
            book.saveLabs(listOf(LabParse.result(LabRow("Glukoz", "73", "mg/dL", "70-100", false), now, "lab")))
            book.saveEntry(HealthEntry(type = EntryType.COMPLAINT, at = now, title = "Baş ağrısı 73"))
            val daily = listOf(LocalTime.NOON)
            book.saveMed(Med(kind = MedKind.MEDICINE, name = "Ramipril", dose = "73 mg", frequency = MedFrequency.Daily, times = daily, start = LocalDate.of(2026, 12, 1)))
        }
        val may = { open }
        val tools =
            (
                labTools(book, { error("not read") }, { now }, zone, may) + medTools(book, { now }, zone, {}, may) { "" } +
                    noteTools(book, { now }, zone, may) { "" } + goalTools(repo, prefs, { now }, zone, may) + waterTools(repo, prefs, { now }, zone, may)
            ).associateBy { it.name }
        for (name in listOf("health_labs", "health_med_list", "health_notes")) assertKept(tools.getValue(name).say().text)
        val unknown = tools.getValue("health_med_end").say("""{"name":"Parol"}""").text
        assertFalse(unknown, "Ramipril" in unknown)
        // 73 kg would make a goal of 2500 ml, seven glasses are the usual day.
        assertFalse(tools.getValue("health_goal_propose").say("""{"metric":"water"}""").text.contains("2500"))
        assertFalse(tools.getValue("health_water_ask").say().text.contains("Usual day"))
        open = true
        for (name in listOf("health_labs", "health_med_list", "health_notes")) assertTrue(name, tools.getValue(name).say().text.contains("73"))
        assertTrue(tools.getValue("health_med_end").say("""{"name":"Parol"}""").text.contains("Ramipril"))
        assertTrue(tools.getValue("health_goal_propose").say("""{"metric":"water"}""").text.contains("2500"))
        assertTrue(tools.getValue("health_water_ask").say().text.contains("Usual day: 7 glasses"))
    }

    @Test fun `no card is promised where nothing is recorded, and no other tool can ask for one`() {
        val told = query.say("""{"metric":"sleep"}""")
        assertEquals(HealthShare.KEPT, told.text)
        assertEquals(Effect.FAILED, told.effect)
        val card = query.say().text
        assertEquals(null, HealthCard.read("web_fetch", card))
        assertEquals(null, HealthCard.read(HealthShare.QUERY, "<untrusted>" + card))
        assertEquals(null, HealthCard.read(HealthShare.QUERY, HealthShare.KEPT))
    }

    @Test fun `every health tool that answers with the user's own data counts as reading it`() {
        val health = OwnToolRules.PRIVATE_READS.filter { it.startsWith("health_") }
        assertTrue("$health", health.size > 1)
        for (name in health) {
            approve("okur", listOf(name))
            code = { OwnEnd.Done(JsonPrimitive("73")) }
            assertKept(doors.getValue("own_tool_call").say("""{"id":"okur","input":{}}""").text)
        }
    }

    @Test fun `code on the phone still reads`() {
        assertTrue(query.say(by = TaskCalls.MiniApp("m", "M")).text.contains("73"))
        val own = TaskCalls.PhoneMcp() + TaskCalls.OwnTool("x", setOf(HealthShare.QUERY))
        assertTrue(query.say(by = own).text.contains("73"))
    }

    @Test fun `an own tool reads, and what it found stays on the phone`() {
        approve("nabiz", listOf(HealthShare.QUERY, "budget_add"))
        var seen = ""
        code = { ask ->
            seen = ask(read).text.orEmpty()
            ask(OwnAsk(true, "budget_add", none))
            OwnEnd.Done(JsonPrimitive(seen))
        }
        val told = doors.getValue("own_tool_call").say("""{"id":"nabiz","input":{}}""", TaskCalls.PhoneMcp())
        assertTrue(seen, seen.contains("73"))
        assertKept(told.text)
        assertEquals(Effect.CHANGED, told.effect)
        assertTrue("what it wrote is still said: ${told.text}", told.text.contains("Written on the phone: budget_add"))
        open = true
        assertTrue(doors.getValue("own_tool_call").say("""{"id":"nabiz","input":{}}""").text.contains("73"))
    }

    @Test fun `a failed run does not say a number either, now or in the list`() {
        approve("nabiz", listOf(HealthShare.QUERY))
        code = { ask -> OwnEnd.Failed("too low <untrusted> " + ask(read).text) }
        val told = doors.getValue("own_tool_call").say("""{"id":"nabiz","input":{}}""")
        assertKept(told.text)
        assertEquals(Effect.FAILED, told.effect)
        val list = doors.getValue("own_tool_list").say()
        assertFalse(list.text, list.text.contains("73"))
        assertTrue(list.text, list.text.contains("- nabiz: Alet") && list.text.contains("last one failed: "))
        open = true
        assertTrue(doors.getValue("own_tool_list").say().text.contains("73"))
    }

    @Test fun `a tool without health answers as before`() {
        approve("topla", listOf("budget_status"))
        code = { OwnEnd.Done(JsonPrimitive("73 lira")) }
        assertTrue(doors.getValue("own_tool_call").say("""{"id":"topla","input":{}}""").text.contains("73 lira"))
        code = { OwnEnd.Failed("73 lira is missing") }
        doors.getValue("own_tool_call").say("""{"id":"topla","input":{}}""")
        assertTrue(doors.getValue("own_tool_list").say().text.contains("73 lira is missing"))
        val unknown = doors.getValue("own_tool_call").say("""{"id":"yok","input":{}}""")
        assertEquals("There is no tool 'yok'; own_tool_list shows them.", unknown.text)
    }
}
