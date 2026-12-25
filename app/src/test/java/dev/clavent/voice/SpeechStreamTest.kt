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
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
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

    private fun call(server: MockWebServer) = call(server.url("/v1").toString())

    private fun call(base: String) =
        CapabilityCall(
            ProviderSpec("test", "Test", base, ProviderSpec.API_CHAT, listOf("pcm/custom")),
            "pcm/custom",
            "fake-key",
        )

    // The second packet leaves only after the first one was heard, so the order is proved without a clock.
    // MockWebServer's throttle also slows the request down, which made this test wait ten seconds and time out.
    @Test fun firstAudioArrivesBeforeTheLastPacket() =
        runBlocking {
            ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
                val heard = CountDownLatch(1)
                val request =
                    CompletableFuture.supplyAsync {
                        server.accept().use { socket ->
                            val seen = readRequest(socket.getInputStream().bufferedReader())
                            val out = socket.getOutputStream()
                            out.write("HTTP/1.1 200 OK\r\nContent-Type: audio/pcm\r\nContent-Length: 4\r\n\r\n".toByteArray())
                            out.write(byteArrayOf(1, 2))
                            out.flush()
                            check(heard.await(10, TimeUnit.SECONDS)) { "the first packet was held back" }
                            out.write(byteArrayOf(3, 4))
                            out.flush()
                            seen
                        }
                    }
                val chunks = mutableListOf<ByteArray>()
                val result =
                    streamSpeech(call("http://127.0.0.1:${server.localPort}/v1"), "Selam") {
                        chunks += it
                        heard.countDown()
                    }
                val (head, body) = request.get(10, TimeUnit.SECONDS)
                assertTrue(result is CapabilityResult.Ok)
                assertArrayEquals(byteArrayOf(1, 2), chunks.first())
                assertEquals(4, chunks.sumOf { it.size })
                assertTrue(head.first(), head.first().startsWith("POST /v1/audio/speech "))
                assertTrue(head.any { it.equals("Authorization: Bearer fake-key", ignoreCase = true) })
                assertEquals("custom", Json.parseToJsonElement(body).jsonObject["model"]?.jsonPrimitive?.content)
            }
        }

    private fun readRequest(input: BufferedReader): Pair<List<String>, String> {
        val head = generateSequence { input.readLine() }.takeWhile { it.isNotEmpty() }.toList()
        val length = head.first { it.startsWith("Content-Length:", ignoreCase = true) }.substringAfter(':').trim().toInt()
        // The body is plain ASCII here, so characters and bytes count the same.
        return head to String(CharArray(length) { input.read().toChar() })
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
