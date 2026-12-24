package dev.clavent.voice

import dev.clavent.engine.CapabilityCall
import dev.clavent.engine.CapabilityFailure
import dev.clavent.engine.CapabilityResult
import dev.clavent.engine.ProviderSpec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.TimeUnit

class SpeechStreamTest {
    @Test fun routesUseExactHostsAndKeepLegacyProviders() {
        assertEquals(SpeechStream.REALTIME, SpeechStream.resolve("https://api.openai.com/v1", "gpt-realtime-2.1-mini"))
        assertEquals(SpeechStream.GEMINI, SpeechStream.resolve("https://generativelanguage.googleapis.com/v1beta/openai", "gemini-live-1"))
        assertEquals(SpeechStream.ELEVENLABS, SpeechStream.resolve("https://api.elevenlabs.io", "eleven_flash_v2_5"))
        assertNull(SpeechStream.resolve("https://api.openai.com.example.com", "gpt-realtime"))
        assertNull(SpeechStream.resolve("https://custom.example/v1", "tts-1"))
        assertEquals(SpeechStream.PCM, SpeechStream.resolve("https://custom.example/v1", "pcm/voice/a"))
    }

    @Test fun liveEventsPreserveOrderAndStopOnlyOnTurnCompletion() {
        val out = mutableListOf<Int>()
        var ready = false

        fun event(raw: String) = liveEvent(raw, { ready = true }) { out.addAll(it.map(Byte::toInt)) }
        assertFalse(event("""{"setupComplete":{}}"""))
        assertTrue(ready)
        assertFalse(
            event("""{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AQI="}}]}}}"""),
        )
        assertTrue(event("""{"serverContent":{"turnComplete":true}}"""))
        assertFalse(event("""{"type":"response.output_audio.delta","delta":"AwQ="}"""))
        assertTrue(event("""{"type":"response.done","response":{"status":"completed"}}"""))
        assertEquals(listOf(1, 2, 3, 4), out)
        assertThrows(IllegalStateException::class.java) { event("""{"type":"response.done","response":{"status":"failed"}}""") }
        assertThrows(IllegalStateException::class.java) { event("""{"error":{"message":"redacted"}}""") }
    }

    @Test fun realtimeInputEscapesTextAndHasNoMicOrTools() {
        val text = "Türkçe\n\"bir\""
        val request = Json.parseToJsonElement(liveRequest(SpeechStream.REALTIME, "gpt-realtime", text)).jsonObject
        val response = request.getValue("response").jsonObject
        val item = response.getValue("input").jsonArray.single().jsonObject
        assertEquals(text, item.getValue("content").jsonArray.single().jsonObject.getValue("text").jsonPrimitive.content)
        assertFalse("tools" in response)
        val gemini = liveRequest(SpeechStream.GEMINI, "gemini-live-1", text)
        assertTrue("models/gemini-live-1" in gemini)
        assertFalse("Türkçe" in gemini)
    }

    private fun call(server: MockWebServer) =
        CapabilityCall(
            ProviderSpec("test", "Test", server.url("/v1").toString(), ProviderSpec.API_CHAT, listOf("pcm/custom")),
            "pcm/custom",
            "fake-key",
        )

    @Test fun firstAudioArrivesBeforeTheLastPacket() =
        runBlocking {
            MockWebServer().use { server ->
                server.enqueue(
                    MockResponse().setHeader("Content-Type", "audio/pcm")
                        .setBody(Buffer().write(byteArrayOf(1, 2, 3, 4))).throttleBody(2, 250, TimeUnit.MILLISECONDS),
                )
                val chunks = mutableListOf<ByteArray>()
                val result = streamSpeech(call(server), "Selam") { chunks += it }
                assertTrue(result is CapabilityResult.Ok)
                assertArrayEquals(byteArrayOf(1, 2), chunks.first())
                assertEquals(4, chunks.sumOf { it.size })
                val request = server.takeRequest()
                assertEquals("/v1/audio/speech", request.path)
                assertEquals("Bearer fake-key", request.getHeader("Authorization"))
                assertEquals("custom", Json.parseToJsonElement(request.body.readUtf8()).jsonObject["model"]?.jsonPrimitive?.content)
            }
        }

    @Test fun redirectsDoNotForwardKeysAndErrorsAreNotAudio() =
        runBlocking {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", server.url("/other")))
                server.enqueue(MockResponse().setResponseCode(401))
                server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("{}"))
                server.enqueue(MockResponse().setHeader("Content-Type", "audio/pcm"))
                repeat(4) {
                    val failed = streamSpeech(call(server), "Selam") { fail("unexpected audio") } as CapabilityResult.Failed
                    if (it == 1) assertEquals(CapabilityFailure.AUTH, failed.kind)
                }
                assertEquals(4, server.requestCount)
            }
        }
}
