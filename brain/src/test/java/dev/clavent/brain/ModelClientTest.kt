package dev.clavent.brain

import dev.clavent.brain.web.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** The three services' real stream forms against a server of our own; no key and no money. */
open class ModelClientTest {
    private class Asked(
        val path: String,
        val headers: Map<String, String>,
        val body: JsonObject,
    )

    private val asked = CopyOnWriteArrayList<Asked>()
    private val answers = ArrayDeque<Pair<Int, String>>()
    private val held = CompletableDeferred<Unit>()
    private var hang = false
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
            createContext("/") { x ->
                asked += Asked(x.requestURI.path, x.requestHeaders.entries.associate { it.key.lowercase() to it.value.first() }, Json.parseToJsonElement(x.requestBody.reader().readText()).jsonObject)
                val (status, text) = answers.removeFirst()
                x.sendResponseHeaders(status, 0)
                x.responseBody.write(text.toByteArray())
                x.responseBody.flush()
                if (hang) {
                    held.complete(Unit)
                    Thread.sleep(20_000)
                }
                x.close()
            }
            start()
        }

    @After fun end() = server.stop(0)

    private val waits = mutableListOf<Long>()
    private val client = ModelClient(pause = { waits += it }, open = ::open)

    internal open fun open(at: String): HttpURLConnection = URL(at).openConnection() as HttpURLConnection

    private val sms = ToolCard("sms_read", "Reads messages", Json.parseToJsonElement("""{"type":"object","properties":{"n":{"type":"integer"}}}""").jsonObject, write = false, resource = "sms")

    private fun place(api: String) = ModelPlace(api, "http://127.0.0.1:${server.address.port}/v1/", "gizli")

    private fun messages(s: String) = Json.parseToJsonElement(s).jsonArray

    private fun stream(vararg data: String) = data.joinToString("") { "event: x\ndata: $it\n\n" }

    private suspend fun step(
        api: String,
        said: String = """[{"role":"user","text":"bak"}]""",
        words: StringBuilder = StringBuilder(),
    ) = client.step(place(api), StepAsk("m", "sys", listOf(sms)), messages(said)) { words.append(it) }

    /** What the brain would hand back for [says], with a result after it. */
    private fun after(says: BrainSays): String {
        val c = says.calls.single()
        return """[{"role":"user","text":"bak"},{"role":"assistant","text":"${says.text}","calls":[{"callId":"${c.id}","tool":"${c.tool}","arguments":${c.arguments}}],"raw":${says.raw}},{"role":"tool","callId":"${c.id}","effect":"NO_CHANGE","text":"2 mesaj"}]"""
    }

    @Test fun `anthropic - words, call and thinking come through and go back unchanged`() =
        runBlocking {
            answers +=
                200 to
                stream(
                    """{"type":"message_start","message":{"usage":{"input_tokens":5,"cache_read_input_tokens":90,"output_tokens":1}}}""",
                    """{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":"","signature":""}}""",
                    """{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"imza=="}}""",
                    """{"type":"content_block_start","index":1,"content_block":{"type":"text","text":""}}""",
                    """{"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"Bakı"}}""",
                    """{"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"yorum"}}""",
                    """{"type":"content_block_start","index":2,"content_block":{"type":"tool_use","id":"tu1","name":"sms_read","input":{}}}""",
                    """{"type":"content_block_delta","index":2,"delta":{"type":"input_json_delta","partial_json":"{\"n\""}}""",
                    """{"type":"content_block_delta","index":2,"delta":{"type":"input_json_delta","partial_json":":2}"}}""",
                    """{"type":"message_delta","delta":{"stop_reason":"tool_use"},"usage":{"output_tokens":40}}""",
                    """{"type":"message_stop"}""",
                )
            val words = StringBuilder()
            val says = step("anthropic-messages", words = words)
            assertEquals("Bakıyorum", words.toString())
            assertEquals(BrainCall("tu1", "sms_read", Json.parseToJsonElement("""{"n":2}""").jsonObject, write = false, resource = "sms"), says.calls.single())
            assertEquals(95L to 40L, says.inputTokens to says.outputTokens)
            assertEquals("/v1/messages", asked[0].path)
            assertEquals("gizli", asked[0].headers["x-api-key"])

            answers += 200 to stream("""{"type":"content_block_start","index":0,"content_block":{"type":"text","text":"tamam"}}""", """{"type":"message_delta","delta":{"stop_reason":"end_turn"}}""")
            assertEquals("tamam", step("anthropic-messages", after(says)).text)
            val sent = asked[1].body.getValue("messages").jsonArray
            assertEquals(listOf("user", "assistant", "user"), sent.map { it.jsonObject.str("role") })
            val back = sent[1].jsonObject.list("content")
            assertEquals(listOf("thinking", "text", "tool_use"), back.map { it.str("type") })
            assertEquals("imza==", back[0].str("signature"))
            assertEquals("tu1", sent[2].jsonObject.list("content").single().str("tool_use_id"))
            // Nothing before the new messages may differ, or the service forgets what it has read.
            assertEquals(asked[0].body.getValue("messages").jsonArray[0], sent[0])
            assertEquals(asked[0].body - "messages", asked[1].body - "messages")
        }

    @Test fun `a summary at the start takes the sealed parts away`() =
        runBlocking {
            answers += 200 to stream("""{"type":"message_delta","delta":{"stop_reason":"end_turn"}}""")
            step(
                "anthropic-messages",
                """[{"role":"summary","text":"özet"},{"role":"user","text":"soru"},{"role":"assistant","old":true,"text":"cevap","calls":[],"raw":{"kind":"anthropic","content":[{"type":"thinking","thinking":"","signature":"x"}]}},{"role":"user","text":"bak"}]""",
            )
            val sent = asked[0].body.getValue("messages").jsonArray.map { it.jsonObject }
            assertEquals(listOf("user", "assistant", "user"), sent.map { it.str("role") })
            assertEquals(listOf("text"), sent[1].list("content").map { it.str("type") })
        }

    @Test fun `completions - a call in pieces and the model's own reasoning`() =
        runBlocking {
            answers +=
                200 to
                stream(
                    """{"choices":[{"delta":{"role":"assistant","content":null,"reasoning_content":"düşün"}}]}""",
                    """{"choices":[{"delta":{"content":"Bak"}}]}""",
                    """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","type":"function","function":{"name":"sms_read","arguments":""}}]}}]}""",
                    """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"{\"n\":1}"}}]}}]}""",
                    """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
                    """{"choices":[],"usage":{"prompt_tokens":7,"completion_tokens":3}}""",
                    "[DONE]",
                )
            val says = step("openai-completions")
            assertEquals("c1", says.calls.single().id)
            assertEquals(7L, says.inputTokens)
            assertEquals("Bearer gizli", asked[0].headers["authorization"])
            answers += 200 to stream("""{"choices":[{"delta":{"content":"ok"},"finish_reason":"stop"}]}""")
            step("openai-completions", after(says))
            val sent = asked[1].body.getValue("messages").jsonArray.map { it.jsonObject }
            assertEquals(listOf("system", "user", "assistant", "tool"), sent.map { it.str("role") })
            assertEquals("düşün", sent[2].str("reasoning_content"))
            assertEquals("""{"n":1}""", sent[2].list("tool_calls").single().obj("function")!!.str("arguments"))
        }

    @Test fun `gemini - each call's seal goes back, and two calls under one number stay two`() =
        runBlocking {
            answers +=
                200 to
                stream(
                    """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","type":"function","function":{"name":"sms_read","arguments":"{\"n\":1}"},"extra_content":{"google":{"thought_signature":"mühür"}}}]}}]}""",
                    """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c2","type":"function","function":{"name":"sms_read","arguments":"{\"n\":2}"}}]},"finish_reason":"stop"}]}""",
                )
            val says = step("openai-completions")
            assertEquals(listOf("c1", "c2"), says.calls.map { it.id })
            val calls = says.calls.joinToString(",") { """{"callId":"${it.id}","tool":"${it.tool}","arguments":${it.arguments}}""" }
            val told = Json.parseToJsonElement("""[{"role":"assistant","text":"","calls":[$calls],"raw":${says.raw}}]""").jsonArray

            fun sent(
                model: String,
                messages: JsonArray = told,
            ) = CompletionsWire.body(StepAsk(model, "", listOf(ToolCard("bos", "", Json.parseToJsonElement("""{"type":"object","properties":{}}""").jsonObject, false))), messages)

            fun JsonObject.seals() = list("messages").single { it.str("role") == "assistant" }.list("tool_calls").map { it.obj("extra_content")?.obj("google")?.str("thought_signature") }
            assertEquals(listOf("mühür", null), sent("gemini-3.8-flash").seals())
            assertEquals("another service does not know the field", listOf(null, null), sent("deepseek-chat").seals())
            assertNull(sent("gemini-3.8-flash").list("tools").single().obj("function")!!["parameters"])
            val foreign = JsonArray(told.map { JsonObject(it.jsonObject - "raw") })
            assertEquals(listOf("skip_thought_signature_validator", null), sent("gemini-3.8-flash", foreign).seals())
        }

    @Test fun `gemini - a tool's fields keep their names and lose only words it may not know`() {
        val schema =
            """{"type":"object","additionalProperties":false,"required":["default"],"properties":{"default":{"type":"array","items":{"type":"string","pattern":"a"},"minItems":1},"n":{"type":"integer","default":2,"minimum":1}}}"""
        val tools = listOf(ToolCard("ara", "Arar", Json.parseToJsonElement(schema).jsonObject, false))

        fun sent(model: String) = CompletionsWire.body(StepAsk(model, "", tools), JsonArray(emptyList())).list("tools").single()
        assertEquals(setOf("type", "function"), sent("gemini-3.8-flash").keys)
        assertEquals(
            Json.parseToJsonElement(
                """{"type":"object","required":["default"],"properties":{"default":{"type":"array","items":{"type":"string"},"minItems":1},"n":{"type":"integer","minimum":1}}}""",
            ),
            sent("gemini-3.8-flash").obj("function")!!["parameters"],
        )
        assertEquals(Json.parseToJsonElement(schema), sent("deepseek-chat").obj("function")!!["parameters"])
    }

    @Test fun `google's error, wrapped in a list, is read`() =
        runBlocking {
            answers += 400 to """[{"error":{"code":400,"message":"User location is not supported","status":"FAILED_PRECONDITION"}}]"""
            val failed = runCatching { step("openai-completions") }.exceptionOrNull()
            assertEquals("User location is not supported", failed?.message)
        }

    @Test fun `responses - sealed reasoning is handed in again`() =
        runBlocking {
            answers +=
                200 to
                stream(
                    """{"type":"response.output_item.done","item":{"id":"rs_1","type":"reasoning","encrypted_content":"mühür","summary":[]}}""",
                    """{"type":"response.output_text.delta","delta":"Bak"}""",
                    """{"type":"response.output_item.done","item":{"id":"fc_1","type":"function_call","status":"completed","call_id":"c9","name":"sms_read","arguments":"{\"n\":3}"}}""",
                    """{"type":"response.completed","response":{"usage":{"input_tokens":8,"output_tokens":2}}}""",
                )
            val says = step("openai-responses")
            assertEquals("Bak" to "c9", says.text to says.calls.single().id)
            answers += 200 to stream("""{"type":"response.completed","response":{}}""")
            step("openai-responses", after(says))
            val sent = asked[1].body.getValue("input").jsonArray.map { it.jsonObject }
            assertEquals(listOf(null, "reasoning", "function_call", "function_call_output"), sent.map { it.str("type") })
            assertEquals("mühür", sent[1].str("encrypted_content"))
            assertNull(sent[1].str("id"))
            assertEquals("false", asked[1].body.getValue("store").jsonPrimitive.content)
        }

    @Test fun `half an answer never runs`() =
        runBlocking {
            val start = """{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"t","name":"sms_read","input":{}}}"""
            val half = """{"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{\"n\":"}}"""
            answers += 200 to stream(start, half)
            answers += 200 to stream(start, half, """{"type":"message_delta","delta":{"stop_reason":"max_tokens"}}""")
            answers += 200 to stream(start, half, """{"type":"message_delta","delta":{"stop_reason":"tool_use"}}""")
            answers += 200 to stream("""{"type":"message_delta","delta":{"stop_reason":"refusal"}}""")
            repeat(4) {
                try {
                    step("anthropic-messages")
                    fail("answer $it was used")
                } catch (e: ModelFailed) {
                    assertFalse("gizli" in e.message.orEmpty())
                }
            }
        }

    @Test fun `a busy service is asked again, a refused key is not`() =
        runBlocking {
            answers += 529 to """{"error":{"message":"Overloaded"}}"""
            answers += 200 to stream("""{"type":"message_delta","delta":{"stop_reason":"end_turn"}}""")
            step("anthropic-messages")
            assertEquals(1, waits.size)
            answers += 401 to """{"error":{"message":"invalid x-api-key"}}"""
            try {
                step("anthropic-messages")
                fail()
            } catch (e: ModelFailed) {
                assertEquals("invalid x-api-key (HTTP 401)" to 401, e.message to e.status)
            }
            assertEquals(1, waits.size)
        }

    @Test fun `a service that stays busy is asked four times, says so each time and gives its number`() =
        runBlocking {
            repeat(4) { answers += 503 to """[{"error":{"code":503,"message":"This model is currently experiencing high demand.","status":"UNAVAILABLE"}}]""" }
            val told = mutableListOf<Pair<Int, Int>>()
            val failed =
                runCatching {
                    client.step(
                        place("openai-completions"),
                        StepAsk("m", "sys", emptyList()),
                        messages("""[{"role":"user","text":"bak"}]"""),
                        { n, of -> told += n to of },
                    )
                }.exceptionOrNull()
            assertEquals("This model is currently experiencing high demand. (HTTP 503)", failed?.message)
            assertEquals(listOf(2 to 4, 3 to 4, 4 to 4), told)
            assertEquals(listOf(2_000L, 4_000L, 8_000L), waits)
        }

    @Test fun `stopping ends a running answer at once`() =
        runBlocking {
            hang = true
            answers += 200 to stream("""{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""")
            val run = async(kotlinx.coroutines.Dispatchers.Default) { step("anthropic-messages") }
            withTimeout(5_000) { held.await() }
            val from = System.nanoTime()
            run.cancel()
            withTimeout(3_000) { run.join() }
            assertTrue((System.nanoTime() - from) / 1_000_000 < 1_000)
        }
}

/** Every rule above once more over the line to a model on the home network. */
class LanModelClientTest : ModelClientTest() {
    override fun open(at: String): HttpURLConnection = LanConnection(URL(at))

    @Test fun onlyTheHomeNetworkIsSpokenToWithoutTls() {
        listOf("http://192.168.1.20:11434/v1", "http://10.0.2.2/v1", "http://172.20.0.4:1234/", "http://ev.local:11434/v1").forEach { assertTrue(it, LanConnection.fits(URL(it))) }
        listOf("https://192.168.1.20/v1", "http://8.8.8.8/v1", "http://api.ornek.com/v1", "http://172.32.0.1/", "http://192.168.1.20.ornek.com/", "http://127.0.0.1:1/", "http://10.0.0.999/")
            .forEach { assertFalse(it, LanConnection.fits(URL(it))) }
    }
}
