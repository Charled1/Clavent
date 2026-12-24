package dev.clavent.health

import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** ADR-0045 slice 4: complaints, reports, doctor notes and stress, as Clavent writes and reads them. */
class NoteToolsTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val now = LocalDateTime.parse("2026-12-05T10:00").atZone(zone).toInstant().toEpochMilli()
    private val book = InMemoryHealthBook()

    private class Ctx(val answer: Boolean) : ToolContext {
        var asked = 0

        override suspend fun requestApproval(
            title: String,
            detail: String,
        ): Boolean {
            asked++
            return answer
        }
    }

    private val tools = noteTools(book, clock = { now }, zone = zone, modelMayRead = { true }, deleteTitle = { "Sil?" })

    private fun call(
        name: String,
        ctx: ToolContext = Ctx(true),
        vararg args: Pair<String, Any>,
    ) = runBlocking {
        tools.first { it.name == name }.execute(JsonObject(args.associate { (k, v) -> k to if (v is Number) JsonPrimitive(v) else JsonPrimitive(v.toString()) }), ctx)
    }

    private fun entries(type: EntryType? = null) = runBlocking { book.entries(type, 0, Long.MAX_VALUE) }

    @Test fun risksAndGroup() {
        val by = tools.associateBy(PhoneTool::name)
        assertEquals(Risk.WRITE, by.getValue("health_note_add").risk)
        assertEquals(Risk.WRITE, by.getValue("health_stress").risk)
        assertEquals(Risk.READ, by.getValue("health_notes").risk)
        assertEquals(Risk.WRITE, by.getValue("health_note_end").risk)
        assertEquals(Risk.SENSITIVE, by.getValue("health_note_delete").risk)
        assertTrue(tools.all { it.group == "health" })
    }

    @Test fun aComplaintIsSavedWithItsDayAndEnds() {
        val r = call("health_note_add", Ctx(true), "type" to "complaint", "title" to "Baş ağrısı", "body" to "sağ şakak", "date" to "2026-12-03")
        assertEquals(r.text, Effect.CHANGED, r.effect)
        val e = entries().single()
        assertEquals(EntryType.COMPLAINT, e.type)
        assertEquals(LocalDateTime.parse("2026-12-03T12:00").atZone(zone).toInstant().toEpochMilli(), e.at)
        val end = call("health_note_end", Ctx(true), "id" to e.id)
        assertEquals(end.text, Effect.CHANGED, end.effect)
        assertEquals(now, entries().single().endedAt)
    }

    @Test fun onlyAComplaintCanEnd() {
        call("health_note_add", Ctx(true), "type" to "report", "title" to "MR raporu")
        val r = call("health_note_end", Ctx(true), "id" to entries().single().id)
        assertEquals(Effect.FAILED, r.effect)
    }

    @Test fun stressTakesOneToTenAndTriggers() {
        assertEquals(Effect.FAILED, call("health_stress", Ctx(true), "score" to 11).effect)
        val r = call("health_stress", Ctx(true), "score" to 7, "triggers" to "iş, uyku")
        assertEquals(r.text, Effect.CHANGED, r.effect)
        val e = entries(EntryType.STRESS).single()
        assertEquals(7, e.score)
        assertEquals(listOf("iş", "uyku"), e.tags)
    }

    @Test fun notesListIsUntrustedAndFiltersByType() {
        call("health_note_add", Ctx(true), "type" to "doctor_note", "title" to "Kardiyoloji kontrol")
        call("health_stress", Ctx(true), "score" to 4)
        val r = call("health_notes", Ctx(true), "type" to "doctor_note")
        assertTrue(r.text, r.text.contains("<untrusted"))
        assertTrue(r.text, r.text.contains("Kardiyoloji kontrol"))
        assertFalse(r.text, r.text.contains("stress"))
    }

    @Test fun deleteAlwaysAsks() {
        call("health_note_add", Ctx(true), "type" to "complaint", "title" to "Öksürük")
        val id = entries().single().id
        val no = Ctx(false)
        assertEquals(Effect.NEEDS_USER, call("health_note_delete", no, "id" to id).effect)
        assertEquals(1, no.asked)
        assertEquals(1, entries().size)
        assertEquals(Effect.CHANGED, call("health_note_delete", Ctx(true), "id" to id).effect)
        assertTrue(entries().isEmpty())
    }
}
