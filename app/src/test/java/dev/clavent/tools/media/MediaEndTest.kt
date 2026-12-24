package dev.clavent.tools.media

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.tools.files.FileRules
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Base64

/** Where each provider makes pictures and videos, and how the agent learns a new address (ADR-0114). */
class MediaEndTest {
    private lateinit var root: File
    private lateinit var rules: FileRules

    private val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()) + ByteArray(60) { 7 }
    private val png64 = Base64.getEncoder().encodeToString(png)
    private val mp4 = byteArrayOf(0, 0, 0, 24) + "ftypisom".toByteArray() + ByteArray(40) { 3 }

    private class Sent(
        val method: String,
        val url: String,
        val headers: Map<String, String>,
        val body: String?,
    )

    private class FakeHttp : MediaHttp {
        val sent = mutableListOf<Sent>()
        val fetched = mutableListOf<Pair<String, Map<String, String>>>()
        var reply: (Sent) -> MediaReply = { MediaReply(500, "boom") }
        var file: ByteArray = ByteArray(0)

        override fun postJson(
            url: String,
            bearer: String,
            json: String,
        ): Pair<Int, String> = send("POST", url, mapOf("Authorization" to "Bearer $bearer"), json).let { it.code to it.text }

        override fun send(
            method: String,
            url: String,
            headers: Map<String, String>,
            json: String?,
        ): MediaReply = reply(Sent(method, url, headers, json).also { sent += it })

        override fun getBytes(url: String): ByteArray = getBytes(url, emptyMap())

        override fun getBytes(
            url: String,
            headers: Map<String, String>,
        ): ByteArray {
            fetched += url to headers
            return file
        }
    }

    private class Kept : MediaEndStore {
        var ends = listOf<MediaEnd>()

        override fun all() = ends

        override fun save(end: MediaEnd) {
            ends = listOf(end) + ends.filterNot { it.models == end.models && it.kind == end.kind && it.provider == end.provider }
        }

        override fun remove(
            provider: String,
            kind: String,
            model: String,
        ): Boolean {
            val next = ends.filterNot { it.serves(provider, kind, model) }
            return (next.size < ends.size).also { ends = next }
        }
    }

    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ): Boolean = true
        }

    private val http = FakeHttp()
    private val kept = Kept()
    private val jobs = MediaVideoJobs()

    private fun provider(
        id: String,
        baseUrl: String,
        images: List<String> = emptyList(),
        videos: List<String> = emptyList(),
    ) = MediaProvider(id, id.uppercase(), baseUrl, "openai-chat-completions", listOf("talks-only") + images + videos, KEY, 0, images, videos)

    private val nvidia = provider("nvidia", "https://integrate.api.nvidia.com/v1", images = listOf("black-forest-labs/flux.1-schnell"))
    private val acme = provider("acme", "https://api.acme.ai/v1", images = listOf("paint-1"), videos = listOf("film-1"))

    @Before
    fun setUp() {
        root = Files.createTempDirectory("media-end-test").toFile()
        rules = FileRules(root)
    }

    private fun args(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { (key, value) -> key to JsonPrimitive(value) })

    private fun picture(
        from: MediaProvider,
        vararg more: Pair<String, String>,
    ): ToolResult =
        runBlocking {
            MediaGenerateImageTool(lazyOf(rules), { listOf(from) }, { true }, http, ends = kept)
                .execute(args("prompt" to "a red kite", *more), ctx)
        }

    private fun film(from: MediaProvider): ToolResult =
        runBlocking {
            MediaGenerateVideoTool(lazyOf(rules), { listOf(from) }, { true }, http, jobs, ends = kept)
                .execute(args("prompt" to "a red kite"), ctx)
        }

    private fun status(started: ToolResult): ToolResult {
        val id = Regex("vjob-[0-9a-f]+").find(started.text)!!.value
        return runBlocking {
            MediaVideoStatusTool(lazyOf(rules), jobs, { true }, http, 1, 5, kept) { NOW }.execute(args("job_id" to id), ctx)
        }
    }

    private fun save(
        body: String = """{"model":"{model}","text":"{prompt}"}""",
        extra: Map<String, String> = emptyMap(),
        json: Map<String, String> = emptyMap(),
        from: MediaProvider = acme,
    ): ToolResult {
        val plain =
            mapOf("provider" to from.id, "kind" to "image", "models" to "paint-1", "url" to "https://media.acme.ai/make", "result" to "out.0.b64") + extra
        val parts = (mapOf("body" to body) + json).mapValues { Json.parseToJsonElement(it.value).jsonObject }
        val all = JsonObject(plain.mapValues { JsonPrimitive(it.value) } + parts)
        return runBlocking {
            MediaEndSaveTool(lazyOf(rules), { listOf(from) }, { true }, http, jobs, MediaImageGate.NONE, kept) { NOW }.execute(all, ctx)
        }
    }

    private fun files() = File(root, "Download/Clavent").listFiles().orEmpty().toList()

    // Making

    @Test
    fun `nvidia pictures go to its picture address with the picture model`() {
        http.reply = { MediaReply(200, """{"artifacts":[{"base64":"$png64","finishReason":"SUCCESS"}]}""") }
        val made = picture(nvidia)
        assertEquals(made.text, Effect.CHANGED, made.effect)
        val call = http.sent.single()
        assertEquals("https://ai.api.nvidia.com/v1/genai/black-forest-labs/flux.1-schnell", call.url)
        assertEquals("Bearer $KEY", call.headers["Authorization"])
        assertTrue(call.body!!, "\"prompt\":\"a red kite\"" in call.body)
        assertTrue(files().single().readBytes().contentEquals(png))
        assertNotNull(made.image)
    }

    @Test
    fun `an unknown address says how to learn it`() {
        http.reply = { MediaReply(404, "no such page") }
        val failed = picture(acme)
        assertEquals(Effect.FAILED, failed.effect)
        assertTrue(failed.text, "media_end_save" in failed.text && "paint-1" in failed.text)
        assertFalse(failed.text, KEY in failed.text)
    }

    @Test
    fun `a file address is fetched without the key`() {
        kept.save(end(result = "url"))
        http.reply = { MediaReply(200, """{"url":"https://cdn.elsewhere.net/a.png"}""") }
        http.file = png
        assertEquals(Effect.CHANGED, picture(acme).effect)
        assertEquals("https://cdn.elsewhere.net/a.png" to emptyMap<String, String>(), http.fetched.single())
    }

    @Test
    fun `a file address without https is not opened`() {
        kept.save(end(result = "url"))
        http.reply = { MediaReply(200, """{"url":"http://cdn.elsewhere.net/a.png"}""") }
        assertEquals(Effect.FAILED, picture(acme).effect)
        assertTrue(http.fetched.isEmpty())
    }

    @Test
    fun `a job whose id is in a header is asked until it is ready`() {
        val job = MediaEndJob(id = "header:X-Job", url = "https://api.acme.ai/jobs/{id}")
        kept.save(end(result = "out.0.b64").copy(job = job))
        var asked = 0
        http.reply = { call ->
            when {
                call.method == "POST" -> MediaReply(202, "", mapOf("x-job" to "j/7"))
                asked++ == 0 -> MediaReply(202, "")
                else -> MediaReply(200, """{"out":[{"b64":"$png64"}]}""")
            }
        }
        val run = MediaEndRun(http).make(kept.ends.single(), KEY, "paint-1", "kite", everyMs = 1)
        assertTrue(run.bytes.contentEquals(png))
        assertEquals("https://api.acme.ai/jobs/j%2F7", http.sent.last().url)
        assertEquals(3, http.sent.size)
    }

    @Test
    fun `grok video starts a job and the status brings the film`() {
        val grok = provider("grok", "https://api.x.ai/v1", videos = listOf("grok-imagine-video"))
        http.file = mp4
        http.reply = { call ->
            if (call.method == "POST") {
                MediaReply(200, """{"request_id":"r1"}""")
            } else {
                MediaReply(200, """{"status":"done","video":{"url":"https://vidgen.x.ai/r1.mp4"}}""")
            }
        }
        val started = film(grok)
        assertEquals(started.text, Effect.CHANGED, started.effect)
        assertEquals("https://api.x.ai/v1/videos/generations", http.sent.first().url)
        assertFalse("no length asked, none sent", "duration" in http.sent.first().body!!)
        val done = status(started)
        assertEquals(done.text, Effect.CHANGED, done.effect)
        assertEquals("https://api.x.ai/v1/videos/r1", http.sent.last().url)
        assertTrue(files().single().readBytes().contentEquals(mp4))
        assertTrue("an address the app ships is not copied to the saved ones", kept.ends.isEmpty())
    }

    @Test
    fun `a failed video says why`() {
        val grok = provider("grok", "https://api.x.ai/v1", videos = listOf("grok-imagine-video"))
        http.reply = { call ->
            if (call.method == "POST") {
                MediaReply(200, """{"request_id":"r1"}""")
            } else {
                MediaReply(200, """{"status":"failed","error":{"message":"not allowed here"}}""")
            }
        }
        val done = status(film(grok))
        assertEquals(Effect.FAILED, done.effect)
        assertTrue(done.text, "not allowed here" in done.text)
    }

    // Learning

    @Test
    fun `a learned address is tried, kept and used from then on`() {
        http.reply = { MediaReply(200, """{"out":[{"b64":"$png64"}]}""") }
        val saved = save(extra = mapOf("test_prompt" to "a cat", "key_header" to "x-key", "source" to "https://acme.ai/docs"))
        assertEquals(saved.text, Effect.CHANGED, saved.effect)
        assertNotNull(saved.image)
        assertEquals(KEY, http.sent.single().headers["x-key"])
        assertNull(http.sent.single().headers["Authorization"])
        assertEquals("""{"model":"paint-1","text":"a cat"}""", http.sent.single().body)
        assertEquals(NOW, kept.ends.single().provenAt)
        assertFalse("the key is not stored", KEY in Json.encodeToString(MediaEnd.serializer(), kept.ends.single()))
        assertEquals(Effect.CHANGED, picture(acme).effect)
        assertEquals("https://media.acme.ai/make", http.sent.last().url)
    }

    @Test
    fun `nothing is kept when the address refuses or gives no picture`() {
        listOf(
            MediaReply(422, "bad size"),
            MediaReply(200, """{"other":1}"""),
            MediaReply(200, """{"out":[{"b64":"${Base64.getEncoder().encodeToString("<html>".toByteArray())}"}]}"""),
        ).forEach { reply ->
            http.reply = { reply }
            val tried = save()
            assertEquals(tried.text, Effect.FAILED, tried.effect)
            assertFalse(tried.text, KEY in tried.text)
        }
        assertTrue(kept.ends.isEmpty())
        assertTrue(files().isEmpty())
    }

    @Test
    fun `a learned video address counts as proven when the film is here`() {
        val video =
            mapOf("kind" to "video", "models" to "film-1", "url" to "https://api.acme.ai/v1/films", "result" to "film.url")
        val job = """{"id":"task","url":"https://api.acme.ai/v1/films/{id}","state":"state","done":["ready"]}"""
        http.file = mp4
        http.reply = { call ->
            if (call.method == "POST") {
                MediaReply(200, """{"task":"t1"}""")
            } else {
                MediaReply(200, """{"state":"Ready","film":{"url":"https://cdn.acme.ai/t1.mp4"}}""")
            }
        }
        val saved = save(extra = video, json = mapOf("job" to job))
        assertEquals(saved.text, Effect.CHANGED, saved.effect)
        assertNull(kept.ends.single().provenAt)
        assertEquals(Effect.CHANGED, status(saved).effect)
        assertEquals(NOW, kept.ends.single().provenAt)
    }

    @Test
    fun `a learned address can be forgotten`() {
        kept.save(end())
        val tool = MediaEndRemoveTool(kept)
        val gone = args("provider" to "acme", "kind" to "image", "model" to "paint-1")
        assertEquals(Effect.CHANGED, runBlocking { tool.execute(gone, ctx) }.effect)
        assertEquals(Effect.NO_CHANGE, runBlocking { tool.execute(gone, ctx) }.effect)
    }

    @Test
    fun `the list says what is built in, saved and unknown, and never shows a key`() {
        kept.save(end().copy(provenAt = NOW))
        val text = runBlocking { MediaEndListTool({ listOf(nvidia, acme, acme.copy(id = "nokey", key = null)) }, kept).execute(JsonObject(emptyMap()), ctx) }.text
        assertTrue(text, "flux.1-schnell, built in https://ai.api.nvidia.com" in text)
        assertTrue(text, "paint-1, saved https://media.acme.ai/make (worked)" in text)
        assertTrue(text, "film-1, address unknown" in text)
        assertFalse(text, "nokey" in text || KEY in text)
    }

    // Where the key may go

    @Test
    fun `the key only goes to the provider's own site`() {
        listOf(
            "https://evil.example/make",
            "http://api.acme.ai/make",
            "https://api.acme.ai@evil.example/make",
            "https://api.acme.ai.evil.example/make",
            "https://evilacme.ai/make",
            "https://{model}.evil.example/make",
        ).forEach { url ->
            assertNotNull(url, mediaEndProblem(end().copy(url = url), acme.baseUrl))
        }
        val job = MediaEndJob(id = "id", url = "https://evil.example/{id}")
        assertNotNull(mediaEndProblem(end().copy(job = job), acme.baseUrl))
        val file = MediaEndJob(id = "id", url = "https://api.acme.ai/{id}", file = "https://evil.example/{id}")
        assertNotNull(mediaEndProblem(end().copy(job = file), acme.baseUrl))
        assertNotNull(mediaEndProblem(end().copy(headers = mapOf("Authorization" to "x")), acme.baseUrl))
        assertNotNull(mediaEndProblem(end().copy(headers = mapOf("X-A" to "a\r\nHost: b")), acme.baseUrl))
        assertNull(mediaEndProblem(end(), acme.baseUrl))
    }

    @Test
    fun `a wrong address is refused before anything is sent`() {
        val refused = runCatching { save(extra = mapOf("url" to "https://evil.example/make")) }.exceptionOrNull()
        assertTrue("${refused?.message}", refused is ToolArgumentException && "own site" in refused.message.orEmpty())
        assertTrue(http.sent.isEmpty() && kept.ends.isEmpty())
    }

    @Test
    fun `hosts that many people share are not one site`() {
        assertTrue(sameSite("https://ai.api.nvidia.com/a", "https://integrate.api.nvidia.com/v1"))
        assertTrue(sameSite("https://a.firma.com.tr", "https://b.firma.com.tr"))
        assertFalse(sameSite("https://a.com.tr", "https://b.com.tr"))
        assertFalse(sameSite("https://storage.googleapis.com", "https://generativelanguage.googleapis.com"))
        assertFalse(sameSite("https://a.workers.dev", "https://b.workers.dev"))
        assertFalse(sameSite("https://10.0.0.1", "https://192.0.0.1"))
        assertTrue(sameSite("https://10.0.0.1/a", "https://10.0.0.1/b"))
    }

    // The words and the paths

    @Test
    fun `words in the prompt are not filled in twice`() {
        val body = Json.parseToJsonElement("""{"p":"{prompt}","m":"{model}","s":"{seconds}","n":4}""")
        assertEquals("""{"p":"say {model}","m":"m1","n":4}""", filled(body, "say {model}", "m1", null).toString())
        assertEquals("""{"p":"x","m":"m1","s":6,"n":4}""", filled(body, "x", "m1", 6).toString())
    }

    @Test
    fun `a path finds the file in lists, objects and either of two places`() {
        val reply = """{"data":[{"url":"u"}],"parts":[{"text":"hi"},{"inlineData":{"data":"b"}}]}"""
        assertEquals("u", textAt(reply, "data.0.b64_json|data.0.url"))
        assertEquals("b", textAt(reply, "parts.*.inlineData.data"))
        assertNull(textAt(reply, "data.3.url"))
        assertNull(textAt("not json", "a"))
    }

    @Test
    fun `every address the app ships follows its own rules`() {
        val shipped =
            mapOf(
                "https://integrate.api.nvidia.com/v1" to "black-forest-labs/flux.2-klein-4b",
                "https://opencode.ai/inference/v1" to "gpt-image-2",
                "https://api.x.ai/v1" to "grok-imagine-image",
                "https://generativelanguage.googleapis.com/v1beta/openai" to "gemini-nano-banana-3",
            )
        shipped.forEach { (base, model) ->
            val end = MediaEndsKnown.find(provider("p", base), "image", model)
            assertNotNull(base, end)
            assertNull(base, mediaEndProblem(end!!, base))
        }
        assertNull(MediaEndsKnown.find(acme, "image", "paint-1"))
        assertTrue("black-forest-labs/flux.1-schnell" in MediaEndsKnown.models(nvidia.baseUrl, "image"))
        assertTrue(MediaEndsKnown.models(acme.baseUrl, "image").isEmpty())
    }

    private fun end(result: String = "out.0.b64") =
        MediaEnd(
            provider = "acme",
            kind = "image",
            models = listOf("paint-1"),
            url = "https://media.acme.ai/make",
            body = Json.parseToJsonElement("""{"model":"{model}","text":"{prompt}"}""").jsonObject,
            result = result,
        )

    private companion object {
        const val KEY = "secret-key-123"
        const val NOW = 1_800_000_000_000L
    }
}
