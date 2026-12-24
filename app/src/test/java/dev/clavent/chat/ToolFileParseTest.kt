package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The forge tools' result text carries the written file as "/sdcard/…" (ADR-0056). */
class ToolFileParseTest {
    @Test
    fun extractsXlsxPathAndMime() {
        assertEquals(
            "/sdcard/Download/Orion/rapor.xlsx" to
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            toolFileFromText("Wrote /sdcard/Download/Orion/rapor.xlsx (12345 bytes, XLSX, 4 blocks)."),
        )
    }

    @Test
    fun extractsChartPng() {
        assertEquals(
            "/sdcard/Download/Orion/chart-a2dec5f6.png" to "image/png",
            toolFileFromText("Wrote /sdcard/Download/Orion/chart-a2dec5f6.png (960x600, 10302 bytes, chart)."),
        )
    }

    @Test
    fun extractsMp4AsVideo() {
        assertEquals(
            "/sdcard/Download/Orion/clip-1.mp4" to "video/mp4",
            toolFileFromText("Wrote /sdcard/Download/Orion/clip-1.mp4 (999 bytes, video)."),
        )
    }

    @Test
    fun extractsZipAsArchiveMime() {
        assertEquals(
            "/sdcard/Download/Orion/archive-e07fe043.zip" to "application/zip",
            toolFileFromText("Wrote /sdcard/Download/Orion/archive-e07fe043.zip (20480 bytes, zip archive, 2 files)."),
        )
    }

    @Test
    fun noPathReturnsNull() {
        assertNull(toolFileFromText("No matching photos."))
        assertNull(toolFileFromText("Wrote a file somewhere else entirely"))
    }

    @Test
    fun extractsTxtAsPlainText() {
        assertEquals(
            "/sdcard/Download/Orion/a.txt" to "text/plain",
            toolFileFromText("Wrote /sdcard/Download/Orion/a.txt (applied patch to 1 files)."),
        )
    }

    @Test
    fun unknownExtensionReturnsNull() {
        assertNull(toolFileFromText("Wrote /sdcard/Download/Orion/notes.bin (12 bytes, binary)."))
    }
}
