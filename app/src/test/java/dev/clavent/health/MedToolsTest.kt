package dev.clavent.health

import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** ADR-0045 slice 2: Clavent adds, lists, ends and logs medicines and supplements; deleting always asks. */
class MedToolsTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private var now = LocalDateTime.parse("2026-12-05T09:20").atZone(zone).toInstant().toEpochMilli()
    private val book = InMemoryHealthBook()
    private var changes = 0

    private class Ctx(val answer: Boolean) : ToolContext {
        val asked = mutableListOf<String>()

        override suspend fun requestApproval(
            title: String,
            detail: String,
        ): Boolean {
            asked += detail
            return answer
        }
    }

    private val tools = medTools(book, clock = { now }, zone = zone, onChange = { changes++ }, modelMayRead = { true }, deleteTitle = { "Sil?" })

    private fun call(
        name: String,
        ctx: ToolContext = Ctx(true),
        vararg args: Pair<String, Any>,
    ) = runBlocking {
        tools.first { it.name == name }.execute(JsonObject(args.associate { (k, v) -> k to if (v is Number) JsonPrimitive(v) else JsonPrimitive(v.toString()) }), ctx)
    }

    private fun meds() = runBlocking { book.meds() }

    @Test fun risksAndGroup() {
        val by = tools.associateBy(PhoneTool::name)
        assertEquals(Risk.WRITE, by.getValue("health_med_add").risk)
        assertEquals(Risk.READ, by.getValue("health_med_list").risk)
        assertEquals(Risk.WRITE, by.getValue("health_med_end").risk)
        assertEquals(Risk.WRITE, by.getValue("health_med_log").risk)
        assertEquals(Risk.SENSITIVE, by.getValue("health_med_delete").risk)
        assertTrue(tools.all { it.group == "health" })
    }

    @Test fun addKeepsKindScheduleAndTimesAndReschedules() {
        val r = call("health_med_add", Ctx(true), "kind" to "supplement", "name" to "D3", "dose" to "50 000 IU", "schedule" to "days:sun", "times" to "10:00", "weeks" to 8)
        assertEquals(r.text, Effect.CHANGED, r.effect)
        val m = meds().single()
        assertEquals(MedKind.SUPPLEMENT, m.kind)
        assertEquals(MedFrequency.Days(setOf(DayOfWeek.SUNDAY)), m.frequency)
        assertEquals(listOf(LocalTime.of(10, 0)), m.times)
        assertEquals(LocalDate.of(2026, 12, 5), m.start)
        assertEquals(LocalDate.of(2027, 1, 30), m.end)
        assertEquals(1, changes)
    }

    @Test fun badScheduleOrTimesAreRefusedWithAReason() {
        val r = call("health_med_add", Ctx(true), "kind" to "medicine", "name" to "X", "dose" to "1", "schedule" to "often", "times" to "09:00")
        assertEquals(Effect.FAILED, r.effect)
        assertTrue(r.text, r.text.contains("daily"))
        assertTrue(meds().isEmpty())
    }

    @Test fun logMarksTodaysOpenDoseAndListShowsIt() {
        call("health_med_add", Ctx(true), "kind" to "medicine", "name" to "Ramipril", "dose" to "5 mg", "schedule" to "daily", "times" to "09:15")
        val r = call("health_med_log", Ctx(true), "name" to "rami", "status" to "taken")
        assertEquals(r.text, Effect.CHANGED, r.effect)
        val log = runBlocking { book.doses(0, Long.MAX_VALUE) }.single()
        assertEquals(LocalDateTime.parse("2026-12-05T09:15").atZone(zone).toInstant().toEpochMilli(), log.dueAt)
        val list = call("health_med_list").text
        assertTrue(list, list.startsWith("<untrusted"))
        assertTrue(list, list.contains("Ramipril 5 mg") && list.contains("today 09:15 taken"))
    }

    @Test fun anUnknownOrAmbiguousNameIsRefused() {
        call("health_med_add", Ctx(true), "kind" to "supplement", "name" to "Omega-3", "dose" to "1000 mg", "schedule" to "daily", "times" to "21:00")
        call("health_med_add", Ctx(true), "kind" to "supplement", "name" to "Omega-6", "dose" to "1000 mg", "schedule" to "daily", "times" to "21:00")
        assertEquals(Effect.FAILED, call("health_med_log", Ctx(true), "name" to "omega", "status" to "taken").effect)
        assertEquals(Effect.FAILED, call("health_med_end", Ctx(true), "name" to "aspirin").effect)
    }

    @Test fun endStopsItFromTodayAndDeleteAsksFirst() {
        call("health_med_add", Ctx(true), "kind" to "medicine", "name" to "Ramipril", "dose" to "5 mg", "schedule" to "daily", "times" to "09:15")
        assertEquals(Effect.CHANGED, call("health_med_end", Ctx(true), "name" to "Ramipril").effect)
        assertEquals(LocalDate.of(2026, 12, 4), meds().single().end)
        assertTrue(!meds().single().activeOn(LocalDate.of(2026, 12, 5)))
        val list = call("health_med_list", Ctx(true)).text
        assertTrue(list, list.contains("ended"))
        val no = Ctx(false)
        assertEquals(Effect.NEEDS_USER, call("health_med_delete", no, "name" to "Ramipril").effect)
        assertEquals(1, no.asked.size)
        assertEquals(1, meds().size)
        assertEquals(Effect.CHANGED, call("health_med_delete", Ctx(true), "name" to "Ramipril").effect)
        assertTrue(meds().isEmpty())
        assertNull(runBlocking { book.med(1) })
    }
}
