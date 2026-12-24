package dev.clavent.tools.media

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolContext
import dev.clavent.tools.files.FileRules
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Host contract of the remote video tools (ADR-0056 P5) with a fake transport. */
class MediaVideoToolTest {
    private lateinit var root: File
    private lateinit var rules: FileRules

    private val mp4Bytes =
        byteArrayOf(0, 0, 0, 24, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte()) + ByteArray(64) { 3 }

    private class FakeHttp : MediaHttp {
        val postUrls = mutableListOf<String>()
        val getJsonUrls = mutableListOf<String>()
        val getBytesUrls = mutableListOf<Pair<String, String?>>()
        var postHandler: (String, String) -> Pair<Int, String> = { _, _ -> 500 to "boom" }
        var getJsonHandler: (String) -> Pair<Int, String> = { 500 to "boom" }
        var downloadBytes: ByteArray = byteArrayOf(0, 0, 0, 24, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 1, 2, 3)

        override fun postJson(
            url: String,
            bearer: String,
            json: String,
        ): Pair<Int, String> {
            postUrls += url
            return postHandler(url, json)
        }

        override fun getJson(
            url: String,
            bearer: String,
        ): Pair<Int, String> {
            getJsonUrls += url
            return getJsonHandler(url)
        }

        override fun getBytes(url: String): ByteArray {
            getBytesUrls += url to null
            return downloadBytes
        }

