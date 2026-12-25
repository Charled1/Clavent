package dev.clavent.tools.media

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolContext
import dev.clavent.tools.files.FileRules
import dev.clavent.usage.UsageStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.util.Base64

/** Host contract of `media_generate_image` (ADR-0056 P4) with a fake transport. */
class MediaGenerateToolTest {
    private lateinit var root: File
    private lateinit var rules: FileRules

    private val pngBytes =
        byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()) + ByteArray(60) { 7 }
    private val pngB64 = Base64.getEncoder().encodeToString(pngBytes)

    private class FakeHttp : MediaHttp {
        val postUrls = mutableListOf<String>()
        val postBodies = mutableListOf<String>()
        var handler: (String, String) -> Pair<Int, String> = { _, _ -> 500 to "boom" }
        var downloadBytes: ByteArray = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 9)

        override fun postJson(
            url: String,
            bearer: String,
            json: String,
        ): Pair<Int, String> {
            postUrls += url
            postBodies += json
            return handler(url, json)
        }

        override fun getBytes(url: String): ByteArray = downloadBytes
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
            models = listOf("google/gemini-nano-banana-3"),
            key = "test-key",
        )

    @Before
    fun setUp() {
        root = Files.createTempDirectory("media-gen-test").toFile()
        rules = FileRules(root)
    }

    private fun tool(
        providers: List<MediaProvider>,
        http: FakeHttp,
        health: MediaProviderHealth = MediaProviderHealth(),
    ) = MediaGenerateImageTool(lazyOf(rules), { providers }, { true }, http, health)

    private fun promptArgs(prompt: String = "a red panda on a branch") =
        buildJsonObject {
            put("prompt", prompt)
        }

    @Test
    fun chatStyleSuccessWritesPngAndReports() =
        runBlocking {
            val http = FakeHttp()
            http.handler = { _, _ ->
                200 to """{"choices":[{"message":{"images":[{"image_url":{"url":"data:image/png;base64,$pngB64"}}]}}]}"""
            }
            val result = tool(listOf(openRouter), http).execute(promptArgs(), ctx)
            assertEquals(Effect.CHANGED, result.effect)
            assertTrue(http.postUrls.single().endsWith("/chat/completions"))
            assertTrue(http.postBodies.single(), http.postBodies.single().contains("modalities"))
            val written = File(root, "Download/Clavent").listFiles().orEmpty().single()
            assertTrue(written.name.endsWith(".png"))
            assertTrue(written.readBytes().contentEquals(pngBytes))
            assertNotNull(result.image)
            assertTrue(result.text, result.text.contains("Openrouter"))
            assertTrue(result.text, result.text.contains("google/gemini-nano-banana-3"))
        }

    @Test
    fun imagesStyleSuccessViaB64Json() =
        runBlocking {
            val http = FakeHttp()
            http.handler = { _, _ -> 200 to """{"data":[{"b64_json":"$pngB64"}]}""" }
            val provider = openRouter.copy(id = "customimg", baseUrl = "https://img.example/v1", api = "openai-images")
            val result = tool(listOf(provider), http).execute(promptArgs("a lighthouse"), ctx)
            assertEquals(Effect.CHANGED, result.effect)
            assertTrue(http.postUrls.single().endsWith("/images/generations"))
        }

    @Test
    fun fallsBackToImagesEndpointWhenChatFails() =
        runBlocking {
            val http = FakeHttp()
            http.handler = { url, _ ->
                if (url.contains("/chat/completions")) {
                    400 to """{"error":{"message":"no image modality"}}"""
                } else {
                    200 to """{"data":[{"b64_json":"$pngB64"}]}"""
                }
            }
            val result = tool(listOf(openRouter), http).execute(promptArgs(), ctx)
            assertEquals(Effect.CHANGED, result.effect)
            assertEquals(2, http.postUrls.size)
        }

    @Test
    fun urlResultIsDownloaded() =
        runBlocking {
            val http = FakeHttp()
            http.handler = { _, _ -> 200 to """{"data":[{"url":"https://cdn.example/x.png"}]}""" }
            val provider = openRouter.copy(id = "customimg", baseUrl = "https://img.example/v1", api = "openai-images")
            val result = tool(listOf(provider), http).execute(promptArgs(), ctx)
            assertEquals(Effect.CHANGED, result.effect)
            val written = File(root, "Download/Clavent").listFiles().orEmpty().single()
            assertTrue(written.readBytes().contentEquals(http.downloadBytes))
        }

    @Test
    fun missingKeyIsAnExplicitNeedsUser() =
        runBlocking {
            val http = FakeHttp()
            val result = tool(listOf(openRouter.copy(key = null)), http).execute(promptArgs(), ctx)
            assertEquals(Effect.NEEDS_USER, result.effect)
            assertTrue(result.text, result.text.contains("no API key"))
            assertTrue(http.postUrls.isEmpty())
        }

    @Test
    fun providerHttpErrorBecomesFailed() =
        runBlocking {
            val http = FakeHttp()
            http.handler = { _, _ -> 500 to "server exploded" }
            val result = tool(listOf(openRouter), http).execute(promptArgs(), ctx)
            assertEquals(Effect.FAILED, result.effect)
            assertTrue(result.text, result.text.contains("HTTP 500"))
        }

    @Test
    fun fallsBackToSecondProviderWhenFirstFails() =
        runBlocking {
            val http = FakeHttp()
            http.handler = { url, _ ->
                if (url.contains("bad.example")) {
                    500 to """{"error":{"message":"bad gateway"}}"""
                } else {
                    200 to """{"data":[{"b64_json":"$pngB64"}]}"""
                }
            }
            val bad =
                MediaProvider(
                    id = "bad",
                    displayName = "BadProv",
                    baseUrl = "https://bad.example/v1",
                    api = "openai-images",
                    models = listOf("img-1"),
                    key = "bad-key",
                )
            val good =
                MediaProvider(
                    id = "good",
                    displayName = "GoodProv",
                    baseUrl = "https://img.example/v1",
                    api = "openai-images",
                    models = listOf("img-2"),
                    key = "good-key",
                )
            val result = tool(listOf(bad, good), http).execute(promptArgs("a lighthouse"), ctx)
            assertEquals(Effect.CHANGED, result.effect)
            assertTrue(result.text, result.text.contains("GoodProv"))
            val written = File(root, "Download/Clavent").listFiles().orEmpty().single()
            assertTrue(written.readBytes().contentEquals(pngBytes))
        }

    private fun badAndGood(): Pair<MediaProvider, MediaProvider> =
        MediaProvider(
            id = "bad",
            displayName = "BadProv",
            baseUrl = "https://bad.example/v1",
            api = "openai-images",
            models = listOf("img-1"),
            key = "bad-key",
        ) to
            MediaProvider(
                id = "good",
                displayName = "GoodProv",
                baseUrl = "https://img.example/v1",
                api = "openai-images",
                models = listOf("img-2"),
                key = "good-key",
            )

    @Test
    fun stickyWinnerIsTriedFirstOnTheNextCall() =
        runBlocking {
            val (bad, good) = badAndGood()
            val http = FakeHttp()
            http.handler = { url, _ ->
                if (url.contains("bad.example")) {
                    500 to """{"error":{"message":"bad gateway"}}"""
                } else {
                    200 to """{"data":[{"b64_json":"$pngB64"}]}"""
                }
            }
            val generate = tool(listOf(bad, good), http, MediaProviderHealth())
            assertEquals(Effect.CHANGED, generate.execute(promptArgs("a lighthouse"), ctx).effect)
            http.postUrls.clear()
            val second = generate.execute(promptArgs("a harbour"), ctx)
            assertEquals(Effect.CHANGED, second.effect)
            assertTrue(second.text, second.text.contains("GoodProv"))
            assertTrue(http.postUrls.toString(), http.postUrls.first().contains("img.example"))
            assertTrue(http.postUrls.toString(), http.postUrls.none { it.contains("bad.example") })
        }

    @Test
    fun coolingDownProviderIsNotTriedBeforeAHealthyOne() =
        runBlocking {
            val (bad, good) = badAndGood()
            val health = MediaProviderHealth()
            health.recordFailure(MediaProviderHealth.KIND_IMAGE, "bad")
            val http = FakeHttp()
            http.handler = { url, _ ->
                if (url.contains("bad.example")) {
                    500 to """{"error":{"message":"bad gateway"}}"""
                } else {
                    200 to """{"data":[{"b64_json":"$pngB64"}]}"""
                }
            }
            val result = tool(listOf(bad, good), http, health).execute(promptArgs("a lighthouse"), ctx)
            assertEquals(Effect.CHANGED, result.effect)
            assertTrue(http.postUrls.toString(), http.postUrls.none { it.contains("bad.example") })
        }

    @Test
    fun summarizeShowsPromptProviderAndModel() {
        val tool = tool(listOf(openRouter), FakeHttp())
        val summary =
            tool.summarize(
                buildJsonObject {
                    put("prompt", "a red panda on a branch")
                    put("provider", "openrouter")
                    put("model", "google/gemini-nano-banana-3")
                },
            )
        assertTrue(summary, summary.contains("a red panda"))
        assertTrue(summary, summary.contains("Openrouter"))
        assertTrue(summary, summary.contains("google/gemini-nano-banana-3"))
    }

    private fun gatedTool(
        providers: List<MediaProvider>,
        http: FakeHttp,
        gate: MediaImageGate,
    ) = MediaGenerateImageTool(lazyOf(rules), { providers }, { true }, http, MediaProviderHealth(), gate)

    private class FakeGate(
        var pickValue: MediaImagePick? = null,
        var overIds: Set<String> = emptySet(),
        var remaining: String? = null,
        var store: UsageStore? = null,
    ) : MediaImageGate {
        val recorded = mutableListOf<Triple<String, String, Long>>()

        override fun pick(): MediaImagePick? = pickValue

        override fun overBudget(providerId: String): Boolean = providerId in overIds

        override fun remainingText(providerId: String): String? = remaining

        override fun record(
            providerId: String,
            model: String,
            tokens: Long,
        ) {
            recorded += Triple(providerId, model, tokens)
            store?.add(
                UsageStore.Entry(
                    System.currentTimeMillis(),
                    "media_image",
                    model,
                    null,
                    tokens,
                    providerId,
                ),
            )
        }
    }

    private val pickProv =
        MediaProvider(
            id = "pickprov",
            displayName = "PickProv",
            baseUrl = "https://pick.example/v1",
            api = "openai-images",
            models = listOf("img-pick", "img-second"),
            key = "pick-key",
        )
    private val otherProv =
        MediaProvider(
            id = "otherprov",
            displayName = "OtherProv",
            baseUrl = "https://other.example/v1",
            api = "openai-images",
            models = listOf("img-other"),
            key = "other-key",
        )

    private val b64Body = """{"data":[{"b64_json":"$pngB64"}]}"""

    private fun b64Handler(): (String, String) -> Pair<Int, String> = { _, _ -> 200 to b64Body }

    @Test
    fun pickIsUsedByDefaultWhenNoProviderOrModelArg() =
        runBlocking {
            val http = FakeHttp()
            http.handler = b64Handler()
            val gate = FakeGate(pickValue = MediaImagePick("pickprov", "img-pick"))
            val result = gatedTool(listOf(otherProv, pickProv), http, gate).execute(promptArgs("a lighthouse"), ctx)
            assertEquals(Effect.CHANGED, result.effect)
            assertTrue(result.text, result.text.contains("PickProv"))
            assertTrue(result.text, result.text.contains("img-pick"))
            assertTrue(http.postBodies.single(), http.postBodies.single().contains("img-pick"))
            assertTrue(http.postUrls.toString(), http.postUrls.none { it.contains("other.example") })
        }

    @Test
    fun explicitProviderAndModelWinOverThePick() =
        runBlocking {
            val http = FakeHttp()
            http.handler = b64Handler()
            val gate = FakeGate(pickValue = MediaImagePick("pickprov", "img-pick"))
            val args =
                buildJsonObject {
                    put("prompt", "a lighthouse")
                    put("provider", "otherprov")
                    put("model", "img-other")
                }
            val result = gatedTool(listOf(pickProv, otherProv), http, gate).execute(args, ctx)
            assertEquals(Effect.CHANGED, result.effect)
            assertTrue(result.text, result.text.contains("OtherProv"))
            assertTrue(http.postBodies.single(), http.postBodies.single().contains("img-other"))
            assertTrue(http.postUrls.toString(), http.postUrls.none { it.contains("pick.example") })
        }

    @Test
    fun explicitModelWinsOverThePickModelOnThePickedProvider() =
        runBlocking {
            val http = FakeHttp()
            http.handler = b64Handler()
            val gate = FakeGate(pickValue = MediaImagePick("pickprov", "img-pick"))
            val args =
                buildJsonObject {
                    put("prompt", "a lighthouse")
                    put("model", "img-explicit")
                }
            val result = gatedTool(listOf(otherProv, pickProv), http, gate).execute(args, ctx)
            assertEquals(Effect.CHANGED, result.effect)
            assertTrue(http.postBodies.single(), http.postBodies.single().contains("img-explicit"))
            assertTrue(http.postUrls.single(), http.postUrls.single().contains("pick.example"))
        }

    @Test
    fun explicitKeylessProviderDoesNotFallBackToThePick() =
        runBlocking {
            val http = FakeHttp()
            http.handler = b64Handler()
            val gate = FakeGate(pickValue = MediaImagePick("pickprov", "img-pick"))
            val args =
                buildJsonObject {
                    put("prompt", "a lighthouse")
                    put("provider", "otherprov")
                }
            val result = gatedTool(listOf(pickProv, otherProv.copy(key = null)), http, gate).execute(args, ctx)
            assertEquals(Effect.NEEDS_USER, result.effect)
            assertTrue(result.text, result.text.contains("no API key"))
            assertTrue(http.postUrls.isEmpty())
        }

    @Test
    fun keylessPickFallsBackToTheDefaultProviderOrder() =
        runBlocking {
            val http = FakeHttp()
            http.handler = b64Handler()
            val gate = FakeGate(pickValue = MediaImagePick("pickprov", "img-pick"))
            val keylessPickTool = gatedTool(listOf(pickProv.copy(key = null), otherProv), http, gate)
            val result = keylessPickTool.execute(promptArgs("a lighthouse"), ctx)
            assertEquals(Effect.CHANGED, result.effect)
            assertTrue(result.text, result.text.contains("OtherProv"))
        }

    @Test
    fun failingPickDoesNotSilentlyUseAnotherProvider() =
        runBlocking {
            val http = FakeHttp()
            http.handler = { url, _ ->
                if (url.contains("pick.example")) 500 to "boom" else 200 to """{"data":[{"b64_json":"$pngB64"}]}"""
            }
            val gate = FakeGate(pickValue = MediaImagePick("pickprov", "img-pick"))
            val result = gatedTool(listOf(otherProv, pickProv), http, gate).execute(promptArgs("a lighthouse"), ctx)
            assertEquals(Effect.FAILED, result.effect)
            assertTrue(http.postUrls.toString(), http.postUrls.none { it.contains("other.example") })
        }

    @Test
    fun overBudgetProviderIsRefusedBeforeAnyHttpCall() =
        runBlocking {
            val http = FakeHttp()
            http.handler = b64Handler()
            val gate = FakeGate(pickValue = MediaImagePick("pickprov", "img-pick"), overIds = setOf("pickprov"))
            val result = gatedTool(listOf(pickProv), http, gate).execute(promptArgs("a lighthouse"), ctx)
            assertEquals(Effect.NEEDS_USER, result.effect)
            assertTrue(result.text, result.text.contains("daily budget"))
            assertTrue(http.postUrls.isEmpty())
            assertTrue(gate.recorded.isEmpty())
        }

    @Test
    fun overBudgetDefaultProviderIsSkippedForTheNextOne() =
        runBlocking {
            val http = FakeHttp()
            http.handler = b64Handler()
            val gate = FakeGate(overIds = setOf("pickprov"))
            val result = gatedTool(listOf(pickProv, otherProv), http, gate).execute(promptArgs("a lighthouse"), ctx)
            assertEquals(Effect.CHANGED, result.effect)
            assertTrue(result.text, result.text.contains("OtherProv"))
            assertTrue(http.postUrls.toString(), http.postUrls.none { it.contains("pick.example") })
        }

    @Test
    fun usageIsRecordedAfterSuccessWithTheResponseTokens() =
        runBlocking {
            val dir = Files.createTempDirectory("media-gen-usage").toFile()
            val store = UsageStore(File(dir, "u.json"))
            val http = FakeHttp()
            http.handler = { _, _ -> 200 to """{"data":[{"b64_json":"$pngB64"}],"usage":{"total_tokens":42}}""" }
            val gate = FakeGate(pickValue = MediaImagePick("pickprov", "img-pick"), store = store)
            val result = gatedTool(listOf(pickProv), http, gate).execute(promptArgs("a lighthouse"), ctx)
            assertEquals(Effect.CHANGED, result.effect)
            assertEquals(listOf(Triple("pickprov", "img-pick", 42L)), gate.recorded)
            val (requests, tokens) = store.dayProvider(LocalDate.now(), "pickprov")
            assertEquals(1, requests)
            assertEquals(42L, tokens)
        }

    @Test
    fun usageCountsOneRequestWithZeroTokensWhenTheApiReturnsNone() =
        runBlocking {
            val http = FakeHttp()
            http.handler = b64Handler()
            val gate = FakeGate(pickValue = MediaImagePick("pickprov", "img-pick"))
            val result = gatedTool(listOf(pickProv), http, gate).execute(promptArgs("a lighthouse"), ctx)
            assertEquals(Effect.CHANGED, result.effect)
            assertEquals(listOf(Triple("pickprov", "img-pick", 0L)), gate.recorded)
        }

    @Test
    fun usageIsNotRecordedAfterFailure() =
        runBlocking {
            val http = FakeHttp()
            http.handler = { _, _ -> 500 to "server exploded" }
            val gate = FakeGate(pickValue = MediaImagePick("pickprov", "img-pick"))
            val result = gatedTool(listOf(pickProv), http, gate).execute(promptArgs("a lighthouse"), ctx)
            assertEquals(Effect.FAILED, result.effect)
            assertTrue(gate.recorded.isEmpty())
        }

    @Test
    fun summarizeShowsThePickAndTheRemainingDailyBudget() {
        val gate =
            FakeGate(
                pickValue = MediaImagePick("pickprov", "img-pick"),
                remaining = "Daily budget left: 3 requests",
            )
        val tool = gatedTool(listOf(otherProv, pickProv), FakeHttp(), gate)
        val summary = tool.summarize(promptArgs("a red panda on a branch"))
        assertTrue(summary, summary.contains("img-pick"))
        assertTrue(summary, summary.contains("PickProv"))
        assertTrue(summary, summary.contains("Daily budget left: 3 requests"))
    }
}
