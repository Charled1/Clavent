package dev.clavent.tools.media

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.Verification
import dev.clavent.mcp.untrusted
import dev.clavent.tools.files.AgentFolder
import dev.clavent.tools.files.FileRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.util.UUID

private const val GROUP = "files"
private val KINDS = listOf(MediaProviderHealth.KIND_IMAGE, MediaProviderHealth.KIND_VIDEO)

/** Which providers can make pictures and videos, with which models, and whether the address is known. */
class MediaEndListTool(
    private val providers: () -> List<MediaProvider>,
    private val ends: MediaEndStore,
) : SimpleTool(
        "media_end_list",
        GROUP,
        Risk.READ,
        "List, for every model provider in Settings that has a key, the models that make pictures or videos and the address " +
            "used for each: saved (learned with media_end_save, with its test date), built in, or unknown. Never returns keys.\n" +
            "Policy: read runs directly.",
    ) {
    override suspend fun run(args: Args): ToolResult {
        val saved = ends.all()
        val lines =
            providers().filter { !it.key.isNullOrBlank() }.map { provider ->
                val rows =
                    KINDS.flatMap { kind ->
                        val listed = if (kind == MediaProviderHealth.KIND_VIDEO) provider.videoModels else provider.imageModels
                        val learned = saved.filter { it.provider == provider.id && it.kind == kind }.flatMap { it.models }
                        (listed + learned.filterNot { it.endsWith("*") }).distinct().map { model -> "  $kind: $model, ${address(provider, kind, model, saved)}" }
                    }
                "${provider.id} (${provider.displayName}, ${provider.baseUrl})\n" +
                    rows.joinToString("\n").ifEmpty { "  no model known to make pictures or videos" }
            }
        return ToolResult(lines.joinToString("\n").ifEmpty { "No model provider with a key." }, Effect.NO_CHANGE)
    }

    private fun address(
        provider: MediaProvider,
        kind: String,
        model: String,
        saved: List<MediaEnd>,
    ): String {
        val own = saved.firstOrNull { it.serves(provider.id, kind, model) }
        val shipped = MediaEndsKnown.find(provider, kind, model)
        return when {
            own != null -> "saved ${own.url}" + if (own.provenAt == null) " (not proven yet)" else " (worked)"
            shipped != null -> "built in ${shipped.url}"
            else -> "address unknown"
        }
    }
}

/**
 * Learns where a provider makes pictures or videos (ADR-0114). The address is tried with a real prompt before it is
 * kept: a picture has to come back, a video job has to start. The key goes only to the provider's own site.
 */
