package dev.clavent.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryExportTest {
    private fun memory(
        id: String = "id-1",
        kind: MemoryKind = MemoryKind.FACT,
        text: String = "I live in Istanbul",
        provenance: MemoryProvenance = MemoryProvenance.USER,
        source: String = "",
    ) = UserMemory(id, kind, text, 1_000L, 2_000L, provenance, 0L, source)

    @Test fun `round trip preserves every field`() {
        val memories =
            listOf(
                memory(),
                memory(
                    id = "id-2",
                    kind = MemoryKind.PREFERENCE,
                    text = "Prefers short replies",
                    provenance = MemoryProvenance.MODEL,
                    source = "task:task-42",
                ).copy(lastRecalledAt = 3_000L),
            )
        assertEquals(memories, MemoryExport.parse(MemoryExport.serialize(memories)))
    }

    @Test fun `empty list round trips`() {
        assertEquals(emptyList<UserMemory>(), MemoryExport.parse(MemoryExport.serialize(emptyList())))
    }

    @Test fun `serialized text is json carrying the stored kind names`() {
        // The store's encrypted JSON uses the enum names (FACT), so the export does too.
        val json = MemoryExport.serialize(listOf(memory()))
        assertTrue(json.contains("\"FACT\""))
        assertTrue(json.contains("I live in Istanbul"))
    }

    @Test fun `unreadable export text parses to null`() {
        assertNull(MemoryExport.parse("not json"))
        assertNull(MemoryExport.parse(""))
    }
}
