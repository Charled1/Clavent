package dev.clavent.mcp

import dev.clavent.engine.Capability
import dev.clavent.engine.CapabilityCall
import dev.clavent.engine.CapabilityClient
import dev.clavent.engine.CapabilityPick
import dev.clavent.engine.CapabilityResult
import dev.clavent.engine.DshRoute
import dev.clavent.engine.ModelCheckResult
import dev.clavent.engine.ModelDiscovery
import dev.clavent.engine.ProviderSpec
import dev.clavent.engine.RoleTestResult
import dev.clavent.engine.RoleToolTest
import dev.clavent.keepalive.modelsForCapability
import dev.clavent.settings.AppSettings
import dev.clavent.settings.DshProviders
import dev.clavent.settings.ProviderBudget
import dev.clavent.usage.UsageStore
import dev.clavent.voice.WavFiles
import dev.clavent.voice.speechPresets
import dev.clavent.voice.testSpeech
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.LocalDate

private const val GROUP = "system"
private const val PROBE_MS = 400

fun providerTools(
    providers: DshProviders,
    settings: AppSettings,
    usage: UsageStore,
    restartEngine: () -> Unit,
): List<PhoneTool> =
    listOf(
        ProviderListTool(providers, settings, usage),
        ProviderAssignRoleTool(providers, settings, restartEngine),
        ProviderTestTool(providers),
    )

private class ProviderListTool(
    private val providers: DshProviders,
    private val settings: AppSettings,
    private val usage: UsageStore,
) : SimpleTool(
        "provider_list",
        GROUP,
        Risk.READ,
        "List configured model providers: id, display name, whether a key is saved (yes/no), " +
            "model count, and which roles or capabilities use it. Never returns keys or credentials.\n" +
            "Policy: read runs directly.",
    ) {
    override suspend fun run(args: Args): ToolResult {
        val defs = providers.catalog().definitions()
        val main = settings.dshProvider.value
        val light = settings.lightRoute.value
        val vision = settings.visionRoute.value
        val picks = settings.capabilityPicks.value
        val today = LocalDate.now()
        val payload =
            buildJsonObject {
                putJsonArray("providers") {
                    addJsonObject {
                        put("id", DshRoute.DEFAULT.provider)
                        put("name", "DeepSeek (account)")
                        put("has_key", true)
                        put("model_count", 1)
                        putJsonArray("roles") {
                            if (main == DshRoute.DEFAULT.provider) add(JsonPrimitive("main"))
                        }
                        putJsonArray("capabilities") {}
                        putJsonObject("budget") {
                            budgetJson(providers.budget(DshRoute.DEFAULT.provider), usage, DshRoute.DEFAULT.provider, today)
                        }
                    }
                    defs.forEach { spec ->
                        addJsonObject {
                            put("id", spec.id)
                            put("name", spec.displayName)
                            put("has_key", providers.hasKey(spec.id))
                            put("model_count", providers.modelsFor(spec).size)
                            putJsonArray("roles") {
                                if (main == spec.id) add(JsonPrimitive("main"))
                                if (light?.provider == spec.id) add(JsonPrimitive("light"))
                                if (vision?.provider == spec.id) add(JsonPrimitive("vision"))
                            }
                            putJsonArray("capabilities") {
                                Capability.entries.forEach { cap ->
                                    if (picks.pick(cap)?.provider == spec.id) add(JsonPrimitive(cap.name))
                                }
                            }
                            putJsonObject("budget") { budgetJson(providers.budget(spec.id), usage, spec.id, today) }
                        }
                    }
                }
            }
        return ToolResult(payload.toString(), Effect.NO_CHANGE)
    }
}

private fun JsonObjectBuilder.budgetJson(
    budget: ProviderBudget,
    usage: UsageStore,
    providerId: String,
    today: LocalDate,
) {
    val (requests, tokens) = usage.dayProvider(today, providerId)
    put("daily_tokens_limit", budget.dailyTokens)
    put("daily_requests_limit", budget.dailyRequests)
    put("used_tokens_today", tokens)
    put("used_requests_today", requests)
    put("over_budget", budget.over(tokens, requests))
}

