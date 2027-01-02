package dev.clavent.chat

import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The on-device text model behind the offline chat fallback (ADR-0071).
 * The ML Kit call sits behind this interface so unit tests drive a fake instead of AICore;
 * a null or blank [generate] result means "no answer" and the turn falls back to the old path.
 */
internal interface NanoTextModel {
    /** True only when Gemini Nano is downloaded and ready on this device right now. */
    suspend fun isAvailable(): Boolean

    /** A plain text answer to [prompt], or null when the model cannot answer. Never tools. */
    suspend fun generate(prompt: String): String?
}

/** Pure decision and marking for the offline fallback (ADR-0071); no Android, no model. */
internal object OfflineFallback {
    /**
     * Nano answers only offline: online keeps the cloud routes (with their backup chain), a task
     * turn never uses it, and the user's own setting can turn it off. A key or quota failure is
     * not decided here — the caller only reaches this when no network is available at all.
     */
    fun shouldUse(
        networkAvailable: Boolean,
        nanoAvailable: Boolean,
        settingOn: Boolean,
        isTaskTurn: Boolean,
    ): Boolean {
        val cloudBlocked = !networkAvailable && !isTaskTurn
        val localReady = nanoAvailable && settingOn
        return cloudBlocked && localReady
    }

    /** The reply as the chat shows it: the offline label first, then the model's own words. */
    fun markedReply(
        label: String,
        reply: String,
    ): String = "*$label*\n\n$reply"
}

/**
 * Tries one offline chat turn on the on-device model (ADR-0071): plain text in, labelled text
 * out, or null when any gate is closed — the caller then continues exactly as before (the cloud
 * routes, and offline their park notice). The prompt and the reply are never logged here.
 */
internal class OfflineFallbackRunner(
    private val nano: NanoTextModel,
    private val networkAvailable: () -> Boolean,
    private val settingOn: () -> Boolean,
    private val label: () -> String,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
) {
    /** Explicit offline request. Only the two fixed clock reads are callable, with no model arguments. */
    suspend fun clockRead(
        question: String,
        task: Boolean,
    ): String? {
        if (task || question.isBlank() || question.length > 512) return null
        if (networkAvailable() || !settingOn()) return null
        val choice =
            withTimeoutOrNull(timeoutMs) {
                if (!nano.isAvailable()) return@withTimeoutOrNull null
                nano.generate("Return only TIME for current time, DATE for current date, or NONE for anything else. Request: $question")
            }
        return when (choice?.trim()) {
            "TIME" -> java.time.LocalTime.now().withNano(0).toString()
            "DATE" -> java.time.LocalDate.now().toString()
            else -> null
        }
    }

    suspend fun tryAnswer(
        prompt: String,
        isTaskTurn: Boolean,
    ): String? {
        val usable = prompt.isNotBlank() && !isTaskTurn && !networkAvailable() && settingOn()
        val generated =
            if (usable && nano.isAvailable()) {
                withTimeoutOrNull(timeoutMs) { nano.generate(prompt) }
            } else {
                null
            }
        return generated
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.let { OfflineFallback.markedReply(label(), it) }
    }

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 20_000L
    }
}

/**
 * [NanoTextModel] over ML Kit GenAI Prompt (Gemini Nano through AICore), the same client the
 * diagnostics probe uses (NanoProbe). AICore allows inference only while the app is in the
 * foreground — a chat turn is, by construction. Generation failures read as "no answer".
 */
internal class MlKitNanoTextModel : NanoTextModel {
    private val model by lazy { Generation.getClient() }

    override suspend fun isAvailable(): Boolean = runCatching { model.checkStatus() == FeatureStatus.AVAILABLE }.getOrDefault(false)

    override suspend fun generate(prompt: String): String? {
        val out = StringBuilder()
        val result =
            runCatching {
                model.warmup()
                model.generateContentStream(generateContentRequest(TextPart(prompt)) { temperature = TEMPERATURE })
                    .collect { chunk -> out.append(chunk.candidates.firstOrNull()?.text.orEmpty()) }
            }
        val failure = result.exceptionOrNull()
        if (failure is CancellationException) throw failure
        return out.toString().trim().takeIf { failure == null && it.isNotBlank() }
    }

    private companion object {
        const val TEMPERATURE = 0.1f
    }
}
