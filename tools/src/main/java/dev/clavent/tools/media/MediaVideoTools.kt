package dev.clavent.tools.media

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.Verification
import dev.clavent.tools.files.AgentFolder
import dev.clavent.tools.files.FileRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** The two async video APIs in use: OpenRouter's videos endpoint and the Sora-style one. */
enum class VideoApiStyle { OPENROUTER, SORA, END }

/** Field extraction from the providers' submit/status JSON (shapes differ per provider). */
internal object MediaVideoResponse {
    fun jobId(body: String): String? {
        val root = jsonObject(body) ?: return null
        return findString(root, listOf("id", "request_id", "job_id", "prediction_id"))
    }

    fun status(body: String): String? {
        val root = jsonObject(body) ?: return null
        return findString(root, listOf("status", "state"))?.lowercase()
    }

    fun videoUrl(body: String): String? {
        val root = jsonObject(body) ?: return null
        findString(root, listOf("video_url", "output_url", "content_url", "url"))?.let { return it }
        for (nestedKey in listOf("data", "result", "output")) {
            val nested = root[nestedKey] as? JsonObject ?: continue
            findString(nested, listOf("video_url", "output_url", "content_url", "url"))?.let { return it }
        }
        val output = root["output"]
        if (output is JsonPrimitive) return output.contentOrNull
        (output as? JsonArray)?.firstOrNull()?.let { first ->
            (first as? JsonPrimitive)?.contentOrNull?.let { return it }
            ((first as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull?.let { return it }
        }
        return null
    }

    fun errorText(body: String): String? {
        val root = jsonObject(body) ?: return null
        (root["error"] as? JsonObject)?.str("message")?.let { return it }
        (root["error"] as? JsonPrimitive)?.contentOrNull?.let { return it }
        return root.str("detail") ?: root.str("message")
    }

    private fun jsonObject(body: String): JsonObject? {
        val parsed = runCatching { Json.parseToJsonElement(body) as? JsonObject }
        return parsed.getOrNull()
    }

    private fun findString(
        obj: JsonObject,
        keys: List<String>,
    ): String? {
        for (key in keys) {
            obj.str(key)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        val data = obj["data"] as? JsonObject ?: return null
        for (key in keys) {
            data.str(key)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return null
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}

/** In-process registry of submitted video jobs (lost on process death; the provider job is then orphaned). */
class MediaVideoJobs {
    class Job(
        val id: String,
        val provider: MediaProvider,
        val style: VideoApiStyle,
        val providerJobId: String,
        val model: String,
        /** Where to ask when the style is [VideoApiStyle.END]. */
        val end: MediaEnd? = null,
        /** A video the provider sent back at once. */
        val ready: ByteArray? = null,
    ) {
        var lastStatus: String = "running"
        var output: File? = null
        var error: String? = null
    }

    private val jobs = ConcurrentHashMap<String, Job>()

    fun put(
        provider: MediaProvider,
        style: VideoApiStyle,
        providerJobId: String,
        model: String,
        end: MediaEnd? = null,
        ready: ByteArray? = null,
    ): Job {
        val job = Job("vjob-" + UUID.randomUUID().toString().take(8), provider, style, providerJobId, model, end, ready)
        jobs[job.id] = job
        return job
    }

    fun find(id: String): Job? = jobs[id]
}

/**
 * Remote AI video generation, submit half (ADR-0056 P5): starts the provider
 * job and returns its local id immediately; [MediaVideoStatusTool] polls and
 * downloads. SENSITIVE: every submit asks first, and the approval card shows
 * prompt, provider and model.
 */
class MediaGenerateVideoTool(
    private val rulesLazy: Lazy<FileRules>,
    private val providers: () -> List<MediaProvider>,
    private val hasStoragePermission: () -> Boolean,
    private val http: MediaHttp,
    private val jobs: MediaVideoJobs,
    private val health: MediaProviderHealth = MediaProviderHealth(),
    private val gate: MediaImageGate = MediaImageGate.NONE,
    private val ends: MediaEndStore = MediaEndStore.None,
) : SimpleTool(
        "media_generate_video",
        "files",
        Risk.SENSITIVE,
        "Start a remote AI video generation job with a configured model provider (Settings > Model services) and " +
            "return its job id immediately. prompt: what the video should show; optional provider id, model and " +
            "seconds (requested length). Then call media_video_status with the returned job_id to poll progress " +
            "and download the finished MP4 into shared storage. When it says that a provider's address for videos is not " +
            "known, learn it with media_end_save and try again.\nPolicy: always asks.",
        {
            string("prompt", "What the video should show", required = true)
            string("provider", "Provider id from Settings > Model services (default: preferred provider with a key)")
            string("model", "Video model id (default: the user's video pick in Settings, else the provider's first model that makes videos)")
            integer("seconds", "Requested video length in seconds (provider-dependent)")
        },
    ) {
    private val rules get() = rulesLazy.value

    override fun summarize(args: JsonObject): String {
        val prompt = (args["prompt"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val available = runCatching { providers() }.getOrDefault(emptyList())
        val choice =
            resolveMediaImageChoice(
                (args["provider"] as? JsonPrimitive)?.contentOrNull,
                (args["model"] as? JsonPrimitive)?.contentOrNull,
                gate.videoPick(),
                available,
            )
        val providerId = choice.providerId
        val modelArg = choice.model
        val resolved =
            runCatching {
                if (available.isEmpty()) {
                    null
                } else {
                    orderedMediaProviders(available, providerId, MediaProviderHealth.KIND_VIDEO, health).firstOrNull()
                }
            }.getOrNull()
        val providerName = resolved?.displayName ?: providerId ?: "default provider"
        val model = modelArg?.takeIf { it.isNotBlank() } ?: resolved?.defaultModel(MediaProviderHealth.KIND_VIDEO) ?: "default model"
        return "media_generate_video: $model via $providerName — ${prompt.take(160)}"
    }

    override suspend fun run(args: Args): ToolResult {
        if (!hasStoragePermission()) return storageNeeded()
        val prompt = args.reqStr("prompt").trim()
        if (prompt.length > MAX_PROMPT_CHARS) {
            throw ToolArgumentException("prompt is longer than $MAX_PROMPT_CHARS characters")
        }
        val seconds =
            args.int("seconds")?.also {
                if (it !in 1..30) throw ToolArgumentException("seconds must be within 1..30")
            }
        val available = providers()
        if (available.isEmpty()) {
            return ToolResult(
                "FAILED: no model provider is configured; add one in Settings > Model services.",
                Effect.NEEDS_USER,
            )
        }
        val choice =
            resolveMediaImageChoice(args.str("provider"), args.str("model")?.takeIf { it.isNotBlank() }, gate.videoPick(), available)
        val providerId = choice.providerId
        val ordered =
            orderedMediaProviders(available, providerId, MediaProviderHealth.KIND_VIDEO, health)
        if (providerId != null && ordered.first().key.isNullOrBlank()) {
            return ToolResult(
                "FAILED: no API key for ${ordered.first().displayName}; call key_ask with place model.${ordered.first().id}.",
                Effect.NEEDS_USER,
            )
        }
        var job: MediaVideoJobs.Job? = null
        var lastError: String? = null
        for (provider in ordered) {
            val providerKey = provider.key?.takeIf { it.isNotBlank() } ?: continue
            val providerModel = choice.model ?: provider.defaultModel(MediaProviderHealth.KIND_VIDEO) ?: continue
            try {
                val submitted =
                    withContext(Dispatchers.IO) { submit(provider, providerKey, providerModel, prompt, seconds) }
                health.recordSuccess(MediaProviderHealth.KIND_VIDEO, provider.id)
                job = jobs.put(provider, submitted.style, submitted.providerJobId, providerModel, submitted.end, submitted.ready)
                break
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                health.recordFailure(MediaProviderHealth.KIND_VIDEO, provider.id)
                lastError = "${provider.id}: ${e.message}" + learnHint(provider, MediaProviderHealth.KIND_VIDEO, providerModel, ends)
            }
        }
        val started =
            job
                ?: return if (ordered.none { !it.key.isNullOrBlank() }) {
                    ToolResult(
                        "FAILED: no API key for ${ordered.first().displayName}; call key_ask with place model.${ordered.first().id}.",
                        Effect.NEEDS_USER,
                    )
                } else {
                    ToolResult(
                        "FAILED: all providers failed (${lastError ?: "no provider with a key and a model"})",
                        Effect.FAILED,
                    )
                }
        return ToolResult(
            "Started video job ${started.id} on ${started.provider.displayName} with ${started.model} " +
                "(provider job ${started.providerJobId}). " +
                "Call media_video_status with job_id ${started.id} to check progress and download the result.",
            Effect.CHANGED,
        )
    }

    private class Submitted(
        val style: VideoApiStyle,
        val providerJobId: String,
        val end: MediaEnd? = null,
        val ready: ByteArray? = null,
    )

    private fun submit(
        provider: MediaProvider,
        key: String,
        model: String,
        prompt: String,
        seconds: Int?,
    ): Submitted {
        knownEnd(ends, provider, MediaProviderHealth.KIND_VIDEO, model)?.let { end ->
            return when (val reply = MediaEndRun(http).start(end, key, model, prompt, seconds)) {
                is MediaEndReply.Ready -> Submitted(VideoApiStyle.END, "done", end, reply.bytes)
                is MediaEndReply.Working -> Submitted(VideoApiStyle.END, reply.jobId, end)
            }
        }
        val base = provider.baseUrl.trimEnd('/')
        val preferred =
            if (base.contains("openrouter", ignoreCase = true)) VideoApiStyle.OPENROUTER else VideoApiStyle.SORA
        val styles = listOf(VideoApiStyle.OPENROUTER, VideoApiStyle.SORA).sortedBy { it != preferred }
        var lastError: Exception? = null
        for (style in styles) {
            try {
                val (url, body) =
                    when (style) {
                        VideoApiStyle.OPENROUTER ->
                            "$base/videos/generations" to
                                buildJsonObject {
                                    put("model", model)
                                    put("prompt", prompt)
                                    if (seconds != null) put("duration", seconds)
                                }.toString()
                        else ->
                            "$base/videos" to
                                buildJsonObject {
                                    put("model", model)
                                    put("prompt", prompt)
                                    if (seconds != null) put("seconds", seconds.toString())
                                    put("size", "1280x720")
                                }.toString()
                    }
                val (code, text) = http.postJson(url, key, body)
                if (code !in 200..299) {
                    throw IllegalStateException("video request failed: HTTP $code: ${text.take(300)}")
                }
                val providerJobId =
                    MediaVideoResponse.jobId(text)
                        ?: throw IllegalStateException("provider response contained no job id: ${text.take(200)}")
                return Submitted(style, providerJobId)
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("video submission failed")
    }

    private companion object {
        const val MAX_PROMPT_CHARS = 2000
    }
}

/**
 * Polls a job from [MediaGenerateVideoTool]; on completion downloads the MP4
 * into Download/Clavent (the already-approved side effect of the submit call,
 * so this tool itself stays READ).
 */
class MediaVideoStatusTool(
    private val rulesLazy: Lazy<FileRules>,
    private val jobs: MediaVideoJobs,
    private val hasStoragePermission: () -> Boolean,
    private val http: MediaHttp,
    private val pollIntervalMs: Long = 3_000,
    private val pollBudgetMs: Long = 20_000,
    private val ends: MediaEndStore = MediaEndStore.None,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : SimpleTool(
        "media_video_status",
        "files",
        Risk.READ,
        "Check a media_generate_video job: poll its provider; when the video is ready, download it into shared " +
            "storage and report the path; when it is still generating, report its status so the caller can ask " +
            "again later.\nPolicy: read runs directly.",
        {
            string("job_id", "The job id returned by media_generate_video", required = true)
        },
    ) {
    private val rules get() = rulesLazy.value

    override suspend fun run(args: Args): ToolResult {
        if (!hasStoragePermission()) return storageNeeded()
        val jobId = args.reqStr("job_id")
        val job =
            jobs.find(jobId)
                ?: return ToolResult(
                    "FAILED: unknown job_id $jobId (jobs live in this app process; submit again after a restart).",
                    Effect.FAILED,
                )
        job.output?.let { file ->
            if (file.isFile) {
                return ToolResult(
                    "Video ready: ${shownPath(rules, file)} (${file.length()} bytes, mp4) — job $jobId.",
                    Effect.CHANGED,
                    verification = Verification.VERIFIED,
                )
            }
        }
        job.error?.let { error ->
            return ToolResult("FAILED: video job $jobId failed: $error", Effect.FAILED)
        }
        val bytes =
            try {
                withContext(Dispatchers.IO) { pollAndDownload(job) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return ToolResult("FAILED: ${e.javaClass.simpleName}: ${e.message}", Effect.FAILED)
            }
        job.error?.let { error ->
            return ToolResult("FAILED: video job $jobId failed: $error", Effect.FAILED)
        }
        if (bytes == null) {
            return ToolResult("Video job $jobId is still ${job.lastStatus} on ${job.provider.displayName}.", Effect.NO_CHANGE)
        }
        val output = File(rules.root, "${AgentFolder.PATH}/video-${jobId.removePrefix("vjob-")}.mp4")
        withContext(Dispatchers.IO) {
            output.parentFile?.mkdirs()
            output.writeBytes(bytes)
        }
        job.output = output
        return ToolResult(
            "Wrote ${shownPath(rules, output)} (${bytes.size} bytes, mp4, ${job.model} via ${job.provider.displayName}).",
            Effect.CHANGED,
            verification = Verification.VERIFIED,
        )
    }

    /** Polls until the provider finishes or the budget runs out; null while still generating. */
    private fun pollAndDownload(job: MediaVideoJobs.Job): ByteArray? {
        val base = job.provider.baseUrl.trimEnd('/')
        val key = job.provider.key.orEmpty()
        job.end?.let { return job.ready ?: askEnd(job, it, key) }
        val statusUrl =
            when (job.style) {
                VideoApiStyle.OPENROUTER -> "$base/videos/generations/${job.providerJobId}"
                else -> "$base/videos/${job.providerJobId}"
            }
        val deadline = System.currentTimeMillis() + pollBudgetMs
        while (true) {
            val (code, body) = http.getJson(statusUrl, key)
            if (code !in 200..299) {
                throw IllegalStateException("video status request failed: HTTP $code: ${body.take(300)}")
            }
            val status = MediaVideoResponse.status(body) ?: "running"
            job.lastStatus = status
            when (status) {
                in COMPLETED_STATUSES -> {
                    val url = MediaVideoResponse.videoUrl(body)
                    return when {
                        url != null -> http.getBytes(url, null)
                        job.style == VideoApiStyle.SORA -> http.getBytes("$base/videos/${job.providerJobId}/content", key)
                        else -> throw IllegalStateException("video completed but the response contained no download URL")
                    }
                }
                in FAILED_STATUSES -> {
                    job.error = MediaVideoResponse.errorText(body) ?: "provider reported failure (status $status)"
                    return null
                }
                else -> {
                    if (System.currentTimeMillis() >= deadline) return null
                    Thread.sleep(pollIntervalMs.coerceAtLeast(1))
                }
            }
        }
    }

    private fun askEnd(
        job: MediaVideoJobs.Job,
        end: MediaEnd,
        key: String,
    ): ByteArray? {
        val deadline = System.currentTimeMillis() + pollBudgetMs
        while (true) {
            val reply =
                try {
                    MediaEndRun(http).ask(end, key, job.providerJobId)
                } catch (e: MediaEndFailed) {
                    job.error = e.message
                    return null
                }
            when (reply) {
                is MediaEndReply.Ready -> {
                    // A saved address has now shown that it works; one the app ships needs no note.
                    if (end in ends.all()) ends.save(end.copy(provenAt = nowMs()))
                    return reply.bytes
                }
                is MediaEndReply.Working -> job.lastStatus = reply.state
            }
            if (System.currentTimeMillis() >= deadline) return null
            Thread.sleep(pollIntervalMs.coerceAtLeast(1))
        }
    }

    private companion object {
        val COMPLETED_STATUSES = setOf("completed", "succeeded", "success", "done", "finished")
        val FAILED_STATUSES = setOf("failed", "error", "cancelled", "canceled")
    }
}
