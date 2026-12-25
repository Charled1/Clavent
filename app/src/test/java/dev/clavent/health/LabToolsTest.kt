package dev.clavent.health

import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** ADR-0045 slice 3: Clavent turns a lab sheet into a draft; nothing is saved as a result until the user confirms. */
class LabToolsTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val now = LocalDateTime.parse("2026-12-05T10:00").atZone(zone).toInstant().toEpochMilli()
    private val book = InMemoryHealthBook()
    private val sheet = "Glukoz 104 mg/dL 70-100\nTSH 2.1\nHasta: X"
    private val tools =
        labTools(book, read = {
            if (it == "/root/uploads/lab.jpg") Result.success(sheet) else Result.failure(IllegalArgumentException("REFUSED: not a chat upload or shared storage"))
        }, clock = { now }, zone = zone, modelMayRead = { true })

    private object Ctx : ToolContext {
        override suspend fun requestApproval(
            title: String,
            detail: String,
        ) = true
    }

    private fun call(
        name: String,
        vararg args: Pair<String, Any>,
    ) = runBlocking { tools.first { it.name == name }.execute(JsonObject(args.associate { (k, v) -> k to JsonPrimitive(v.toString()) }), Ctx) }

    @Test fun risksAndGroup() {
        val by = tools.associateBy(PhoneTool::name)
        assertEquals(Risk.WRITE, by.getValue("health_lab_draft").risk)
        assertEquals(Risk.READ, by.getValue("health_labs").risk)
        assertTrue(tools.all { it.group == "health" })
    }

    @Test fun aSheetBecomesADraftNotResults() {
        val r = call("health_lab_draft", "path" to "/root/uploads/lab.jpg", "date" to "2026-11-12", "source" to "Acıbadem")
        assertEquals(r.text, Effect.CHANGED, r.effect)
        assertTrue(r.text, r.text.contains("2 rows") && r.text.contains("1 unsure"))
        val d = runBlocking { book.drafts() }.single()
        assertEquals("Acıbadem", d.source)
        assertEquals(LocalDateTime.parse("2026-11-12T12:00").atZone(zone).toInstant().toEpochMilli(), d.takenAt)
        assertTrue(runBlocking { book.labs() }.isEmpty())
    }

    @Test fun aPathOutsideUploadsOrASheetWithNoRowsFails() {
        val refused = call("health_lab_draft", "path" to "/etc/passwd")
        assertEquals(Effect.FAILED, refused.effect)
        assertTrue(refused.text, refused.text.contains("REFUSED: not a chat upload or shared storage"))
        val empty = labTools(book, read = { Result.success("BİYOKİMYA") }, clock = { now }, zone = zone, modelMayRead = { true })
        val r = runBlocking { empty.first { it.name == "health_lab_draft" }.execute(JsonObject(mapOf("path" to JsonPrimitive("x"))), Ctx) }
        assertEquals(Effect.FAILED, r.effect)
        assertTrue(runBlocking { book.drafts() }.isEmpty())
    }

    @Test fun labsListsConfirmedValuesWithTheirRangeSide() {
        runBlocking { book.saveLabs(listOf(LabParse.result(LabRow("Glukoz", "104", "mg/dL", "70-100", false), now, "lab"))) }
        val r = call("health_labs")
        assertTrue(r.text, r.text.contains("<untrusted"))
        assertTrue(r.text, r.text.contains("Glukoz 104 mg/dL (ref 70-100, above)"))
    }
}
