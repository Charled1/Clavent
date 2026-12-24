package dev.clavent.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Stitch 40: the file card's pure decisions — kind by name/mime, Turkish size and duration text, archive listing. */
class FileCardLogicTest {
    private val tr: Locale = Locale.forLanguageTag("tr-TR")
    private val en: Locale = Locale.forLanguageTag("en-US")

    @Test fun `known extensions map to their card kind`() {
        assertEquals(FileKind.SPREADSHEET, fileKindOf("giderler.xlsx", "application/octet-stream"))
        assertEquals(FileKind.SPREADSHEET, fileKindOf("veri.csv", "text/csv"))
        assertEquals(FileKind.PDF, fileKindOf("rapor.pdf", "application/octet-stream"))
        assertEquals(FileKind.PDF, fileKindOf("rapor.PDF", "application/octet-stream"))
        assertEquals(FileKind.ARCHIVE, fileKindOf("fotograflar.zip", "application/octet-stream"))
        assertEquals(FileKind.ARCHIVE, fileKindOf("yedek.tar.gz", "application/octet-stream"))
        assertEquals(FileKind.IMAGE, fileKindOf("grafik.png", "application/octet-stream"))
        assertEquals(FileKind.VIDEO, fileKindOf("tatil.mp4", "application/octet-stream"))
        assertEquals(FileKind.DOCUMENT, fileKindOf("sozlesme.docx", "application/octet-stream"))
        assertEquals(FileKind.DOCUMENT, fileKindOf("sunum.pptx", "application/octet-stream"))
        assertEquals(FileKind.TEXT, fileKindOf("notlar.txt", "application/octet-stream"))
        assertEquals(FileKind.TEXT, fileKindOf("veri.json", "application/octet-stream"))
        assertEquals(FileKind.GENERIC, fileKindOf("bilinmeyen.bin", "application/octet-stream"))
    }

    @Test fun `mime type decides when the name has no known extension`() {
        assertEquals(FileKind.PDF, fileKindOf("download", "application/pdf"))
        assertEquals(FileKind.ARCHIVE, fileKindOf("download", "application/zip"))
        assertEquals(FileKind.IMAGE, fileKindOf("download", "image/jpeg"))
        assertEquals(FileKind.VIDEO, fileKindOf("download", "video/mp4"))
        assertEquals(FileKind.TEXT, fileKindOf("download", "text/plain"))
        assertEquals(FileKind.GENERIC, fileKindOf("download", "application/octet-stream"))
    }

    @Test fun `type label is the uppercased real extension`() {
        assertEquals("PDF", fileTypeLabel("rapor.pdf"))
        assertEquals("XLSX", fileTypeLabel("giderler.XLSX"))
        assertNull(fileTypeLabel("noext"))
        assertNull(fileTypeLabel("trailingdot."))
    }

    @Test fun `size formatting follows the given locale`() {
        assertEquals("0 B", formatFileSize(0, tr))
        assertEquals("512 B", formatFileSize(512, tr))
        assertEquals("1023 B", formatFileSize(1023, tr))
        assertEquals("1 KB", formatFileSize(1024, tr))
        assertEquals("12 KB", formatFileSize(12 * 1024, tr))
        assertEquals("1,5 KB", formatFileSize(1536, tr))
        assertEquals("48 MB", formatFileSize(48L * 1024 * 1024, tr))
        assertEquals("1,5 MB", formatFileSize(1536L * 1024, tr))
        assertEquals("1 GB", formatFileSize(1024L * 1024 * 1024, tr))
        assertEquals("1.5 KB", formatFileSize(1536, en))
        assertEquals("12 KB", formatFileSize(12 * 1024, en))
        assertEquals("0 B", formatFileSize(-42, tr))
    }

    @Test fun `duration formats as minutes or hours without a locale`() {
        assertEquals("0:00", formatVideoDuration(0))
        assertEquals("0:42", formatVideoDuration(42_000))
        assertEquals("1:01", formatVideoDuration(61_500))
        assertEquals("59:59", formatVideoDuration(3_599_000))
        assertEquals("1:00:00", formatVideoDuration(3_600_000))
        assertEquals("1:01:01", formatVideoDuration(3_661_000))
        assertNull(formatVideoDuration(-1))
    }

    @Test fun `footer path is the real parent folder without the sdcard prefix`() {
        assertEquals("Download/Orion", displayParentPath("/sdcard/Download/Orion/rapor.pdf"))
        assertEquals("Download", displayParentPath("/sdcard/Download/rapor.pdf"))
        assertEquals("sdcard", displayParentPath("/sdcard/rapor.pdf"))
        assertEquals("data/local/tmp", displayParentPath("/data/local/tmp/rapor.pdf"))
    }

    @Test fun `archive listing reads the real entries and sizes`() {
        val dir = Files.createTempDirectory("filecard-test").toFile()
        val zip = File(dir, "fotograflar.zip")
        ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(ZipEntry("bir.jpg"))
            out.write(ByteArray(5) { 1 })
            out.closeEntry()
            out.putNextEntry(ZipEntry("klasor/"))
            out.closeEntry()
            out.putNextEntry(ZipEntry("klasor/iki.jpg"))
            out.write(ByteArray(3) { 2 })
            out.closeEntry()
        }
        val entries = listArchiveEntries(zip)
        assertEquals(listOf(ArchiveEntry("bir.jpg", 5), ArchiveEntry("klasor/iki.jpg", 3)), entries)
        assertEquals(2, archiveEntryCount(zip))
        assertTrue(zip.delete())
    }

    @Test fun `corrupt archive lists as null`() {
        val dir = Files.createTempDirectory("filecard-test").toFile()
        val fake = File(dir, "sahte.zip").apply { writeText("not a zip") }
        assertNull(listArchiveEntries(fake))
        assertNull(archiveEntryCount(fake))
        assertTrue(fake.delete())
    }
}