private class ProviderAssignRoleTool(
    private val providers: DshProviders,
    private val settings: AppSettings,
    private val restartEngine: () -> Unit,
) : SimpleTool(
        "provider_assign_role",
        GROUP,
        Risk.WRITE,
        "Assign a provider+model to a role (main, light, vision) or a capability " +
            "(speechToText, textToSpeech, embedding, image, video). Validates the provider exists and has a key. " +
            "Never accepts or returns keys.\nPolicy: may ask.",
        {
            string("role", "Target role: main, light, or vision. Provide exactly one of role or capability.")
            string("capability", "Target capability: speechToText, textToSpeech, embedding, image, or video.")
            string("provider", "Provider id from provider_list.", required = true)
            string("model", "Model id to assign.", required = true)
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val role = args.str("role")?.trim()?.lowercase()
        val capability = args.str("capability")?.trim()
        val providerId = args.reqStr("provider").trim()
        val model = args.reqStr("model").trim()
        val err = validateAssignArgs(role, capability, providerId, model)
        return if (err != null) {
            err
        } else {
            val spec = resolveProvider(providers, providerId)!!
            applyAssignment(spec, model, role, capability)
        }
    }

    private fun validateAssignArgs(
        role: String?,
        capability: String?,
        providerId: String,
        model: String,
    ): ToolResult? {
        if (model.isBlank()) throw ToolArgumentException("model must not be blank")
        if ((role == null) == (capability == null)) {
            throw ToolArgumentException("provide exactly one of role or capability")
        }
        val spec = resolveProvider(providers, providerId)
        val known =
            spec?.let {
                when (val wanted = capability?.let(::capabilityNamed)) {
                    null -> providers.modelsFor(it)
                    Capability.TEXT_TO_SPEECH -> providers.capabilityModelsFor(it) + speechPresets(it.baseUrl)
                    else -> providers.modelsForCapability(it, wanted)
                }
            }.orEmpty()
        return when {
            spec == null -> ToolResult("Unknown provider: $providerId", Effect.FAILED)
            spec.requiresKey && !providers.hasKey(spec.id) ->
                ToolResult("Provider has no key: ${spec.id}", Effect.FAILED)
            known.isNotEmpty() && model !in known ->
                ToolResult("Model not known for provider ${spec.id}: $model", Effect.FAILED)
            else -> null
        }
    }

    private fun applyAssignment(
        spec: ProviderSpec,
        model: String,
        role: String?,
        capability: String?,
    ): ToolResult {
        return if (role != null) {
            applyRole(spec, model, role)
        } else {
            applyCapability(spec, model, capability)
        }
    }

    private fun applyRole(
        spec: ProviderSpec,
        model: String,
        role: String,
    ): ToolResult {
        val route = DshRoute(spec.id, model)
        when (role) {
            "main" -> {
                settings.setDshProvider(route.provider)
                settings.setDshModel(route.model)
                settings.setDshEffort("")
                restartEngine()
            }
            "light" -> settings.setLightRoute(route)
            "vision" -> settings.setVisionRoute(route)
            else -> throw ToolArgumentException("role must be main, light, or vision")
        }
        return ToolResult("Assigned ${spec.id}/$model to role $role", Effect.CHANGED)
    }

    private fun applyCapability(
        spec: ProviderSpec,
        model: String,
        capability: String?,
    ): ToolResult {
        val cap =
            capability?.let(::capabilityNamed)
                ?: throw ToolArgumentException("capability must be one of: ${Capability.entries.joinToString { it.name }}")
        settings.setCapabilityPick(cap, CapabilityPick(spec.id, model))
        return ToolResult("Assigned ${spec.id}/$model to capability ${cap.name}", Effect.CHANGED)
    }
}

