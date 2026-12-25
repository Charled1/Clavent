package dev.clavent.engine

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

class ProviderRoutingTest {
    @Test fun pathsAndListingFallback() {
        val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val paths = CopyOnWriteArrayList<String>()
        val responder =
            thread {
                while (!server.isClosed) {
                    val client = runCatching { server.accept() }.getOrNull() ?: break
                    client.use {
                        val reader = it.getInputStream().bufferedReader()
                        val path = reader.readLine().split(" ")[1]
                        paths.add(path)
                        while (!reader.readLine().isNullOrEmpty()) Unit
                        val body = """{"data":[{"id":"hydrojen","architecture":{"input_modalities":["image"]}}]}"""
                        val status = if (path == "/api/v1/models") "404 Missing" else "200 OK"
                        val response =
                            "HTTP/1.1 $status\r\nConnection: close\r\nContent-Length: ${body.length}\r\n\r\n$body"
                        it.getOutputStream().write(response.toByteArray())
                    }
                }
            }
        try {
            val root = "http://127.0.0.1:" + server.localPort
            for (path in listOf("", "/openai/v1", "/v1", "/api/v1")) {
                val base = root + path
                val spec = ProviderSpec("local", "Local", base, ProviderSpec.API_CHAT, listOf("hydrojen"), false)
                assertEquals("$base/chat/completions", ModelDiscovery.testUrl("$base/", spec.api))
                val result = runBlocking { ModelDiscovery().fetch(spec, null) }
                assertEquals(true, (result as ModelCheckResult.Fetched).visionByModel["hydrojen"])
            }
            assertEquals(listOf("/models", "/openai/v1/models", "/v1/models", "/api/v1/models", "/api/models"), paths)
        } finally {
            server.close()
            responder.join()
        }
    }

    @Test fun metadataBeforeFamiliesAndUnknown() {
        val names =
            listOf("gemini", "gpt-4o", "gpt-4.1", "gpt-5", "claude", "qwen2.5-vl", "glm-4.5v", "llava", "pixtral")
        names.forEach { assertEquals(true, ModelVision.resolve("vendor/$it", false, emptyMap())) }
        assertEquals(false, ModelVision.resolve("gpt-5", true, mapOf("gpt-5" to false)))
        assertEquals(null, ModelVision.resolve("hydrojen", false, emptyMap()))
        val inputs = """{"supportedGenerationMethods":["generateContent"],"inputs":["TEXT","IMAGE"]}"""
        val item = Json.parseToJsonElement(inputs) as JsonObject
        assertEquals(true, ModelVision.advertised(item))
    }

    @Test fun unverifiedVisionDefaultsToTextAndExplicitSupportRestoresImages() {
        val provider = Provider("local", "Local", "https://host/api", ProviderSpec.API_CHAT, listOf("hydrojen"), true)
        assertTrue(AppLayerPatch.render(listOf(provider), null).contains(""""modalities":["text"]"""))
        val verified = provider.copy(visionByModel = mapOf("hydrojen" to true))
        assertTrue(AppLayerPatch.render(listOf(verified), null).contains(""""modalities":["text","image"]"""))
    }

    @Test fun refusalsAreSpecificToTheImageCapability() {
        assertTrue(ModelVision.rejected("Upstream request failed: model xyz not supported for vision INVALID_REQUEST 400"))
        assertTrue(ModelVision.rejected("This model does not support image inputs"))
        assertTrue(!ModelVision.rejected("Request failed: quota exceeded"))
        assertTrue(!ModelVision.rejected("INVALID_ATTACHMENT_REF"))
        assertTrue(!ModelVision.rejected(null))
    }
}
