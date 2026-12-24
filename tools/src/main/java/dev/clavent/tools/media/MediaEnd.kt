package dev.clavent.tools.media

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URI

/**
 * How one provider makes a picture or a video with some of its models (ADR-0114): where to send the prompt,
 * what to send and where the file is in the reply. Providers differ in all three, so this is data the app
 * ships for the ones it knows and the agent writes for the rest after reading the provider's own page.
 *
 * The user's key goes only to the provider's own site ([mediaEndProblem]); the body can never carry it.
 */
@Serializable
data class MediaEnd(
    val provider: String,
    /** "image" or "video". */
    val kind: String,
    /** Exact model ids, or a prefix that ends with "*". */
    val models: List<String>,
    /** Where the prompt goes; may hold {model}. */
    val url: String,
    /** The request; "{prompt}", "{model}" and "{seconds}" are filled in, wherever they stand. */
    val body: JsonObject,
    /**
     * Where the file is in the reply: a dotted path to base64, a data: URI or an https address. "*" is "the first
     * that has it", "|" is "or": data.0.b64_json|data.0.url.
     */
    val result: String,
    /** The header the key goes in: "Authorization" (as Bearer) or the provider's own, such as "x-goog-api-key". */
    val keyHeader: String = BEARER,
    /** Fixed headers the provider asks for, such as an API revision. */
    val headers: Map<String, String> = emptyMap(),
    val job: MediaEndJob? = null,
    /** The page this was read from. */
    val source: String = "",
    /** When a real picture or video last came out of it. */
    val provenAt: Long? = null,
) {
    fun serves(
        providerId: String,
        kind: String,
        model: String,
    ): Boolean = provider == providerId && this.kind == kind && models.any { matches(it, model) }

    companion object {
        const val BEARER = "Authorization"

        internal fun matches(
            pattern: String,
            model: String,
        ): Boolean = if (pattern.endsWith("*")) model.startsWith(pattern.dropLast(1), ignoreCase = true) else pattern.equals(model, ignoreCase = true)
    }
}

/** A provider that answers with a job to ask about instead of the file. */
@Serializable
data class MediaEndJob(
    /** Where the job's id is in the first reply: a dotted path, or "header:NAME". */
    val id: String,
    /** What to ask; holds {id}. */
    val url: String,
    /** Dotted path of the state word; without it HTTP 202 means "still working" and 200 means "ready". */
    val state: String? = null,
    val done: List<String> = listOf("completed", "succeeded", "success", "done", "finished"),
    val failed: List<String> = listOf("failed", "error", "cancelled", "canceled", "expired"),
    /** Asked with the key for the file itself when the ready reply does not hold it; holds {id}. */
    val file: String? = null,
)

/** Saved ends, newest first. The app keeps them in its preferences. */
interface MediaEndStore {
    fun all(): List<MediaEnd>

    fun save(end: MediaEnd)

    /** True when there was one to remove. */
    fun remove(
        provider: String,
        kind: String,
        model: String,
    ): Boolean

    object None : MediaEndStore {
        override fun all(): List<MediaEnd> = emptyList()

        override fun save(end: MediaEnd) = Unit

        override fun remove(
            provider: String,
            kind: String,
            model: String,
        ): Boolean = false
    }
}

/** The one app-installed [MediaEndStore], the same holder pattern as [MediaImageGateHolder]. */
object MediaEndStoreHolder {
    @Volatile var store: MediaEndStore = MediaEndStore.None
}

internal val MEDIA_KINDS = setOf(MediaProviderHealth.KIND_IMAGE, MediaProviderHealth.KIND_VIDEO)

/** Why [end] cannot be used with a provider at [baseUrl], or null. Read by the agent, so it says what to change. */
fun mediaEndProblem(
    end: MediaEnd,
    baseUrl: String,
): String? {
    fun foreign(
        name: String,
        url: String,
    ): String? =
        when {
            !url.startsWith("https://") -> "$name must start with https://"
            !sameSite(url.replace(Regex("[{}]"), ""), baseUrl) ->
                "$name is on ${hostOf(url) ?: "an unreadable address"}, but this provider's key may only go to its own site " +
                    "(${hostOf(baseUrl)}). Use the provider's own address."
            else -> null
        }
    val text = end.body.toString()
    return when {
        end.kind !in MEDIA_KINDS -> "kind must be image or video"
        end.models.isEmpty() || end.models.any { it.isBlank() || it == "*" } -> "models must name the models this address serves"
        "{prompt}" !in text -> "body must hold \"{prompt}\" where the prompt goes"
        "{model}" !in text && "{model}" !in end.url && end.models.singleOrNull()?.endsWith("*") != false ->
            "neither url nor body holds {model}, so models must be one exact id"
        !HEADER.matches(end.keyHeader) -> "key_header must be a header name"
        end.headers.any { (name, value) -> !HEADER.matches(name) || name.lowercase() in OWN_HEADERS || value.any(Char::isISOControl) } ->
            "headers may only hold plain fixed headers; the key goes in through key_header"
        !end.result.split('|').all(PATH::matches) && !(end.result.isBlank() && end.job?.file != null) ->
            "result must be a dotted path such as data.0.b64_json"
        end.job != null && "{id}" !in end.job.url -> "job.url must hold {id}"
        end.job?.file != null && "{id}" !in end.job.file -> "job.file must hold {id}"
        end.job != null && !end.job.id.startsWith(FROM_HEADER) && !PATH.matches(end.job.id) -> "job.id must be a dotted path or header:NAME"
        else ->
            foreign("url", end.url)
                ?: end.job?.let { job -> foreign("job.url", job.url) ?: job.file?.let { foreign("job.file", it) } }
    }
}

