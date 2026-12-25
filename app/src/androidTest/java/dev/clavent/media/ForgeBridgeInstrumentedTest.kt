package dev.clavent.media

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/**
 * On-device contract of [ForgeBridge] (ADR-0056): the arm64
 * `libclavent_forge.so` must load through UniFFI/JNA, answer ping, and run
 * every forge operation on real bitmap bytes. Runs on the physical phone
 * (forgeSpike build, separate applicationId); timing is printed for the
 * record.
 */
@RunWith(AndroidJUnit4::class)
class ForgeBridgeInstrumentedTest {
    private fun bitmapPng(
        width: Int,
        height: Int,
    ): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (x in 0 until width) {
            for (y in 0 until height) {
                bitmap.setPixel(x, y, Color.rgb(x % 256, y % 256, (x + y) % 256))
            }
        }
        val out = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
        bitmap.recycle()
        return out.toByteArray()
    }

    @Test
    fun nativeLibraryLoadsAndAnswersPing() {
        assertTrue("libclavent_forge.so must load and resolve UniFFI entry points", ForgeBridge.ping())
    }

    @Test
    fun dimensionsAndResizeRoundTrip() {
        val png = bitmapPng(64, 32)
        assertEquals(64 to 32, ForgeBridge.dimensions(png))
        val resized = ForgeBridge.resizeToMaxDim(png, 16)
        assertEquals(16 to 8, ForgeBridge.dimensions(resized))
    }

    @Test
    fun resizeNeverUpscales() {
        val png = bitmapPng(8, 8)
        val resized = ForgeBridge.resizeToMaxDim(png, 128)
        assertEquals(8 to 8, ForgeBridge.dimensions(resized))
    }

    @Test
    fun cropAndRotateRoundTrip() {
        val png = bitmapPng(64, 32)
        val cropped = ForgeBridge.crop(png, 8, 4, 20, 10)
        assertEquals(20 to 10, ForgeBridge.dimensions(cropped))
        val rotated = ForgeBridge.rotate(png, 1)
        assertEquals(32 to 64, ForgeBridge.dimensions(rotated))
        val backAgain = ForgeBridge.rotate(rotated, 3)
        assertEquals(64 to 32, ForgeBridge.dimensions(backAgain))
    }

    @Test
    fun convertToJpegKeepsDimensions() {
        val png = bitmapPng(40, 24)
        val jpeg = ForgeBridge.convert(png, "jpeg", 80)
        assertEquals(0xFF.toByte(), jpeg[0])
        assertEquals(0xD8.toByte(), jpeg[1])
        assertEquals(40 to 24, ForgeBridge.dimensions(jpeg))
    }

    @Test
    fun chartRendersRequestedSize() {
        val png = ForgeBridge.chart(listOf(1.0, 4.0, 2.0, 8.0), 320, 200)
        assertEquals(320 to 200, ForgeBridge.dimensions(png))
        assertEquals(0x89.toByte(), png[0])
    }

    @Test
    fun docFormatsProduceExpectedMagic() {
        val spec =
            """{"title":"Rapor","blocks":[
                {"type":"heading","text":"Özet"},
                {"type":"paragraph","text":"Gelir arttı."},
                {"type":"table","headers":["Kalem","Tutar"],"rows":[["Kira","12000"]]},
                {"type":"chart","values":[1.0,4.0,2.0]}
            ]}"""
        val pdf = ForgeBridge.docRender(spec, "pdf")
        assertEquals('%'.code.toByte(), pdf[0])
        assertEquals('P'.code.toByte(), pdf[1])
        for (format in listOf("docx", "xlsx", "pptx")) {
            val bytes = ForgeBridge.docRender(spec, format)
            assertEquals(format, 'P'.code.toByte(), bytes[0])
            assertEquals(format, 'K'.code.toByte(), bytes[1])
        }
    }

    @Test
    fun dataSummaryAndArchiveRoundTrip() {
        val csv = "name,price\napple,10\npear,2.5\n".toByteArray(Charsets.UTF_8)
        val summary = ForgeBridge.summarizeData(csv, "csv")
        assertTrue(summary, summary.contains("\"rows\":2"))
        val zip =
            ForgeBridge.archiveCreate(
                listOf(
                    ArchiveEntryData("a.txt", "hello".toByteArray(Charsets.UTF_8)),
                    ArchiveEntryData("b.bin", byteArrayOf(1, 2, 3)),
                ),
                "zip",
            )
        val back = ForgeBridge.archiveExtract(zip, "zip")
        assertEquals(2, back.size)
        assertEquals("a.txt", back[0].name)
        assertTrue(back[0].data.contentEquals("hello".toByteArray(Charsets.UTF_8)))
        val tar = ForgeBridge.archiveCreate(listOf(ArchiveEntryData("a.txt", "hello".toByteArray(Charsets.UTF_8))), "tar")
        assertEquals("a.txt", ForgeBridge.archiveExtract(tar, "tar")[0].name)
    }

    @Test
    fun diffRoundTripOnDevice() {
        val oldText = "one\ntwo\nthree\n"
        val newText = "one\nTWO\nthree\nfour\n"
        val diff = ForgeBridge.diffTexts(oldText, newText, "a.txt", "a.txt")
        assertTrue(diff, diff.contains("-two") && diff.contains("+TWO"))
        val applied = ForgeBridge.applyUnifiedDiff(listOf(DiffTargetData("a.txt", oldText)), diff)
        assertEquals(newText, applied.files[0].content)
        val report = ForgeBridge.checkUnifiedDiff(listOf(DiffTargetData("a.txt", oldText)), diff)
        assertTrue(report, report.contains("OK"))
    }

    @Test
    fun resizeTimingRecorded() {
        val png = bitmapPng(512, 512)
        val started = System.nanoTime()
        val resized = ForgeBridge.resizeToMaxDim(png, 128)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertEquals(128 to 128, ForgeBridge.dimensions(resized))
        assertTrue("resize took ${elapsedMs}ms", elapsedMs < 30_000)
        println("ForgeBridge resize 512x512 -> 128 took ${elapsedMs}ms (device)")
    }
}
