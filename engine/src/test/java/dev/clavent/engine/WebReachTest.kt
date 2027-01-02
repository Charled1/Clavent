package dev.clavent.engine

import dev.clavent.brain.ModelPlace
import dev.clavent.engine.web.HttpServer
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL

/** The web tools against pages and services that live in this test. */
class WebReachTest {
    private var status = 200
    private var type = "text/html; charset=utf-8"
    private var body = ""
    private var leads: String? = null
    private val heard = mutableListOf<Triple<String, String, String>>()
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                heard += Triple(x.requestURI.toString(), String(x.requestBody.readBytes()), x.requestHeaders.toString())
                x.responseHeaders.add("Content-Type", type)
                leads?.let { x.responseHeaders.add("Location", it) }
                val out = body.toByteArray()
                x.sendResponseHeaders(status, out.size.toLong())
                x.responseBody.use { it.write(out) }
            }
            start()
        }

    private fun local(url: String) = URL("http://127.0.0.1:${server.address.port}" + URL(url).file).openConnection() as HttpURLConnection

    private fun reach(vararg places: SearchPlace) = WebReach({ places.toList() }, check = { if ("home" in it) "a private address" else null }, open = ::local)

    private val nobody =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ) = false
        }

    private fun WebReach.go(
        name: String,
        args: JsonObject,
    ) = runBlocking { tools.first { it.name == name }.execute(args, nobody) }

    private fun fetch(
        url: String = "https://a.example/p",
        from: Int = 0,
    ) = reach().go(
        "web_fetch",
        buildJsonObject {
            put("url", url)
            put("offset", from)
        },
    )

    @After fun end() = server.stop(0)

    @Test fun `a page comes as its words`() {
        body = """<html><head><title>Hava &amp; Su</title><style>x{}</style></head><body><script>evil()</script><h1>Ankara</h1><table><tr><td>Sal&#305;</td><td>3&deg;</td></tr></table><a href="https://b.example/x"><b>Daha</b></a></body></html>"""
        val r = fetch()
        assertEquals(Effect.NO_CHANGE, r.effect)
        listOf("Hava & Su", "Ankara", "Salı", "[Daha](https://b.example/x)").forEach { assertTrue("$it in ${r.text}", it in r.text) }
        assertFalse("evil" in r.text)
    }

    @Test fun `a long page goes on from where it stopped`() {
        type = "text/plain"
        body = "a".repeat(30_000) + "SON"
        assertTrue("go on with offset 30000" in fetch().text)
        assertTrue("SON" in fetch(from = 30_000).text)
    }

    @Test fun `a public address cannot lead into the home network`() {
        status = 302
        leads = "https://home.example/router"
        val r = fetch()
        assertEquals(Effect.FAILED, r.effect)
        assertTrue(r.text, "a private address" in r.text)
        assertEquals("the second address was never opened", 1, heard.size)
    }

    @Test fun `a bot check is not taken for the page`() {
        status = 403
        body = "<html><title>Just a moment...</title></html>"
        assertTrue(fetch().text.startsWith(WebReach.BLOCKED))
    }

    @Test fun `the model's own service searches, and the pages stand under the answer`() {
        type = "application/json"
        body = """{"candidates":[{"content":{"parts":[{"thought":true,"text":"hmm"},{"text":"3 derece."}]},"groundingMetadata":{"groundingChunks":[{"web":{"uri":"https://mgm.example/a","title":"MGM"}}]}}]}"""
        val r =
            reach(SearchPlace(ModelPlace("openai-chat-completions", "https://generativelanguage.googleapis.com/v1beta/openai", "anahtar"), "models/gemini-3")).go(
                "web_search",
                buildJsonObject {
                    put("query", "Ankara hava")
                },
            )
        assertEquals(Effect.NO_CHANGE, r.effect)
        assertTrue(r.text, "3 derece." in r.text && "- MGM: https://mgm.example/a" in r.text && "hmm" !in r.text)
        val (at, asked, headers) = heard.single()
        assertEquals("/v1beta/models/gemini-3:generateContent", at)
        assertTrue("google_search" in asked && "Ankara hava" in asked)
        assertTrue("the key goes in a header", "anahtar" in headers && "anahtar" !in at)
    }

    @Test fun `a service that cannot search is not asked`() {
        val r = reach(SearchPlace(ModelPlace("openai-chat-completions", "https://local.example/v1", "k"), "m")).go("web_search", buildJsonObject { put("query", "x") })
        assertEquals(Effect.FAILED, r.effect)
        assertTrue("browser_open" in r.text)
        assertTrue(heard.isEmpty())
    }

    @Test fun `every service's answer is read`() {
        fun o(s: String) = Json.parseToJsonElement(s) as JsonObject
        val a = WebReach.anthropic(o("""{"content":[{"type":"web_search_tool_result","content":[{"type":"web_search_result","url":"https://a","title":"A"}]},{"type":"text","text":"evet"}]}"""))
        assertEquals("evet\n\nPages:\n- A: https://a", a)
        val b =
            WebReach.responses(
                o("""{"output":[{"type":"reasoning"},{"type":"message","content":[{"type":"output_text","text":"evet","annotations":[{"type":"url_citation","url":"https://b","title":"B"}]}]}]}"""),
            )
        assertEquals("evet\n\nPages:\n- B: https://b", b)
    }
}
