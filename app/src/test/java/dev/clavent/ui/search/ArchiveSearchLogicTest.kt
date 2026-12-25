package dev.clavent.ui.search

import dev.clavent.chat.ChatHistory
import dev.clavent.memory.ArchiveFileEntry
import dev.clavent.memory.ArchiveFileKind
import dev.clavent.memory.SavedHit
import dev.clavent.memory.SavedKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

/** Stitch 49: grouping and ranking over the real local stores (saved search, chat titles, Download/Orion files). */
class ArchiveSearchLogicTest {
    private fun ms(iso: String): Long = Instant.parse(iso).toEpochMilli()

    private fun chat(
        id: String,
        title: String,
        modifiedIso: String,
        pinned: Boolean = false,
    ) = ChatHistory.Entry(id, title, ms(modifiedIso), pinned = pinned)

    @Test
    fun `saved hits map to screens and notes, summaries borrow their first line as title`() {
        val hits =
            archiveHitsFromSaved(
                listOf(
                    SavedHit(SavedKind.MEMORY, "Adres", "Ev adresi Kadıköy", LocalDate.of(2026, 11, 2), "m1"),
                    SavedHit(SavedKind.LIST, "Taşınma", "adres değişikliği", LocalDate.of(2026, 11, 3), "l1"),
                    SavedHit(
                        SavedKind.SCREEN,
                        "Chrome · Kargo",
                        "adres formu dolduruldu",
                        LocalDate.of(2026, 11, 4),
                        null,
                    ),
                    SavedHit(SavedKind.SUMMARY, "", "Günün özeti\nadres notları", LocalDate.of(2026, 11, 5), null),
                ),
            )
        assertEquals(
            listOf(ArchiveKind.NOTE, ArchiveKind.NOTE, ArchiveKind.SCREEN, ArchiveKind.NOTE),
            hits.map { it.kind },
        )
        assertEquals("m1", hits[0].ref)
        assertEquals("l1", hits[1].ref)
        assertEquals(LocalDate.of(2026, 11, 4), hits[2].at)
        assertEquals("Günün özeti", hits[3].title)
    }

    @Test
    fun `chat search matches folded title words, pinned first then newest, limit caps`() {
        val entries =
            listOf(
                chat("new", "Kulaklığı iade etsem mi", "2026-11-20T10:00:00Z"),
                chat("old-pin", "Kulaklık tavsiyesi", "2026-11-02T10:00:00Z", pinned = true),
                chat("other", "Hava durumu", "2026-11-21T10:00:00Z"),
            )
        val hits = searchChats("kulaklı iade", entries, ZoneOffset.UTC)
        assertEquals(listOf("new"), hits.map { it.ref })
        val ranked = searchChats("kulaklı", entries, ZoneOffset.UTC)
        assertEquals(listOf("old-pin", "new"), ranked.map { it.ref })
        assertEquals(LocalDate.of(2026, 11, 2), ranked[0].at)
        assertEquals(listOf("old-pin"), searchChats("kulaklı", entries, ZoneOffset.UTC, limit = 1).map { it.ref })
        assertTrue(searchChats("   ", entries, ZoneOffset.UTC).isEmpty())
    }

    @Test
    fun `file search matches file names, newest first, labelled with its folder`() {
        val files =
            listOf(
                ArchiveFile(
                    "kulaklik-fatura.pdf",
                    "/sdcard/Download/Orion/kulaklik-fatura.pdf",
                    ms("2026-11-14T09:00:00Z"),
                ),
                ArchiveFile(
                    "kulaklik-rapor.pdf",
                    "/sdcard/Download/Orion/kulaklik-rapor.pdf",
                    ms("2026-11-18T09:00:00Z"),
                ),
                ArchiveFile("notlar.txt", "/sdcard/Download/Orion/notlar.txt", ms("2026-11-19T09:00:00Z")),
            )
        val hits = searchFiles("kulaklık", files, ZoneOffset.UTC)
        assertEquals(listOf("kulaklik-rapor.pdf", "kulaklik-fatura.pdf"), hits.map { it.title })
        assertEquals(ArchiveKind.DOCUMENT, hits[0].kind)
        assertEquals("Download/Orion", hits[0].detail)
        assertEquals(LocalDate.of(2026, 11, 14), hits[1].at)
        assertTrue(searchFiles("kulaklık", files, ZoneOffset.UTC, limit = 0).isEmpty())
    }

    @Test
    fun `both folders the agent writes into are searched`() {
        val downloads = Files.createTempDirectory("downloads").toFile()
        for (name in listOf("Orion/fatura-1.pdf", "Clavent/fatura-2.pdf", "Baska/fatura-3.pdf")) {
            File(downloads, name).apply { parentFile!!.mkdirs() }.writeText("x")
        }
        val hits = searchFiles("fatura", agentFiles(downloads), ZoneOffset.UTC)
        assertEquals(setOf("Download/Orion", "Download/Clavent"), hits.map { it.detail }.toSet())
        downloads.deleteRecursively()
    }

