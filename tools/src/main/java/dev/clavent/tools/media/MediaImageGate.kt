package dev.clavent.tools.media

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The provider and model the user picked for image generation (Settings › Capabilities › Görsel oluşturma). */
data class MediaImagePick(val provider: String, val model: String)

/**
 * The image capability's pick, daily-budget and usage seam (ROADMAP 3b-4). :tools cannot see the Settings
 * picks, per-provider budgets or the usage store (they live in :app/:settings), so the app installs the real
 * gate once before the tool registry builds the tools — the same holder pattern as `ScreenToolAudit.sink`.
 * [MediaImageGate.NONE] keeps the pre-3b-4 behaviour: no pick, no budget gate, no usage recording.
 */
interface MediaImageGate {
    /** The picked image provider and model, or null when the user picked none. */
    fun pick(): MediaImagePick? = null

    /** The picked video provider and model, or null when the user picked none. */
    fun videoPick(): MediaImagePick? = null

    /** Whether [providerId] is over its daily budget right now; checked before any network call. */
    fun overBudget(providerId: String): Boolean = false

    /** The provider's remaining daily budget in user words, or null when no budget is set for it. */
    fun remainingText(providerId: String): String? = null

    /** Why a generation was refused for budget, in the provider_budget_exceeded words. */
    fun budgetExceededText(): String =
        "this provider's daily budget is used up. Pick another provider or raise the limit in Model services."

    /** Records one successful generation (one request, plus the response tokens when the API returned any). */
    fun record(
        providerId: String,
        model: String,
        tokens: Long,
    ) = Unit

    companion object {
        val NONE: MediaImageGate = object : MediaImageGate {}
    }
}

/** The one app-installed [MediaImageGate]; read by mediaTools when it builds media_generate_image. */
object MediaImageGateHolder {
    @Volatile var gate: MediaImageGate = MediaImageGate.NONE
}

/** The provider and model a generation call resolves to: explicit args, else the pick, else the defaults. */
internal data class MediaImageChoice(val providerId: String?, val model: String?)

/**
 * Resolves an image call: an explicit provider or model arg always wins, but the pick only stands in while
 * its provider exists and has a key — a missing or keyless pick falls back to the default ordering, exactly
 * like no pick at all. The pick's model applies only on the pick's own provider (models are per-provider).
 */
internal fun resolveMediaImageChoice(
    explicitProvider: String?,
    explicitModel: String?,
    pick: MediaImagePick?,
    available: List<MediaProvider>,
): MediaImageChoice {
    val cleanPick = pick?.takeIf { it.provider.isNotBlank() && it.model.isNotBlank() }
    val pickProvider =
        cleanPick?.let { picked ->
            available.firstOrNull { it.id == picked.provider && !it.key.isNullOrBlank() }
        }
    val providerId = explicitProvider?.takeIf { it.isNotBlank() } ?: pickProvider?.id
    val model =
        explicitModel?.takeIf { it.isNotBlank() }
            ?: if (pickProvider != null && providerId == pickProvider.id) cleanPick?.model else null
    return MediaImageChoice(providerId, model)
}

/** The tokens a generation response reported (usage.total_tokens, else input+output), or 0 when it none did. */
internal fun mediaUsageTokens(body: String): Long {
    val usage =
        runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()?.get("usage") as? JsonObject

    fun num(key: String): Long {
        val raw = (usage?.get(key) as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
        return (raw ?: 0L).coerceAtLeast(0L)
    }
    val total = num("total_tokens")
    val inputOutput = num("input_tokens") + num("output_tokens")
    val promptCompletion = num("prompt_tokens") + num("completion_tokens")
    return when {
        total > 0L -> total
        inputOutput > 0L -> inputOutput
        else -> promptCompletion
    }
}

/**
 * The image bytes of a generation response; errors when it carried no image. On success [onTokens] receives
 * the tokens the response reported, so the caller can record the usage of the paid generation.
 */
internal fun mediaImageBytes(
    body: String,
    bytesOf: (ParsedImage) -> ByteArray,
    onTokens: (Long) -> Unit,
): ByteArray {
    val parsed = MediaImageResponse.parse(body) ?: error("provider response contained no image")
    val bytes = bytesOf(parsed)
    onTokens(mediaUsageTokens(body))
    return bytes
}

private const val SUMMARY_PROMPT_CHARS = 160

/** The approval-card line for media_generate_image: prompt, resolved provider/model and remaining budget. */
internal fun mediaImageSummary(
    args: JsonObject,
    providers: () -> List<MediaProvider>,
    gate: MediaImageGate,
    resolve: (String?) -> MediaProvider?,
): String {
    val available = runCatching { providers() }.getOrDefault(emptyList())
    val prompt = (args["prompt"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    val providerId = (args["provider"] as? JsonPrimitive)?.contentOrNull
    val modelArg = (args["model"] as? JsonPrimitive)?.contentOrNull
    val choice = resolveMediaImageChoice(providerId, modelArg, gate.pick(), available)
    val resolved = resolve(choice.providerId)
    val providerName = resolved?.displayName ?: choice.providerId ?: providerId ?: "default provider"
    val model = choice.model ?: resolved?.defaultModel(MediaProviderHealth.KIND_IMAGE) ?: "default model"
    val remaining = resolved?.let { gate.remainingText(it.id) }
    val budget = if (remaining.isNullOrBlank()) "" else " · $remaining"
    return "media_generate_image: $model via $providerName$budget — ${prompt.take(SUMMARY_PROMPT_CHARS)}"
}
