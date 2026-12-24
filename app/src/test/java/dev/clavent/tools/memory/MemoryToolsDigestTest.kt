package dev.clavent.tools.memory

import dev.clavent.mcp.ToolContext
import dev.clavent.memory.FileDigestStore
import dev.clavent.memory.VaultStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.ZoneId

class MemoryToolsDigestTest {
    @get:Rule val tmp = TemporaryFolder()

    private val zone = ZoneId.of("Europe/Istanbul")
    private val day = LocalDate.of(2026, 11, 12)
    private val screenDir by lazy { tmp.newFolder("screen") }
    private val digestDir by lazy { tmp.newFolder("digests") }
    private val store by lazy { VaultStore({ screenDir }, { zone }) }
    private val digests by lazy { FileDigestStore { digestDir } }
    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ) = true
        }

    private fun at(h: Int) = day.atTime(h, 0).atZone(zone).toInstant().toEpochMilli()

    @Test fun searchFindsTheDailySummaryToo() =
        runBlocking {
            digests.write(day, "## Sonra lazım olabilecekler\n- Kargo takip 7781234, yarın teslim")
            val text = MemorySearchTool(store, { true }, digests).execute(buildJsonObject { put("query", "kargo") }, ctx).text
            assertTrue(text, "2026-11-12" in text && "7781234" in text)
            assertTrue(text, "<untrusted source=\"screen-memory\">" in text)
        }

    @Test fun summaryHitsComeBeforeScreenHits() =
        runBlocking {
            store.append(VaultStore.Capture(at(10), "Chrome", "Kargo", "Kargo sayfası açık"))
            digests.write(day, "- Kargo yarın geliyor")
            val text = MemorySearchTool(store, { true }, digests).execute(buildJsonObject { put("query", "kargo") }, ctx).text
            assertTrue(text, text.indexOf("Kargo yarın geliyor") < text.indexOf("Kargo sayfası açık"))
        }

    @Test fun timelineStartsWithTheSummaryOfThatDay() =
        runBlocking {
            store.append(VaultStore.Capture(at(10), "Chrome", "Kargo", "Kargo sayfası açık"))
            digests.write(day, "## Öne çıkanlar\n- Ahmet ile buluşma")
            val text = MemoryTimelineTool(store, { true }, digests).execute(buildJsonObject { put("date", day.toString()) }, ctx).text
            assertTrue(text, "Ahmet ile buluşma" in text && text.indexOf("Ahmet") < text.indexOf("10:00"))
        }
}
