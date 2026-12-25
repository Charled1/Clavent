package dev.clavent.mcp

import dev.clavent.engine.Capability
import dev.clavent.engine.CapabilityPick
import dev.clavent.engine.DshRoute
import dev.clavent.engine.ProviderCatalog
import dev.clavent.engine.ProviderSpec
import dev.clavent.engine.nextBackup
import dev.clavent.policy.Approvals
import dev.clavent.policy.Decision
import dev.clavent.policy.DeviceGuard
import dev.clavent.policy.PolicyEngine
import dev.clavent.settings.AppSettings
import dev.clavent.settings.DshProviders
import dev.clavent.settings.ProviderBudget
import dev.clavent.settings.ProviderSecrets
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.usage.UsageStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class ProviderToolsTest {
    private val secret = "sk-SECRET-1234567890-abcdef"

    private class FakeSecrets(
        val stored: MutableMap<String, String> = mutableMapOf(),
    ) : ProviderSecrets {
        override fun get(name: String): String? = stored[name]

        override fun put(
            name: String,
            value: String?,
        ) {
            if (value.isNullOrBlank()) stored.remove(name) else stored[name] = value
        }

        override fun has(name: String): Boolean = stored.containsKey(name)
    }

    private fun providers(secrets: FakeSecrets = FakeSecrets()): DshProviders {
        return DshProviders(RuntimeEnvironment.getApplication(), secrets)
    }

    private fun settings(): AppSettings = AppSettings(RuntimeEnvironment.getApplication())

    private fun usage(name: String): UsageStore {
        val dir = Files.createTempDirectory("prov-tools").toFile()
        return UsageStore(File(dir, name))
    }

    private fun tools(
        providers: DshProviders = providers(),
        settings: AppSettings = settings(),
        usage: UsageStore = usage("u.json"),
        restart: () -> Unit = {},
    ): List<PhoneTool> = providerTools(providers, settings, usage, restart)

    private fun tool(
        list: List<PhoneTool>,
        name: String,
    ): PhoneTool = list.first { it.name == name }

    private fun call(
        t: PhoneTool,
        args: JsonObject = buildJsonObject {},
    ): ToolResult =
        runBlocking {
            t.execute(
                args,
                object : ToolContext {
                    override suspend fun requestApproval(
                        title: String,
                        detail: String,
                    ): Boolean = true
                },
            )
        }

    private fun assertNoSecretLeak(text: String) {
        assertFalse(text.contains(secret))
        for (i in 0..secret.length - 6) {
            val part = secret.substring(i, i + 6)
            assertFalse("leaked substring: $part", text.contains(part))
        }
    }

    private fun openAiSpec(models: List<String> = listOf("gpt-4o")): ProviderSpec = ProviderSpec("openai", "OpenAI", "https://api.openai.com/v1", ProviderSpec.API_CHAT, models, true)

    @Test
    fun provider_list_never_leaks_key_and_shows_has_key() {
        val p = providers(FakeSecrets(mutableMapOf(ProviderCatalog.keyName("openai") to secret)))
        p.upsert(openAiSpec())
        val out = call(tool(tools(providers = p), "provider_list"))
        assertEquals(Effect.NO_CHANGE, out.effect)
        assertNoSecretLeak(out.text)
        assertTrue(out.text.contains("\"id\":\"openai\""))
        assertTrue(out.text.contains("\"has_key\":true"))
        assertFalse(out.text.contains("base_url"))
        assertFalse(out.text.contains("https://"))
    }

    @Test
    fun provider_assign_role_validates_and_sets() {
        val p = providers(FakeSecrets(mutableMapOf(ProviderCatalog.keyName("openai") to secret)))
        p.upsert(openAiSpec(listOf("gpt-4o", "gpt-4o-mini")))
        val s = settings()
        var restarted = false
        val list = tools(providers = p, settings = s) { restarted = true }
        val out =
            call(
                tool(list, "provider_assign_role"),
                buildJsonObject {
                    put("role", "light")
                    put("provider", "openai")
                    put("model", "gpt-4o-mini")
                },
            )
        assertEquals(Effect.CHANGED, out.effect)
        assertEquals("openai", s.lightRoute.value?.provider)
        assertEquals("gpt-4o-mini", s.lightRoute.value?.model)
        assertFalse(restarted)
        assertNoSecretLeak(out.text)
    }

    @Test
    fun provider_assign_role_rejects_unknown_and_missing_key() {
        val p = providers(FakeSecrets())
        p.upsert(openAiSpec())
        val s = settings()
        val list = tools(providers = p, settings = s)
        val unknown =
            call(
                tool(list, "provider_assign_role"),
                buildJsonObject {
                    put("role", "main")
                    put("provider", "nope")
                    put("model", "m")
                },
            )
        assertEquals(Effect.FAILED, unknown.effect)
        val noKey =
            call(
                tool(list, "provider_assign_role"),
                buildJsonObject {
                    put("role", "main")
                    put("provider", "openai")
                    put("model", "gpt-4o")
                },
            )
        assertEquals(Effect.FAILED, noKey.effect)
        assertTrue(noKey.text.contains("no key"))
    }

    @Test
    fun provider_test_returns_error_kind_only_and_no_secret() {
        val p = providers(FakeSecrets(mutableMapOf(ProviderCatalog.keyName("openai") to secret)))
        val spec =
            ProviderSpec("openai", "OpenAI", "http://127.0.0.1:1", ProviderSpec.API_CHAT, listOf("gpt-4o"), true)
        p.upsert(spec)
        val out =
            call(
                tool(tools(providers = p), "provider_test"),
                buildJsonObject {
                    put("provider", "openai")
                    put("model", "gpt-4o")
                },
            )
        assertEquals(Effect.FAILED, out.effect)
        assertTrue(out.text.startsWith("error:"))
        assertNoSecretLeak(out.text)
    }

    @Test
    fun policy_risk_and_effect_for_provider_tools() {
        val list = tools()
        val byName = list.associateBy { it.name }
        assertEquals(Risk.READ, byName.getValue("provider_list").risk)
        assertEquals(Risk.WRITE, byName.getValue("provider_assign_role").risk)
        assertEquals(Risk.READ, byName.getValue("provider_test").risk)

        val engine =
            PolicyEngine(
                object : DeviceGuard {
                    override fun isLocked(): Boolean = false

                    override fun foregroundApp(): Pair<String?, String?> = null to null
                },
                object : Approvals {
                    override suspend fun request(
                        tool: String,
                        title: String,
                        detail: String,
                    ): Boolean = false
                },
            )
        val denied = runBlocking { engine.check(byName.getValue("provider_assign_role"), buildJsonObject {}) }
        assertTrue(denied is Decision.NeedsUser)
        val allowed = runBlocking { engine.check(byName.getValue("provider_list"), buildJsonObject {}) }
        assertTrue(allowed is Decision.Allow)
    }

    @Test
    fun budget_accounting_and_day_rollover() {
        val store = UsageStore(File(Files.createTempDirectory("prov-budget").toFile(), "u.json"))
        val now = System.currentTimeMillis()
        val yesterday = now - 26L * 60 * 60 * 1000
        store.add(UsageStore.Entry(yesterday, "dsh", "m1", null, 900, "p1"))
        store.add(UsageStore.Entry(now, "dsh", "m1", null, 100, "p1"))
        store.add(UsageStore.Entry(now, "dsh", "m1", null, 50, "p1"))
        val (reqToday, tokToday) = store.dayProvider(LocalDate.now(), "p1")
        assertEquals(2, reqToday)
        assertEquals(150L, tokToday)
        val yesterdayDate =
            Instant.ofEpochMilli(yesterday)
                .atZone(ZoneId.systemDefault()).toLocalDate()
        val (reqY, tokY) = store.dayProvider(yesterdayDate, "p1")
        assertEquals(1, reqY)
        assertEquals(900L, tokY)
        val budget = ProviderBudget(dailyTokens = 100L)
        assertTrue(budget.over(tokToday, reqToday))
        val under = ProviderBudget(dailyTokens = 200L)
        assertFalse(under.over(tokToday, reqToday))
    }

    @Test
    fun over_budget_provider_is_skipped_by_backup_chain() {
        val primary = DshRoute("p1", "m1")
        val backup = DshRoute("p2", "m2")
        val over = ProviderBudget(dailyTokens = 100L)
        val usage = UsageStore(File(Files.createTempDirectory("prov-failover").toFile(), "u.json"))
        usage.add(UsageStore.Entry(System.currentTimeMillis(), "dsh", "m1", null, 120L, "p1"))
        val (req, tok) = usage.dayProvider(LocalDate.now(), "p1")
        val usable = { r: DshRoute -> !over.over(tok, req) || r.provider != "p1" }
        val picked = nextBackup(primary, listOf(primary, backup), emptySet(), usable)
        assertEquals(backup, picked)
    }

    @Test
    fun provider_list_and_assign_include_the_image_capability() {
        val p = providers(FakeSecrets(mutableMapOf(ProviderCatalog.keyName("openai") to secret)))
        p.upsert(openAiSpec(listOf("gpt-4o", "gpt-image-1")))
        val s = settings()
        val list = tools(providers = p, settings = s)
        val assigned =
            call(
                tool(list, "provider_assign_role"),
                buildJsonObject {
                    put("capability", "image")
                    put("provider", "openai")
                    put("model", "gpt-image-1")
                },
            )
        assertEquals(Effect.CHANGED, assigned.effect)
        assertEquals(CapabilityPick("openai", "gpt-image-1"), s.capabilityPicks.value.pick(Capability.IMAGE))
        val out = call(tool(list, "provider_list"))
        assertEquals(Effect.NO_CHANGE, out.effect)
        assertTrue(out.text, out.text.contains("\"IMAGE\""))
        assertNoSecretLeak(out.text)
    }

    @Test
    fun provider_test_image_probe_lists_models_and_generates_nothing() {
        val requests = CopyOnWriteArrayList<String>()
        val listener = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val serverThread = serveModelsOnce(listener, requests)
        try {
            val p = providers(FakeSecrets(mutableMapOf(ProviderCatalog.keyName("openai") to secret)))
            val spec =
                ProviderSpec(
                    "openai",
                    "OpenAI",
                    "http://127.0.0.1:${listener.localPort}/v1",
                    ProviderSpec.API_CHAT,
                    listOf("gpt-image-1"),
                    true,
                )
            p.upsert(spec)
            val out =
                call(
                    tool(tools(providers = p), "provider_test"),
                    buildJsonObject {
                        put("provider", "openai")
                        put("model", "gpt-image-1")
                        put("kind", "capability_image")
                    },
                )
            assertEquals(Effect.NO_CHANGE, out.effect)
            assertEquals("ok", out.text)
            assertEquals(listOf("GET /v1/models"), requests.toList())
            assertNoSecretLeak(out.text)
        } finally {
            listener.close()
            serverThread.join()
        }
    }

    /** Serves one models-list answer on [listener] and records the request line, on a daemon thread. */
    private fun serveModelsOnce(
        listener: ServerSocket,
        requests: CopyOnWriteArrayList<String>,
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
                                "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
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
}
