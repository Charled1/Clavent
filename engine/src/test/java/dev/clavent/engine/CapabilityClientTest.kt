package dev.clavent.engine

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList

/**
 * ROADMAP 3b-3: the three OpenAI-compatible capability endpoint shapes — transcription upload,
 * speech synthesis and embeddings — as pure request builders and response parsers. Keys never
 * appear in a builder or a result.
 */
class CapabilityClientTest {
    private val base = "https://provider.example/v1"
    private val boundary = CapabilityClient.BOUNDARY

    @Test fun `endpoint urls extend the provider base url`() {
        assertEquals("$base/audio/transcriptions", CapabilityClient.transcriptionUrl(base))
        assertEquals("$base/audio/transcriptions", CapabilityClient.transcriptionUrl("$base/"))
        assertEquals("$base/audio/speech", CapabilityClient.speechUrl(base))
        assertEquals("$base/embeddings", CapabilityClient.embeddingsUrl(base))
        assertEquals("$base/embeddings", CapabilityClient.embeddingsUrl("$base/embeddings"))
    }

    @Test fun `endpoint urls reject a base that is not a plain http address`() {
        assertNull(CapabilityClient.transcriptionUrl(""))
        assertNull(CapabilityClient.transcriptionUrl("not a url"))
        assertNull(CapabilityClient.speechUrl("ftp://provider.example/v1"))
        assertNull(CapabilityClient.embeddingsUrl("https://user@provider.example/v1"))
    }

    @Test fun `the speech body carries model, text and voice`() {
        val body = Json.parseToJsonElement(CapabilityClient.speechBody("tts-1", "Merhaba", "alloy")).jsonObject
        assertEquals("tts-1", body.getValue("model").jsonPrimitive.content)
        assertEquals("Merhaba", body.getValue("input").jsonPrimitive.content)
        assertEquals("alloy", body.getValue("voice").jsonPrimitive.content)
        assertEquals("mp3", body.getValue("response_format").jsonPrimitive.content)
    }