internal const val FROM_HEADER = "header:"
private val OWN_HEADERS = setOf("authorization", "host", "content-length", "content-type", "cookie", "transfer-encoding")
private val HEADER = Regex("[A-Za-z][A-Za-z0-9-]{1,40}")
private val PATH = Regex("[A-Za-z0-9_*-]+(\\.[A-Za-z0-9_*-]+){0,11}")

internal fun hostOf(url: String): String? =
    runCatching { URI(url.trim().replace(Regex("[{}]"), "")) }
        .getOrNull()
        ?.takeIf { it.userInfo == null }
        ?.host
        ?.lowercase()
        ?.trimEnd('.')

/** Whether both addresses belong to one owner: the same host, or two hosts under the same registered name. */
fun sameSite(
    a: String,
    b: String,
): Boolean {
    val x = hostOf(a) ?: return false
    val y = hostOf(b) ?: return false
    return x == y || (siteOf(x) != null && siteOf(x) == siteOf(y))
}

private fun siteOf(host: String): String? {
    val labels = host.split('.')
    val address = ':' in host || labels.all { part -> part.all(Char::isDigit) }
    if (address || labels.size < 2) return null
    // Under a country's com, org… the owner's own name is one step further left: firma.com.tr.
    val country = labels.last().length == 2 && labels[labels.size - 2] in SECOND_LEVELS
    val name = labels.takeLast(if (country) 3 else 2).joinToString(".")
    return name.takeIf { it !in SHARED_HOSTS && !(country && labels.size < 3) }
}

/** Names under these belong to different people; there only the very same host counts. */
private val SHARED_HOSTS =
    setOf(
        "googleapis.com", "amazonaws.com", "azure.com", "azurewebsites.net", "windows.net", "cloudfront.net", "run.app", "web.app",
        "firebaseapp.com", "workers.dev", "pages.dev", "vercel.app", "netlify.app", "github.io", "herokuapp.com", "onrender.com",
        "fly.dev", "hf.space", "ngrok.io", "ngrok.app", "ngrok-free.app", "trycloudflare.com", "modal.run", "replit.app", "r2.dev",
        "appspot.com", "railway.app", "deno.dev", "ts.net",
    )
private val SECOND_LEVELS = setOf("com", "co", "net", "org", "gov", "edu", "ac", "gen", "or", "ne", "go")

/** [body] with the words filled in: a value that is only "{seconds}" becomes a number, or goes away when there is none. */
fun filled(
    body: JsonElement,
    prompt: String,
    model: String,
    seconds: Int?,
): JsonElement? =
    when (body) {
        is JsonObject ->
            JsonObject(
                body.entries.mapNotNull { (key, value) -> filled(value, prompt, model, seconds)?.let { key to it } }.toMap(),
            )
        is JsonArray -> JsonArray(body.mapNotNull { filled(it, prompt, model, seconds) })
        is JsonPrimitive ->
            when {
                !body.isString -> body
                body.content == "{seconds}" -> seconds?.let { JsonPrimitive(it) }
                // One pass, so a prompt that holds "{model}" stays as the user wrote it.
                else ->
                    JsonPrimitive(
                        WORDS.replace(body.content) { word ->
                            when (word.value) {
                                "{prompt}" -> prompt
                                "{model}" -> model
                                else -> seconds?.toString().orEmpty()
                            }
                        },
                    )
            }
    }

private val WORDS = Regex("\\{(prompt|model|seconds)\\}")

/** The text at the first of [paths] ("a.b|c.d") that [body] has, or null; "*" tries every child in order. */
fun textAt(
    body: String,
    paths: String,
): String? {
    val root = runCatching { Json.parseToJsonElement(body) }.getOrNull() ?: return null
    return paths.split('|').firstNotNullOfOrNull { textAt(root, it.split('.')) }
}

private fun textAt(
    at: JsonElement,
    path: List<String>,
): String? {
    val step = path.firstOrNull() ?: return (at as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    val rest = path.drop(1)
    return when {
        step == "*" && at is JsonArray -> at.firstNotNullOfOrNull { textAt(it, rest) }
        step == "*" && at is JsonObject -> at.values.firstNotNullOfOrNull { textAt(it, rest) }
        at is JsonArray -> step.toIntOrNull()?.let(at::getOrNull)?.let { textAt(it, rest) }
        at is JsonObject -> at[step]?.let { textAt(it, rest) }
        else -> null
    }
}
