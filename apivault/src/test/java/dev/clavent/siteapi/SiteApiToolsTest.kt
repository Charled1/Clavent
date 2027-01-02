package dev.clavent.siteapi

import dev.clavent.apivault.HostResolver
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.policy.AutoPolicy
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetAddress
import java.time.ZoneId

class SiteApiToolsTest {
    @Test fun localDocumentIsOnlyADraft() {
        val report = previewApi("""{"servers":[{"url":"https://example.org"}],"paths":{"/match":{"get":{"parameters":[{"name":"team"}],"security":[{"oauth":["read"]}]}}}}""")
        for (word in listOf("Draft", "example.org", "/match", "team", "oauth", "read")) assertTrue(word in report)
        assertTrue("Which HTTPS" in previewApi("{}"))
        assertTrue("Which permissions" in previewApi("""{"paths":{"/":{"get":{}}}}"""))
    }

    @get:Rule val folder = TemporaryFolder()

    private var nowMs = 1_750_000_000_000L

    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ): Boolean = true
        }

    private val page = "https://example-sports.test/fikstur"
    private val observed = "https://api.example-sports.test/v1/fixtures?league=tr1&day=2026-12-23"

    private fun resource(name: String): String = checkNotNull(javaClass.classLoader.getResource("siteapi/$name")) { "missing fixture $name" }.readText()

    private fun tools(answers: Map<String, SiteReply>): Map<String, PhoneTool> {
        val transport =
            object : SiteTransport {
                override fun get(
                    url: String,
                    headers: Map<String, String>,
                ): SiteReply =
                    if (url.endsWith("/robots.txt")) {
                        SiteReply(200, null, "text/plain", "User-agent: *\nAllow: /\n")
                    } else {
                        answers[url] ?: SiteReply(404, null, "text/plain", "")
                    }
            }
        val probe =
            object : PageProbe {
                override suspend fun load(pageUrl: String): ProbeOutcome = ProbeOutcome.Loaded(PageEvidence(pageUrl, 200, "Fikstür", resource("fikstur-page.html"), listOf(observed)))
            }
        val store = SiteRecipeStore(folder.newFile("recipes.json"))
        val resolver = HostResolver { host -> listOf(InetAddress.getByAddress(host, byteArrayOf(93, 184.toByte(), 216.toByte(), 34))) }
        val api = SiteApi(store, SiteFetcher(transport, resolver, { nowMs }) { nowMs += it }, probe, { nowMs }, ZoneId.of("Europe/Istanbul"))
        return siteApiTools(api).associateBy { it.name }
    }

    private fun run(
        tool: PhoneTool,
        json: String,
    ): ToolResult = runBlocking { tool.execute(Json.parseToJsonElement(json) as JsonObject, ctx) }

    @Test fun `seven tools with the risks the design names`() {
        val map = tools(emptyMap())
        assertEquals(
            mapOf(
                "site_api_preview" to Risk.READ,
                "site_api_find" to Risk.READ,
                "site_api_save" to Risk.WRITE,
                "site_api_call" to Risk.READ,
                "site_api_list" to Risk.READ,
                "site_api_repair" to Risk.WRITE,
                "site_api_delete" to Risk.WRITE,
            ),
            map.mapValues { it.value.risk },
        )
    }

    @Test fun `every site tool is classified for autonomous mode, only deleting asks`() {
        val map = tools(emptyMap())
        for (name in listOf("site_api_preview", "site_api_find", "site_api_call", "site_api_list", "site_api_save", "site_api_repair")) {
            assertTrue(name, name in AutoPolicy.AUTO_OK)
        }
        assertTrue("site_api_delete" in AutoPolicy.CARD_REQUIRED)
        assertEquals(7, map.size)
    }

    @Test fun `find wraps what the page offered in untrusted and saves nothing`() {
        val map = tools(mapOf(observed to SiteReply(200, null, "application/json", resource("fikstur-api.json"))))
        val result = run(map.getValue("site_api_find"), """{"page":"$page","wanted":"fikstür fixtures"}""")
        assertTrue(result.text, result.text.contains("<untrusted"))
        assertTrue(result.text, result.text.contains("data.matches"))
        assertEquals(Effect.NO_CHANGE, result.effect)
    }

    @Test fun `a save with lower case enum words is decoded and a secret parameter is refused`() {
        val map = tools(mapOf(observed to SiteReply(200, null, "application/json", resource("fikstur-api.json"))))
        run(map.getValue("site_api_find"), """{"page":"$page","wanted":"fixtures"}""")
        val definition =
            """{"id":"lig_fikstur","name":"Lig","pageUrl":"$page",
               "request":{"host":"api.example-sports.test","path":"/v1/fixtures","query":{"league":"{league}","day":"{day}"}},
               "params":[{"name":"league","type":"enum","values":["tr1","tr2"]},{"name":"day","type":"date"}],
               "rowsPath":"data.matches",
               "fields":[{"name":"home","path":"home.name","type":"text","check":{"kind":"non_blank"}},
                         {"name":"goalsHome","path":"score.home","type":"number","check":{"kind":"range","min":0,"max":30}},
                         {"name":"kickoff","path":"date","type":"date","check":{"kind":"date_iso"}}]}"""
        val saved = run(map.getValue("site_api_save"), """{"definition":${Json.Default.encodeToString(String.serializer(), definition)},"sample":"{\"league\":\"tr1\",\"day\":\"2026-12-23\"}"}""")
        assertEquals(saved.text, Effect.CHANGED, saved.effect)
        assertTrue(saved.text, saved.text.contains("<untrusted"))

        val rows = run(map.getValue("site_api_call"), """{"id":"lig_fikstur","values":"{\"league\":\"tr1\",\"day\":\"2026-12-23\"}","limit":2}""")
        assertTrue(rows.text, rows.text.contains("Rows: 2 of 3") && rows.text.contains("<untrusted"))

        val withToken =
            definition
                .replace("\"name\":\"day\",\"type\":\"date\"", "\"name\":\"token\",\"type\":\"text\",\"pattern\":\"[a-z0-9]+\"")
                .replace("\"day\":\"{day}\"", "\"day\":\"{token}\"")
        val refused = run(map.getValue("site_api_save"), """{"definition":${Json.Default.encodeToString(String.serializer(), withToken)},"sample":"{\"league\":\"tr1\",\"token\":\"x\"}"}""")
        assertEquals(refused.text, Effect.FAILED, refused.effect)
        assertTrue(refused.text, refused.text.contains("secret"))
    }

    @Test fun `call of an unknown recipe is not found and list is quiet when empty`() {
        val map = tools(emptyMap())
        assertEquals("No site recipes yet.", run(map.getValue("site_api_list"), "{}").text)
        val unknown = run(map.getValue("site_api_call"), """{"id":"nope","values":"{}"}""")
        assertEquals(Effect.FAILED, unknown.effect)
    }

    @Test fun `values must be a flat JSON object of plain values`() {
        assertEquals(mapOf("league" to "tr1", "n" to "3"), valuesOf("""{"league":"tr1","n":3}""", "values"))
        listOf("[1]", "\"x\"", """{"a":{"b":1}}""", """{"a":null}""").forEach { raw ->
            val failed = runCatching { valuesOf(raw, "values") }.isFailure
            assertTrue(raw, failed)
        }
    }
}