    @Test fun `the embeddings body carries model and every text to embed`() {
        val bodyText = CapabilityClient.embeddingsBody("text-embedding-3-small", listOf("bir", "iki"))
        val body = Json.parseToJsonElement(bodyText).jsonObject
        assertEquals("text-embedding-3-small", body.getValue("model").jsonPrimitive.content)
        val input = body.getValue("input").jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("bir", "iki"), input)
    }

    @Test fun `the transcription body is multipart with the audio file inside`() {
        val audio = byteArrayOf(9, 8, 7, 6)
        val body = CapabilityClient.transcriptionBody("whisper-1", audio, "voice.wav", "tr")
        val text = body.toString(Charsets.ISO_8859_1)
        assertTrue(text.contains("name=\"model\""))
        assertTrue(text.contains("whisper-1"))
        assertTrue(text.contains("name=\"file\"; filename=\"voice.wav\""))
        assertTrue(text.contains("name=\"language\""))
        assertTrue(boundary in text)
        assertArrayEquals(audio, body.copyOfRange(body.indexOfSub(audio), body.indexOfSub(audio) + audio.size))
    }

    @Test fun `a transcription answer yields its text`() {
        assertEquals("merhaba orion", CapabilityClient.parseTranscription("""{"text":"merhaba orion"}"""))
        assertEquals("", CapabilityClient.parseTranscription("""{"text":""}"""))
        assertNull(CapabilityClient.parseTranscription("""{"other":1}"""))
        assertNull(CapabilityClient.parseTranscription("not json"))
    }

    @Test fun `an embeddings answer yields vectors in index order`() {
        val text = """{"data":[{"index":1,"embedding":[0.0,1.0]},{"index":0,"embedding":[1.0,0.0]}]}"""
        assertEquals(listOf(listOf(1.0, 0.0), listOf(0.0, 1.0)), CapabilityClient.parseEmbeddings(text))
        assertNull(CapabilityClient.parseEmbeddings("""{"data":[{"embedding":[1.0]}]}"""))
        assertNull(CapabilityClient.parseEmbeddings("not json"))
    }

    @Test fun `failure kinds name the short reason without any key`() {
        assertEquals(CapabilityFailure.AUTH, CapabilityClient.classifyFailure(401, "bad key", timedOut = false))
        assertEquals(CapabilityFailure.AUTH, CapabilityClient.classifyFailure(403, null, timedOut = false))
        assertEquals(CapabilityFailure.QUOTA, CapabilityClient.classifyFailure(429, null, timedOut = false))
        assertEquals(
            CapabilityFailure.QUOTA,
            CapabilityClient.classifyFailure(400, "insufficient quota", timedOut = false),
        )
        assertEquals(CapabilityFailure.TIMEOUT, CapabilityClient.classifyFailure(null, null, timedOut = true))
        assertEquals(CapabilityFailure.NETWORK, CapabilityClient.classifyFailure(null, null, timedOut = false))
        assertEquals(CapabilityFailure.HTTP, CapabilityClient.classifyFailure(500, "boom", timedOut = false))
    }

    @Test fun `the image probe targets the models list, never a generation endpoint`() {
        assertEquals("$base/models", ModelDiscovery.modelsUrl(base))
        assertEquals("$base/models", ModelDiscovery.modelsUrl("$base/models"))
        assertNull(ModelDiscovery.modelsUrl(""))
        assertNull(ModelDiscovery.modelsUrl("ftp://provider.example/v1"))
    }

    @Test fun `probing an image provider lists its models and generates nothing`() =
        runBlocking {
            val requests = CopyOnWriteArrayList<String>()
            val listener = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
            val serverThread = serveModelsOnce(listener, requests)
            try {
                val spec =
                    ProviderSpec(
                        "prov",
                        "Prov",
                        "http://127.0.0.1:${listener.localPort}/v1",
                        ProviderSpec.API_CHAT,
                        listOf("gpt-image-1"),
                        requiresKey = true,
                    )
                val result = CapabilityClient().probeImage(CapabilityCall(spec, "gpt-image-1", "test-key"))
                val ok = result as CapabilityResult.Ok
                assertEquals(listOf("gpt-image-1"), ok.value)
                assertEquals(listOf("GET /v1/models"), requests.toList())
                assertTrue(requests.none { it.contains("images") || it.contains("generations") })
            } finally {
                listener.close()
                serverThread.join()
            }
        }

    @Test fun `a rejected image probe reports the auth failure kind`() =
        runBlocking {
            val requests = CopyOnWriteArrayList<String>()
            val listener = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
            val serverThread = serveModelsOnce(listener, requests, status = 401)
            try {
                val spec =
                    ProviderSpec(
                        "prov",
                        "Prov",
                        "http://127.0.0.1:${listener.localPort}/v1",
                        ProviderSpec.API_CHAT,
                        listOf("gpt-image-1"),
                        requiresKey = true,
                    )
                val result = CapabilityClient().probeImage(CapabilityCall(spec, "gpt-image-1", "test-key"))
                val failed = result as CapabilityResult.Failed
                assertEquals(CapabilityFailure.AUTH, failed.kind)
                assertEquals(401, failed.code)
                assertEquals(listOf("GET /v1/models"), requests.toList())
            } finally {
                listener.close()
                serverThread.join()
            }
        }

    /** Serves one models-list answer on [listener] and records the request line, on a daemon thread. */
    private fun serveModelsOnce(
        listener: ServerSocket,
        requests: CopyOnWriteArrayList<String>,
        status: Int = 200,
    ): Thread {
        val thread =
            Thread {
                runCatching {
                    listener.use { server ->
                        server.accept().use { client ->
                            val reader = client.getInputStream().bufferedReader()
                            val requestLine = reader.readLine().orEmpty()
                            val parts = requestLine.split(" ")
                            requests += "${parts.firstOrNull().orEmpty()} ${parts.getOrNull(1).orEmpty()}"
                            while (true) {
                                val line = reader.readLine()
                                if (line.isNullOrEmpty()) break
                            }
                            val body = """{"data":[{"id":"gpt-image-1"}]}""".toByteArray(Charsets.UTF_8)
                            val head =
                                "HTTP/1.1 $status Probe\r\nContent-Type: application/json\r\n" +
                                    "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                            val output = client.getOutputStream()
                            output.write(head.toByteArray(Charsets.UTF_8))
                            output.write(body)
                            output.flush()
                        }
                    }
                }
            }
        thread.isDaemon = true
        thread.start()
        return thread
    }

    private fun ByteArray.indexOfSub(sub: ByteArray): Int {
        indices.forEach { start ->
            if (copyOfRange(start, start + sub.size).contentEquals(sub)) return start
        }
        throw AssertionError("subarray not found")
    }
}
