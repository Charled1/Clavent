package dev.clavent.engine

import dev.clavent.brain.ModelPlace
import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

class SearchFallbackTest {
    private val calls = mutableListOf<String>()

    private suspend fun search(
        first: Int,
        second: Int,
    ) = WebReach({
        listOf("api.anthropic.com", "api.openai.com").map {
            SearchPlace(ModelPlace("test", "https://$it/v1", "key"), "m")
        }
    }, open = { at ->
        calls += at
        val status = if (calls.size == 1) first else second
        object : HttpURLConnection(URL(at)) {
            override fun connect() = Unit

            override fun disconnect() = Unit

            override fun usingProxy() = false

            override fun getOutputStream() = ByteArrayOutputStream()

            override fun getResponseCode() = status

            override fun getInputStream() = """{"output":[{"type":"message","content":[{"text":"found"}]}]}""".byteInputStream()
        }
    }).tools.first().run(Args(Json.parseToJsonElement("""{"query":"test"}""").jsonObject, setOf("query")))

    @Test fun outageUsesOneConfiguredAlternative() =
        runBlocking {
            val result = search(503, 200)
            assertEquals(Effect.NO_CHANGE, result.effect)
            assertTrue("found" in result.text && "503" in result.text)
            assertEquals(2, calls.size)
        }

    @Test fun denialNeverTransfersTheQuery() =
        runBlocking {
            assertEquals(Effect.NEEDS_USER, search(403, 200).effect)
            assertEquals(1, calls.size)
        }

    @Test fun bothOutagesExplained() =
        runBlocking {
            val result = search(503, 502)
            assertEquals(Effect.FAILED, result.effect)
            assertTrue("503" in result.text && "502" in result.text)
            assertEquals(2, calls.size)
        }
}
