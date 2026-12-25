package dev.clavent.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Personal archive files (photos/PDFs/receipts): receipt heuristic, incremental indexing, gating, ranking. */
class ArchiveFilesTest {
    private fun candidate(
        uri: String,
        modifiedMs: Long = 1_000L,
        sizeBytes: Long = 100L,
        kind: ArchiveSourceKind = ArchiveSourceKind.PHOTO,
    ) = ArchiveCandidate(uri, "$uri.jpg", kind, dateMs = modifiedMs, modifiedMs = modifiedMs, sizeBytes = sizeBytes)

    private class FakeStore(var entries: List<ArchiveFileEntry> = emptyList()) : ArchiveFileStore {
        var saves = 0

        override fun load(): List<ArchiveFileEntry> = entries

        override fun save(next: List<ArchiveFileEntry>) {
            saves++
            entries = next
        }

        override fun clear() {
            entries = emptyList()
        }
    }

    @Test fun `a turkish receipt with total, vat and a currency amount is a receipt`() {
        val text = "MARKET\nFİŞ NO 0042\nEKMEK 25,50\nTOPLAM 1.250,75 TL\nKDV 191,35\n14.11.2026"
        assertTrue(ReceiptHeuristic.isReceipt(text))
    }

    @Test fun `an english receipt with TOTAL and a dollar amount is a receipt`() {
        assertTrue(ReceiptHeuristic.isReceipt("CORNER STORE\nTOTAL $42.50\n12/01/2026"))
    }

    @Test fun `a plain photo caption is not a receipt`() {
        assertFalse(ReceiptHeuristic.isReceipt("Dogum gunu fotografi, pasta ve arkadaslar"))
    }

    @Test fun `a price alone, without a receipt keyword, is not a receipt`() {
        assertFalse(ReceiptHeuristic.isReceipt("Ayakkabi 899,99 TL indirim kuponu bugun gecerli"))
    }

    @Test fun `indexing is incremental, re-indexes only a changed file and drops deleted ones`() {
        val store = FakeStore()
        val updater = ArchiveIndexUpdater(store)
        var extracted = 0
        val texts = mutableMapOf("a" to "kulaklik fotografi", "b" to "fis TOPLAM 10,00 TL KDV")
        val first =
            updater.update(true, true, listOf(candidate("a"), candidate("b"))) {
                extracted++
                texts[it.uri]
            }
        assertEquals(2, first)
        assertEquals(2, extracted)
        assertEquals(ArchiveFileKind.RECEIPT, store.entries.first { it.uri == "b" }.kind)
        assertEquals(ArchiveFileKind.PHOTO, store.entries.first { it.uri == "a" }.kind)

        extracted = 0
        val again =
            updater.update(true, true, listOf(candidate("a"), candidate("b"))) {
                extracted++
                "different text that must not be read"
            }
        assertEquals(0, again)
        assertEquals(0, extracted)
        assertEquals("kulaklik fotografi", store.entries.first { it.uri == "a" }.text)

        extracted = 0
        texts["b"] = "yeni fis TOPLAM 20,00 TL"
        val changed =
            updater.update(true, true, listOf(candidate("a"), candidate("b", modifiedMs = 2_000L))) {
                extracted++
                texts[it.uri]
            }
        assertEquals(1, changed)
        assertEquals(1, extracted)
        assertEquals("yeni fis TOPLAM 20,00 TL", store.entries.first { it.uri == "b" }.text)

        updater.update(true, true, listOf(candidate("b", modifiedMs = 2_000L))) { null }
        assertEquals(listOf("b"), store.entries.map { it.uri })
    }

    @Test fun `while the opt-in is off, or no source is picked, nothing is indexed or extracted`() {
        val store = FakeStore(listOf(ArchiveFileEntry("old", "old.jpg", ArchiveFileKind.PHOTO, 1L, 1L, 1L, "eski")))
        val updater = ArchiveIndexUpdater(store)
        var extracted = 0
        assertEquals(
            0,
            updater.update(false, true, listOf(candidate("a"))) {
                extracted++
                "x"
            },
        )
        assertEquals(
            0,
            updater.update(true, false, listOf(candidate("a"))) {
                extracted++
                "x"
            },
        )
        assertEquals(0, extracted)
        assertEquals(0, store.saves)
        assertEquals(listOf("old"), store.entries.map { it.uri })

        fun run(
            enabled: Boolean,
            sources: Boolean,
            charging: Boolean,
            interactive: Boolean,
        ) = ArchiveIndexing.shouldRun(enabled, sources, charging, interactive)
        assertFalse(run(enabled = false, sources = true, charging = true, interactive = false))
        assertFalse(run(enabled = true, sources = false, charging = true, interactive = false))
        assertFalse(run(enabled = true, sources = true, charging = false, interactive = true))
        assertTrue(run(enabled = true, sources = true, charging = true, interactive = true))
        assertTrue(run(enabled = true, sources = true, charging = false, interactive = false))
    }

    @Test fun `extracted text is capped per item`() {
        val store = FakeStore()
        ArchiveIndexUpdater(store).update(true, true, listOf(candidate("a"))) { "x".repeat(9_000) }
        assertTrue(store.entries.single().text.length <= ARCHIVE_TEXT_CAP)
    }

    @Test fun `search ranks title and text matches first, newest on a tie, and boosts embedding matches`() {
        val photo = ArchiveFileEntry("p", "kulaklik.jpg", ArchiveFileKind.PHOTO, 100L, 100L, 1L, "deniz kenari")
        val receipt =
            ArchiveFileEntry("r", "market.jpg", ArchiveFileKind.RECEIPT, 200L, 200L, 1L, "TOPLAM 10,00 TL kulaklik")
        val semantic =
            ArchiveFileEntry(
                "s",
                "nota.jpg",
                ArchiveFileKind.PDF,
                300L,
                300L,
                1L,
                "alakasiz",
                embedding = listOf(1.0, 0.0),
            )
        val hits =
            ArchiveFileSearch.search(
                "kulaklik",
                listOf(photo, receipt, semantic),
                queryEmbedding = listOf(1.0, 0.0),
            )
        // Title match (photo, 3) and text match (receipt, 1) both get the embedding of the query? No:
        // only `semantic` carries a vector, so it joins by meaning alone, after the keyword hits.
        assertEquals(listOf("p", "r", "s"), hits.map { it.entry.uri })
        assertTrue(ArchiveFileSearch.search("kulaklik", listOf(photo)).single().score > 0)
        assertTrue(ArchiveFileSearch.search("yokboyle", listOf(photo)).isEmpty())
    }

    @Test fun `the json store round-trips and clears`() {
        val dir = Files.createTempDirectory("archive-index").toFile()
        val file = File(dir, "index.json")
        val store = JsonArchiveFileStore(file)
        assertTrue(store.load().isEmpty())
        val entry =
            ArchiveFileEntry(
                "u",
                "t.jpg",
                ArchiveFileKind.RECEIPT,
                5L,
                6L,
                7L,
                "TOPLAM 1,00 TL",
                path = "/sdcard/x.jpg",
                embedding = listOf(0.5),
            )
        store.save(listOf(entry))
        assertEquals(listOf(entry), JsonArchiveFileStore(file).load())
        store.clear()
        assertTrue(store.load().isEmpty())
        assertFalse(file.exists())
    }
}