class MediaEndSaveTool(
    private val rulesLazy: Lazy<FileRules>,
    private val providers: () -> List<MediaProvider>,
    private val hasStoragePermission: () -> Boolean,
    private val http: MediaHttp,
    private val jobs: MediaVideoJobs,
    private val gate: MediaImageGate,
    private val ends: MediaEndStore,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : SimpleTool(
        "media_end_save",
        GROUP,
        Risk.WRITE,
        "Teach the app where a configured model provider makes pictures or videos, after reading that provider's own API page. " +
            "It makes one real picture (or starts one real video) to try the address and keeps it only when that works; the " +
            "picture shows in the chat, so this can also be the picture the user asked for: pass their words as test_prompt. " +
            "The user's saved key is added by the app; never ask for it, never put it in a field. Addresses must be on the " +
            "provider's own site.\nExample: provider nvidia, kind image, models black-forest-labs/flux.1-schnell, url " +
            "https://ai.api.nvidia.com/v1/genai/{model}, body {\"prompt\":\"{prompt}\",\"steps\":4}, result artifacts.0.base64.\n" +
            "Policy: may ask.",
        {
            string("provider", "Provider id from media_end_list or provider_list", required = true)
            string("kind", "What it makes", required = true, enum = KINDS)
            string("models", "Model ids this address serves, separated by commas; one may end with * (flux-*)", required = true)
            string("url", "https address the prompt is POSTed to; may hold {model}", required = true)
            jsonObject("body", "The request body; put \"{prompt}\", \"{model}\" and \"{seconds}\" where those belong", required = true)
            string(
                "result",
                "Dotted path to the file in the reply: base64, a data: URI or an https address. * = first that has it, | = or. " +
                    "E.g. data.0.b64_json|data.0.url",
                required = true,
            )
            string("key_header", "Header the key goes in; default Authorization (as Bearer), else e.g. x-goog-api-key")
            jsonObject("headers", "Other fixed headers the provider needs, e.g. {\"Api-Revision\":\"2026-05-20\"}")
            jsonObject(
                "job",
                "Only when the provider answers with a job: {\"id\": path or \"header:NAME\", \"url\": status address with {id}, " +
                    "\"state\": path of the state word (leave out when HTTP 202 means still working), \"done\": [words], " +
                    "\"failed\": [words], \"file\": address with {id} that returns the file, if the ready reply does not hold it}",
            )
            string("source", "The page you read this on")
            string("test_model", "Model to try; default the first one in models")
            string("test_prompt", "What to make as the test; default a small red kite")
        },
    ) {
    override fun summarize(args: JsonObject): String {
        fun word(key: String) = (args[key] as? JsonPrimitive)?.content.orEmpty()
        return "media_end_save: ${word("provider")} ${word("kind")} ${word("models").take(SHORT)} → ${word("url").take(LONG)}"
    }

    override suspend fun run(args: Args): ToolResult {
        val end = read(args)
        val provider =
            providers().firstOrNull { it.id == end.provider }
                ?: return ToolResult("FAILED: unknown provider ${end.provider}; see media_end_list.", Effect.FAILED)
        val key = provider.key?.takeIf { it.isNotBlank() }
        val model = args.str("test_model")?.trim()?.takeIf { it.isNotEmpty() } ?: end.models.firstOrNull { !it.endsWith("*") }
        mediaEndProblem(end, provider.baseUrl)?.let { throw ToolArgumentException(it) }
        return when {
            key == null ->
                ToolResult("FAILED: no API key for ${provider.displayName}; call key_ask with place model.${provider.id}.", Effect.NEEDS_USER)
            model == null -> throw ToolArgumentException("test_model is required when models only holds a pattern")
            !end.serves(provider.id, end.kind, model) -> throw ToolArgumentException("models does not cover test_model $model")
            gate.overBudget(provider.id) -> ToolResult("FAILED: ${gate.budgetExceededText()}", Effect.NEEDS_USER)
            !hasStoragePermission() -> storageNeeded()
            else -> tried(end, provider, key, model, args.str("test_prompt")?.trim()?.take(MAX_PROMPT) ?: "a small red kite in a blue sky")
        }
    }

    private suspend fun tried(
        end: MediaEnd,
        provider: MediaProvider,
        key: String,
        model: String,
        prompt: String,
    ): ToolResult {
        val run = MediaEndRun(http)
        val video = end.kind == MediaProviderHealth.KIND_VIDEO
        val reply =
            try {
                withContext(Dispatchers.IO) { if (video) run.start(end, key, model, prompt) else run.make(end, key, model, prompt) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return ToolResult(
                    "FAILED: the address did not work, so nothing was saved. " + untrusted("provider reply", e.message.orEmpty()) +
                        "\nCompare url, body and result with the provider's page and try again; stop after three tries.",
                    Effect.FAILED,
                )
            }
        return when (reply) {
            is MediaEndReply.Working -> {
                ends.save(end)
                val job = jobs.put(provider, VideoApiStyle.END, reply.jobId, model, end)
                ToolResult(
                    "Saved: ${provider.displayName} accepted the video. Job ${job.id} runs; ask media_video_status with it. " +
                        "The address counts as proven once that video is here.",
                    Effect.CHANGED,
                )
            }
            is MediaEndReply.Ready -> kept(end, provider, model, reply)
        }
    }

    private suspend fun kept(
        end: MediaEnd,
        provider: MediaProvider,
        model: String,
        made: MediaEndReply.Ready,
    ): ToolResult {
        val video = end.kind == MediaProviderHealth.KIND_VIDEO
        val mime = if (video) "video/mp4".takeIf { isMp4(made.bytes) } else MediaImageResponse.sniffMime(made.bytes)
        if (mime == null) {
            return ToolResult(
                "FAILED: what came back at \"${end.result}\" is not a ${end.kind} (${made.bytes.size} bytes), so nothing was saved.",
                Effect.FAILED,
            )
        }
        if (!video) gate.record(provider.id, model, made.tokens)
        ends.save(end.copy(provenAt = nowMs()))
        val rules = rulesLazy.value
        val ending = mime.substringAfter('/').replace("jpeg", "jpg")
        val name = if (video) "video" else "generated"
        val file = File(rules.root, "${AgentFolder.PATH}/$name-${UUID.randomUUID().toString().take(ID_CHARS)}.$ending")
        withContext(Dispatchers.IO) {
            file.parentFile?.mkdirs()
            file.writeBytes(made.bytes)
        }
        return ToolResult(
            "Saved: $model works at ${provider.displayName}. Wrote ${shownPath(rules, file)} (${made.bytes.size} bytes, $mime).",
            Effect.CHANGED,
            image = if (video) null else inlineImage(made.bytes, mime),
            verification = Verification.VERIFIED,
        )
    }

    private fun read(args: Args): MediaEnd {
        val job =
            args.jsonObject("job")?.let { raw ->
                runCatching { Json.decodeFromJsonElement(MediaEndJob.serializer(), raw) }
                    .getOrElse { throw ToolArgumentException("job needs id and url, and only the fields named in its description") }
            }
        val headers =
            args.jsonObject("headers").orEmpty().mapValues { (name, value) ->
                (value as? JsonPrimitive)?.content ?: throw ToolArgumentException("headers.$name must be text")
            }
        return MediaEnd(
            provider = args.reqStr("provider").trim(),
            kind = args.reqOneOf("kind", KINDS),
            models = args.reqStr("models").split(',').map(String::trim).filter(String::isNotEmpty).distinct().take(MAX_MODELS),
            url = args.reqStr("url").trim(),
            body = args.jsonObject("body") ?: throw ToolArgumentException("body is required"),
            result = args.reqStr("result").trim(),
            keyHeader = args.str("key_header")?.trim()?.takeIf { it.isNotEmpty() } ?: MediaEnd.BEARER,
            headers = headers,
            job = job,
            source = args.str("source")?.trim().orEmpty().take(LONG),
        )
    }

    private companion object {
        const val MAX_PROMPT = 2_000
        const val MAX_MODELS = 40
        const val SHORT = 80
        const val LONG = 300
        const val ID_CHARS = 8
        const val FTYP_AT = 4

        fun isMp4(bytes: ByteArray): Boolean = bytes.size > FTYP_AT * 2 && String(bytes, FTYP_AT, FTYP_AT, Charsets.US_ASCII) == "ftyp"
    }
}

/** Forgets a learned address; the built-in one, if there is one, is used again. */
class MediaEndRemoveTool(
    private val ends: MediaEndStore,
) : SimpleTool(
        "media_end_remove",
        GROUP,
        Risk.WRITE,
        "Forget an address learned with media_end_save. A built-in address, if there is one, is used again.\nPolicy: may ask.",
        {
            string("provider", "Provider id", required = true)
            string("kind", "image or video", required = true, enum = KINDS)
            string("model", "One of the models it serves", required = true)
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val removed = ends.remove(args.reqStr("provider").trim(), args.reqOneOf("kind", KINDS), args.reqStr("model").trim())
        return if (removed) ToolResult("Forgotten.", Effect.CHANGED) else ToolResult("No saved address for that model.", Effect.NO_CHANGE)
    }
}
