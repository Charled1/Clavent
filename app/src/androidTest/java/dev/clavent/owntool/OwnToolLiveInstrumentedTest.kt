package dev.clavent.owntool

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.clavent.ClaventApp
import dev.clavent.keepalive.KeepAliveService
import dev.clavent.mcp.ToolRegistry
import dev.clavent.tools.own.OwnTool
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.YearMonth

/** ADR-0109 from the yes to the record: the tool that comes with the app, the real policy engine, the real budget. */
@RunWith(AndroidJUnit4::class)
class OwnToolLiveInstrumentedTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ClaventApp

    private fun approved(id: String): OwnTool {
        app.ownTools.offerSeeds()
        app.ownTools.store.find(id)?.waiting?.let { app.ownTools.store.approve(id, it.mark) }
        return checkNotNull(app.ownTools.store.find(id)?.live)
    }

    private fun shares() = app.budgetStore.read(YearMonth.now()).entries.count { it.note == "Fiş payı" }

    private fun bill(total: Int) =
        Json.parseToJsonElement("""{"total":$total,"people":["Sen","Can","Ece"],"me":"Sen","items":[{"name":"Pide","price":1080}]}""") as JsonObject

    @Test fun anApprovedToolWritesItsRecordWithoutACardAndAWrongReceiptWritesNothing() =
        runBlocking {
            KeepAliveService.start(app)
            withTimeout(60_000) { while (ToolRegistry.liveHandler == null) delay(200) }
            val tool = approved("fis-bolen")
            val before = shares()
            val good = withTimeout(60_000) { app.ownTools.runner.run(tool, bill(1080)) }
            assertEquals(good.why, listOf("budget_add"), good.wrote)
            assertTrue(good.output.toString(), good.ok && good.output.toString().contains("\"written\":360"))
            assertEquals(before + 1, shares())

            val wrong = withTimeout(60_000) { app.ownTools.runner.run(tool, bill(1100)) }
            assertFalse(wrong.ok)
            assertTrue(wrong.why, wrong.why.contains("the lines add up to 1080.00"))
            assertEquals(before + 1, shares())
            assertEquals(listOf(true, false), app.ownTools.store.find(tool.id)?.runs?.takeLast(2)?.map { it.ok })
        }
}
