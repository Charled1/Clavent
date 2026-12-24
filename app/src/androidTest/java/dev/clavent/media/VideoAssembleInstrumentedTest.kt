package dev.clavent.media

import android.graphics.Bitmap
import android.graphics.Color
import android.content.Context
import android.content.Intent
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolContext
import dev.clavent.tools.files.FileRules
import dev.clavent.tools.media.AndroidNarrationSynthesizer
import dev.clavent.tools.media.NarrationSynthesizer
import dev.clavent.tools.media.PcmAudio
import dev.clavent.tools.media.VideoAssembleTool
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

/** On-device encode path of `video_assemble` (ADR-0056 P3): a real MediaCodec MP4. */
@RunWith(AndroidJUnit4::class)
class VideoAssembleInstrumentedTest {
    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ): Boolean = true
        }

    private fun writePng(
        file: File,
        width: Int,
        height: Int,
        color: Int,
    ) {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        val out = ByteArrayOutputStream()
        check(bmp.compress(Bitmap.CompressFormat.PNG, 100, out))
        bmp.recycle()
        file.parentFile?.mkdirs()
        file.writeBytes(out.toByteArray())
    }

    @Test
    fun assemblesPlayableMp4FromPictures() =
        runBlocking {
            val root = Files.createTempDirectory("video-test").toFile()
            val rules = FileRules(root)
            val a = File(root, "DCIM/a.png")
            val b = File(root, "DCIM/b.png")
            writePng(a, 160, 120, Color.rgb(200, 30, 90))
            writePng(b, 160, 120, Color.rgb(30, 90, 200))
            val tool = VideoAssembleTool(lazyOf(rules), { true })
            val result =
                tool.execute(
                    buildJsonObject {
                        put("inputs", JsonArray(listOf(JsonPrimitive("/sdcard/DCIM/a.png"), JsonPrimitive("/sdcard/DCIM/b.png"))))
                        put("title", "Test")
                        put("caption", "Merhaba")
                        put("seconds_per_image", 0.5)
                    },
                    ctx,
                )
            assertEquals("tool result: ${result.text}", Effect.CHANGED, result.effect)
            val outputs = File(root, "Download/Clavent").listFiles().orEmpty().filter { it.extension == "mp4" }
            assertEquals(1, outputs.size)
            val mp4 = outputs.single()
            assertTrue("mp4 size ${mp4.length()}", mp4.length() > 1_000)
            val head = mp4.readBytes().take(12).toByteArray()
            assertEquals("ftyp", String(head.copyOfRange(4, 8), Charsets.US_ASCII))
        }

    @Test
    fun assemblesMp4WithNarrationTrack() =
        runBlocking {
            val root = Files.createTempDirectory("video-narration-test").toFile()
            val rules = FileRules(root)
            val a = File(root, "DCIM/a.png")
            val b = File(root, "DCIM/b.png")
            writePng(a, 160, 120, Color.rgb(20, 160, 90))
            writePng(b, 160, 120, Color.rgb(90, 30, 200))
            var synthesized = ""
            val synthesizer =
                object : NarrationSynthesizer {
                    override suspend fun synthesize(text: String): PcmAudio {
                        synthesized = text
                        // Half a second of silence stands in for speech; the
                        // AAC encode + mux path is what this test exercises.
                        return PcmAudio(44_100, 1, ShortArray(22_050))
                    }
                }
            val tool = VideoAssembleTool(lazyOf(rules), { true }, synthesizer)
            val result =
                tool.execute(
                    buildJsonObject {
                        put("inputs", JsonArray(listOf(JsonPrimitive("/sdcard/DCIM/a.png"), JsonPrimitive("/sdcard/DCIM/b.png"))))
                        put("narration", "İki görselin kısa anlatımı")
                        put("seconds_per_image", 0.5)
                    },
                    ctx,
                )
            assertEquals("tool result: ${result.text}", Effect.CHANGED, result.effect)
            assertEquals("İki görselin kısa anlatımı", synthesized)
            assertTrue(result.text, result.text.contains("with narration"))
            val outputs = File(root, "Download/Clavent").listFiles().orEmpty().filter { it.extension == "mp4" }
            assertEquals(1, outputs.size)
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(outputs.single().absolutePath)
                val mimes =
                    (0 until extractor.trackCount).map { index ->
                        extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)
                    }
                assertEquals(2, extractor.trackCount)
                assertTrue("tracks: $mimes", mimes.any { it?.startsWith("video/") == true })
                assertTrue("tracks: $mimes", mimes.any { it?.startsWith("audio/") == true })
            } finally {
                extractor.release()
            }
        }

    @Test
    fun assemblesMp4WithRealAndroidTtsNarration() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val ttsIntent = Intent("android.intent.action.TTS_SERVICE")
            Assume.assumeTrue(
                context.packageManager.queryIntentServices(ttsIntent, 0).isNotEmpty(),
            )
            val root = Files.createTempDirectory("video-real-tts-test").toFile()
            val rules = FileRules(root)
            val a = File(root, "DCIM/a.png")
            writePng(a, 160, 120, Color.rgb(180, 80, 20))
            val tool = VideoAssembleTool(lazyOf(rules), { true }, AndroidNarrationSynthesizer(context))
            val result =
                tool.execute(
                    buildJsonObject {
                        put("inputs", JsonArray(listOf(JsonPrimitive("/sdcard/DCIM/a.png"))))
                        put("narration", "Kısa anlatım testi")
                        put("seconds_per_image", 0.5)
                    },
                    ctx,
                )
            assertEquals("tool result: ${result.text}", Effect.CHANGED, result.effect)
            val outputs = File(root, "Download/Clavent").listFiles().orEmpty().filter { it.extension == "mp4" }
            assertEquals(1, outputs.size)
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(outputs.single().absolutePath)
                val mimes =
                    (0 until extractor.trackCount).map { index ->
                        extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)
                    }
                assertTrue("tracks: $mimes", mimes.any { it?.startsWith("audio/") == true })
            } finally {
                extractor.release()
            }
        }
}