        override fun getBytes(
            url: String,
            bearer: String?,
        ): ByteArray {
            getBytesUrls += url to bearer
            return downloadBytes
        }
    }

    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ): Boolean = true
        }

    private val openRouter =
        MediaProvider(
            id = "openrouter",
            displayName = "Openrouter",
            baseUrl = "https://openrouter.ai/api/v1",
            api = "openai-chat-completions",
            models = listOf("google/veo-3.1-fast"),
            key = "test-key",
        )

    @Before
    fun setUp() {
        root = Files.createTempDirectory("media-video-test").toFile()
        rules = FileRules(root)
    }

    private fun submitTool(
        providers: List<MediaProvider>,
        http: FakeHttp,
        jobs: MediaVideoJobs,
        health: MediaProviderHealth = MediaProviderHealth(),
    ) = MediaGenerateVideoTool(lazyOf(rules), { providers }, { true }, http, jobs, health)

    private fun statusTool(
        http: FakeHttp,
        jobs: MediaVideoJobs,
    ) = MediaVideoStatusTool(lazyOf(rules), jobs, { true }, http, pollIntervalMs = 5, pollBudgetMs = 2_000)

    private fun submitArgs(
        prompt: String = "a red panda climbing a tree",
        provider: String? = null,
        model: String? = null,
    ) =
        buildJsonObject {
            put("prompt", prompt)
            if (provider != null) put("provider", provider)
            if (model != null) put("model", model)
        }

    private fun jobIdOf(text: String): String =
        Regex("vjob-[a-z0-9]+").find(text)?.value ?: error("no job id in: $text")

    @Test
    fun submitThenStatusDownloadsMp4() =
        runBlocking {
            val http = FakeHttp()
            http.postHandler = { _, _ -> 200 to """{"id":"job123"}""" }
            var polls = 0
            http.getJsonHandler = {
                polls += 1
                if (polls == 1) {
                    200 to """{"status":"processing"}"""
                } else {
                    200 to """{"status":"completed","video_url":"https://cdn.example/v.mp4"}"""
                }
            }
            val jobs = MediaVideoJobs()
            val submitted = submitTool(listOf(openRouter), http, jobs).execute(submitArgs(), ctx)
            assertEquals(Effect.CHANGED, submitted.effect)
            assertTrue(http.postUrls.single().endsWith("/videos/generations"))
            val jobId = jobIdOf(submitted.text)
            val done = statusTool(http, jobs).execute(
                buildJsonObject { put("job_id", jobId) },
                ctx,
            )
            assertEquals(Effect.CHANGED, done.effect)
            val written = File(root, "Download/Clavent").listFiles().orEmpty().single { it.extension == "mp4" }
            assertTrue(written.readBytes().contentEquals(http.downloadBytes))
            assertTrue(done.text, done.text.contains("/sdcard/Download/Clavent/video-"))
            assertTrue(done.text, done.text.contains("google/veo-3.1-fast"))
        }

    @Test
    fun statusStillRunningReturnsNoChange() =
        runBlocking {
            val http = FakeHttp()
            http.postHandler = { _, _ -> 200 to """{"id":"job9"}""" }
            http.getJsonHandler = { 200 to """{"status":"processing"}""" }
            val jobs = MediaVideoJobs()
            val submitted = submitTool(listOf(openRouter), http, jobs).execute(submitArgs(), ctx)
            val status = statusTool(http, jobs).execute(
                buildJsonObject { put("job_id", jobIdOf(submitted.text)) },
                ctx,
            )
            assertEquals(Effect.NO_CHANGE, status.effect)
            assertTrue(status.text, status.text.contains("still processing"))
        }

    @Test
    fun soraStyleDownloadsViaContentEndpoint() =
        runBlocking {
            val http = FakeHttp()
            http.postHandler = { _, _ -> 200 to """{"id":"vid1","status":"queued"}""" }
            http.getJsonHandler = { 200 to """{"status":"completed"}""" }
            val jobs = MediaVideoJobs()
            val provider =
                openRouter.copy(
                    id = "customvid",
                    baseUrl = "https://api.example/v1",
                    api = "openai-responses",
                    models = listOf("sora-2"),
                )
            val submitted = submitTool(listOf(provider), http, jobs).execute(
                submitArgs(prompt = "waves", provider = "customvid"),
                ctx,
            )
            assertEquals(Effect.CHANGED, submitted.effect)
            assertTrue(http.postUrls.single().endsWith("/videos"))
            val done = statusTool(http, jobs).execute(
                buildJsonObject { put("job_id", jobIdOf(submitted.text)) },
                ctx,
            )
            assertEquals(Effect.CHANGED, done.effect)
            assertTrue(http.getBytesUrls.toString(), http.getBytesUrls.any { it.first.endsWith("/videos/vid1/content") && it.second == "test-key" })
        }

    @Test
    fun submitHttpErrorOnBothStylesFails() =
        runBlocking {
            val http = FakeHttp()
            http.postHandler = { _, _ -> 402 to """{"error":{"message":"Insufficient credits"}}""" }
            val jobs = MediaVideoJobs()
            val result = submitTool(listOf(openRouter), http, jobs).execute(submitArgs(), ctx)
            assertEquals(Effect.FAILED, result.effect)
            assertTrue(result.text, result.text.contains("HTTP 402"))
            assertEquals(2, http.postUrls.size)
        }

    @Test
    fun missingKeyIsExplicitNeedsUser() =
        runBlocking {
            val http = FakeHttp()
            val result = submitTool(listOf(openRouter.copy(key = null)), http, MediaVideoJobs()).execute(submitArgs(), ctx)
            assertEquals(Effect.NEEDS_USER, result.effect)
            assertTrue(result.text, result.text.contains("no API key"))
            assertTrue(http.postUrls.isEmpty())
        }

    @Test
    fun unknownJobIdFails() =
        runBlocking {
            val result = statusTool(FakeHttp(), MediaVideoJobs()).execute(
                buildJsonObject { put("job_id", "vjob-nope0000") },
                ctx,
            )
            assertEquals(Effect.FAILED, result.effect)
            assertTrue(result.text, result.text.contains("unknown job_id"))
        }

    @Test
    fun submitFallsBackToSecondProvider() =
        runBlocking {
            val http = FakeHttp()
            http.postHandler = { url, _ ->
                if (url.contains("bad.example")) {
                    402 to """{"error":{"message":"Insufficient credits"}}"""
                } else {
                    200 to """{"id":"vid7","status":"queued"}"""
                }
            }
            http.getJsonHandler = { 200 to """{"status":"completed"}""" }
            val jobs = MediaVideoJobs()
            val bad =
                MediaProvider(
                    id = "bad",
                    displayName = "BadProv",
                    baseUrl = "https://bad.example/api/v1",
                    api = "openai-chat-completions",
                    models = listOf("veo-3.1-fast"),
                    key = "bad-key",
                )
            val good =
                MediaProvider(
                    id = "good",
                    displayName = "GoodProv",
                    baseUrl = "https://vid.example/v1",
                    api = "openai-responses",
                    models = listOf("sora-2"),
                    key = "good-key",
                )
            val submitted = submitTool(listOf(bad, good), http, jobs).execute(submitArgs(prompt = "waves"), ctx)
            assertEquals(Effect.CHANGED, submitted.effect)
            assertTrue(submitted.text, submitted.text.contains("GoodProv"))
            val done = statusTool(http, jobs).execute(
                buildJsonObject { put("job_id", jobIdOf(submitted.text)) },
                ctx,
            )
            assertEquals(Effect.CHANGED, done.effect)
            assertTrue(http.getBytesUrls.toString(), http.getBytesUrls.any { it.first.endsWith("/videos/vid7/content") })
        }

    @Test
    fun stickyWinnerIsTriedFirstOnTheNextSubmit() =
        runBlocking {
            val http = FakeHttp()
            http.postHandler = { url, _ ->
                if (url.contains("bad.example")) {
                    402 to """{"error":{"message":"Insufficient credits"}}"""
                } else {
                    200 to """{"id":"vid7","status":"queued"}"""
                }
            }
            val bad =
                MediaProvider(
                    id = "bad",
                    displayName = "BadProv",
                    baseUrl = "https://bad.example/api/v1",
                    api = "openai-chat-completions",
                    models = listOf("veo-3.1-fast"),
                    key = "bad-key",
                )
            val good =
                MediaProvider(
                    id = "good",
                    displayName = "GoodProv",
                    baseUrl = "https://vid.example/v1",
                    api = "openai-responses",
                    models = listOf("sora-2"),
                    key = "good-key",
                )
            val submit = submitTool(listOf(bad, good), http, MediaVideoJobs(), MediaProviderHealth())
            val first = submit.execute(submitArgs(prompt = "waves"), ctx)
            assertEquals(Effect.CHANGED, first.effect)
            assertTrue(first.text, first.text.contains("GoodProv"))
            http.postUrls.clear()
            val second = submit.execute(submitArgs(prompt = "waves again"), ctx)
            assertEquals(Effect.CHANGED, second.effect)
            assertTrue(http.postUrls.toString(), http.postUrls.none { it.contains("bad.example") })
            assertTrue(http.postUrls.toString(), http.postUrls.first().contains("vid.example"))
        }

    @Test
    fun summarizeShowsPromptProviderAndModel() {
        val tool = submitTool(listOf(openRouter), FakeHttp(), MediaVideoJobs())
        val summary =
            tool.summarize(
                buildJsonObject {
                    put("prompt", "a red panda climbing a tree")
                    put("provider", "openrouter")
                    put("model", "google/veo-3.1-fast")
                },
            )
        assertTrue(summary, summary.contains("a red panda"))
        assertTrue(summary, summary.contains("Openrouter"))
        assertTrue(summary, summary.contains("google/veo-3.1-fast"))
    }
}