    @Test
    fun `groups follow the mockup order, keep their ranking, and honour the chip filter`() {
        val hits =
            listOf(
                ArchiveHit(ArchiveKind.NOTE, "n", "n", null, "m1"),
                ArchiveHit(ArchiveKind.CHAT, "c1", "c1", null, "s1"),
                ArchiveHit(ArchiveKind.SCREEN, "e", "e", null, null),
                ArchiveHit(ArchiveKind.DOCUMENT, "b", "b", null, "/p"),
                ArchiveHit(ArchiveKind.CHAT, "c2", "c2", null, "s2"),
            )
        val groups = groupArchiveHits(hits, ArchiveFilter.ALL)
        assertEquals(
            listOf(ArchiveKind.DOCUMENT, ArchiveKind.SCREEN, ArchiveKind.CHAT, ArchiveKind.NOTE),
            groups.map { it.kind },
        )
        assertEquals(listOf("c1", "c2"), groups[2].hits.map { it.title })
        assertEquals(listOf(ArchiveKind.SCREEN), groupArchiveHits(hits, ArchiveFilter.SCREENS).map { it.kind })
        assertEquals(listOf(ArchiveKind.CHAT), groupArchiveHits(hits, ArchiveFilter.CHATS).map { it.kind })
        assertTrue(groupArchiveHits(emptyList(), ArchiveFilter.ALL).isEmpty())
    }

    @Test
    fun `snippet window centres on the first match and marks both cuts`() {
        val (snippet, ranges) =
            highlightedSnippet("Siparişiniz teslim edildi: Kulaklık kargoda", "kulaklık", radius = 10)
        assertEquals("…m edildi: Kulaklık kargoda", snippet)
        assertEquals(1, ranges.size)
        assertEquals("Kulaklık", snippet.substring(ranges[0]))
    }

    @Test
    fun `short text stays whole, folding still finds the word`() {
        val (snippet, ranges) = highlightedSnippet("Kablosuz kulaklık ANC", "KULAKLIK")
        assertEquals("Kablosuz kulaklık ANC", snippet)
        assertEquals(listOf("kulaklık"), ranges.map { snippet.substring(it) })
    }

    @Test
    fun `no match takes the text head and highlights nothing`() {
        val text = "a".repeat(80) + " sonu"
        val (snippet, ranges) = highlightedSnippet(text, "kulaklık", radius = 10)
        assertEquals("a".repeat(20) + "…", snippet)
        assertEquals(emptyList<IntRange>(), ranges)
    }

    @Test
    fun `indexed files map to photo, document and receipt hits ranked by the index search`() {
        val entries =
            listOf(
                ArchiveFileEntry(
                    "content://media/1",
                    "IMG_1.jpg",
                    ArchiveFileKind.PHOTO,
                    ms("2026-11-10T09:00:00Z"),
                    ms("2026-11-10T09:00:00Z"),
                    1L,
                    "deniz kenarinda cekilmis",
                ),
                ArchiveFileEntry(
                    "content://media/2",
                    "fis.jpg",
                    ArchiveFileKind.RECEIPT,
                    ms("2026-11-12T09:00:00Z"),
                    ms("2026-11-12T09:00:00Z"),
                    1L,
                    "TOPLAM 42,50 TL kulaklik",
                    path = "/sdcard/DCIM/fis.jpg",
                ),
                ArchiveFileEntry(
                    "content://docs/3",
                    "rapor.pdf",
                    ArchiveFileKind.PDF,
                    ms("2026-11-14T09:00:00Z"),
                    ms("2026-11-14T09:00:00Z"),
                    1L,
                    "kulaklik testi sonucu",
                ),
            )
        val hits = archiveHitsFromFiles(entries, "kulaklık", ZoneOffset.UTC)
        // Both match in text only, so the newer file wins the tie.
        assertEquals(listOf(ArchiveKind.DOCUMENT, ArchiveKind.RECEIPT), hits.map { it.kind })
        assertEquals("content://media/2", hits[1].ref)
        assertEquals(LocalDate.of(2026, 11, 12), hits[1].at)
        val groups = groupArchiveHits(hits, ArchiveFilter.DOCUMENTS)
        assertEquals(listOf(ArchiveKind.DOCUMENT, ArchiveKind.RECEIPT), groups.map { it.kind })
        assertTrue(groupArchiveHits(hits, ArchiveFilter.CHATS).isEmpty())
    }

    @Test
    fun `archive dates read day and month`() {
        assertEquals("14 November", formatArchiveDate(LocalDate.of(2026, 11, 14), Locale.ENGLISH))
    }
}