private fun capabilityNamed(name: String): Capability? = name.replace("_", "").lowercase().let { wanted -> Capability.entries.firstOrNull { it.name.replace("_", "").lowercase() == wanted } }

private class ProviderTestTool(
    private val providers: DshProviders,
) : SimpleTool(
        "provider_test",
        GROUP,
        Risk.READ,
        "Test a configured provider/model reachability (outward network). Runs the existing model probe " +
            "and returns ok or an error kind only. Never returns keys or credentials.\nPolicy: read runs directly.",
        {
            string("provider", "Provider id from provider_list.", required = true)
            string("model", "Model id to test. Defaults to the provider's first model.")
            string(
                "kind",
                "Probe kind: model (default), role_tool, capability_stt, capability_tts, " +
                    "capability_embedding, capability_image.",
            )
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val providerId = args.reqStr("provider").trim()
        val modelArg = args.str("model")?.trim()?.ifBlank { null }
        val kind = args.str("kind")?.trim()?.lowercase() ?: "model"
        val spec = resolveProvider(providers, providerId)
        val result =
            when {
                spec == null -> "error:unknown_provider"
                spec.requiresKey && !providers.hasKey(spec.id) -> "error:no_key"
                else -> probeResult(spec, modelArg, kind)
            }
        val effect = if (result == "ok") Effect.NO_CHANGE else Effect.FAILED
        return ToolResult(result, effect)
    }

    private suspend fun probeResult(
        spec: ProviderSpec,
        modelArg: String?,
        kind: String,
    ): String {
        val model = modelArg ?: providers.modelsFor(spec).firstOrNull() ?: spec.models.firstOrNull()
        return if (model == null) {
            "error:no_model"
        } else {
            runProbe(spec, model, kind, providers.key(spec.id))
        }
    }

    private suspend fun runProbe(
        spec: ProviderSpec,
        model: String,
        kind: String,
        key: String?,
    ): String =
        when (kind) {
            "model" ->
                when (val r = ModelDiscovery().test(spec, model, key)) {
                    is ModelCheckResult.Tested -> "ok"
                    is ModelCheckResult.Fetched -> "ok"
                    is ModelCheckResult.Failed -> "error:${r.kind.name.lowercase()}"
                }
            "role_tool" ->
                when (val r = RoleToolTest.test(spec, model, key)) {
                    is RoleTestResult.Passed -> "ok"
                    is RoleTestResult.Failed -> "error:${r.kind.name.lowercase()}"
                }
            "capability_stt", "capability_tts", "capability_embedding", "capability_image" ->
                probeCapability(kind, spec, model, key)
            else -> throw ToolArgumentException(
                "kind must be model, role_tool, capability_stt, capability_tts, capability_embedding, or capability_image",
            )
        }
}

private suspend fun probeCapability(
    kind: String,
    spec: ProviderSpec,
    model: String,
    key: String?,
): String {
    val call = CapabilityCall(spec, model, key)
    val client = CapabilityClient()
    val outcome =
        runCatching {
            when (kind) {
                "capability_stt" -> client.transcribe(call, WavFiles.silent(WavFiles.RATE, PROBE_MS))
                "capability_tts" -> client.testSpeech(call)
                "capability_image" -> client.probeImage(call)
                else -> client.embed(call, listOf(CapabilityClient.PROBE_TEXT))
            }
        }
    val value = outcome.getOrNull()
    return if (value is CapabilityResult.Ok) "ok" else "error:probe_failed"
}

private fun resolveProvider(
    providers: DshProviders,
    id: String,
): ProviderSpec? {
    if (id == DshRoute.DEFAULT.provider) {
        return ProviderSpec(
            DshRoute.DEFAULT.provider,
            "DeepSeek (account)",
            "https://api.deepseek.com",
            ProviderSpec.API_CHAT,
            listOf(DshRoute.DEFAULT.model),
            false,
        )
    }
    return providers.catalog().definitions().firstOrNull { it.id == id }
}
