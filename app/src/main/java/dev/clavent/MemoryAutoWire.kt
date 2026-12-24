package dev.clavent

import dev.clavent.automation.TaskMemoryHook
import dev.clavent.automation.TaskMemorySuggestion
import dev.clavent.chat.DshMemoryCompleter
import dev.clavent.engine.Capability
import dev.clavent.engine.CapabilityCall
import dev.clavent.engine.CapabilityClient
import dev.clavent.engine.CapabilityResult
import dev.clavent.engine.withCapabilityFallback
import dev.clavent.memory.EmbeddingCache
import dev.clavent.memory.MemoryAuto
import dev.clavent.memory.TaskMemoryAuto
import dev.clavent.memory.decodeSuggestionArg
import dev.clavent.memory.encodeSuggestionArg

/**
 * Learning memory's automatic side (öğrenen hafıza) on the Hafif role route and settings, plus the
 * capability wiring that rides along once the app (and its voice controller) exists (ROADMAP 3b-3).
 */
internal fun ClaventApp.memoryAuto(): MemoryAuto {
    wireCapabilityVoice()
    val auto =
        MemoryAuto(
            store = userMemory,
            complete = { prompt ->
                DshMemoryCompleter(dshEngine) { forgetExtractionSession(it) }.complete(prompt, light())
            },
            autoLearn = { settings.autoLearn.value },
            silently = { settings.autoLearnSilently.value },
            useSaved = { settings.useSavedMemory.value },
        )
    // Remote embedding recall when the user picked a provider; anything else stays keyword recall.
    val cache = EmbeddingCache()
    auto.embedder = { texts -> embeddingVectors(cache, texts) }
    return auto
}

/** Vectors for texts that were already secret-filtered in :memory, or null to keep the local recall. */
private suspend fun ClaventApp.embeddingVectors(
    cache: EmbeddingCache,
    texts: List<String>,
): List<List<Double>>? {
    val route = capabilityRoute(Capability.EMBEDDING) ?: return null
    return withCapabilityFallback(
        route,
        remote = {
            val spec = capabilitySpec(route.pick) ?: return@withCapabilityFallback null
            val call = CapabilityCall(spec, route.pick.model, dshProviders.key(spec.id))
            cache.vectors("${spec.id}/${route.pick.model}", texts) { missing ->
                (CapabilityClient().embed(call, missing) as? CapabilityResult.Ok)?.value
            }
        },
        local = { null },
    )
}

/**
 * The task-run side of the same pipeline (öğrenen hafıza görev turları): task prompts recall the
 * same memories, finished runs extract through the same Hafif completer, and a non-silent
 * suggestion lands in the open chat as the same Kaydet/Yoksay notice chat itself posts.
 */
internal fun ClaventApp.taskMemoryHook(): TaskMemoryHook =
    taskMemoryHook(memoryAuto()) { suggestion ->
        decodeSuggestionArg(suggestion.payload)?.let(chat::addLearnedSuggestion)
    }

/** [TaskMemoryAuto] behind the automation seam; suggestions are handed to [onSuggestion] converted. */
internal fun taskMemoryHook(
    auto: MemoryAuto,
    onSuggestion: (TaskMemorySuggestion) -> Unit,
): TaskMemoryHook {
    val tasks = TaskMemoryAuto(auto)
    return object : TaskMemoryHook {
        override fun recall(query: String): String = tasks.recall(query)

        override suspend fun afterRun(
            taskId: String,
            prompt: String,
            result: String,
            ok: Boolean,
        ) {
            tasks.afterTaskRun(taskId, prompt, result, ok) { candidate ->
                val payload = encodeSuggestionArg(candidate)
                onSuggestion(TaskMemorySuggestion(candidate.kind.wireName, candidate.text, candidate.source, payload))
            }
        }
    }
}

/** Forgets a finished extraction session (the untitled oneShot cleanup: history tombstone). */
private fun ClaventApp.forgetExtractionSession(sessionId: String) {
    runCatching { chat.history.delete(sessionId) }
}
