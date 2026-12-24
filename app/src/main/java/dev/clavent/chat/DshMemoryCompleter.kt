package dev.clavent.chat

import dev.clavent.engine.DshEngine
import dev.clavent.engine.DshRoute
import dev.clavent.engine.EngineUpdate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.util.UUID

/**
 * One-shot completion on the Hafif role route (öğrenen hafıza extraction): a throwaway engine
 * session with no tools, read until its Done, then forgotten (the untitled oneShot cleanup), so
 * background extraction leaves no junk sessions behind. Null on any failure or timeout —
 * extraction is best-effort and must never surface an error in the chat.
 */
class DshMemoryCompleter(
    private val engine: DshEngine,
    private val timeoutMs: Long = COMPLETE_TIMEOUT_MS,
    private val forget: (String) -> Unit = {},
) {
    suspend fun complete(
        prompt: String,
        route: DshRoute,
    ): String? = withTimeoutOrNull(timeoutMs) { runInline(prompt, route) }

    private suspend fun runInline(
        prompt: String,
        route: DshRoute,
    ): String? =
        coroutineScope {
            val client = engine.client()
            val sid = SESSION_PREFIX + UUID.randomUUID()
            val reply = StringBuilder()
            val done = CompletableDeferred<Unit>()
            val collect =
                launch {
                    engine.updates.collect { update ->
                        when {
                            update is EngineUpdate.Event && update.sessionId == sid ->
                                DshEventMapper.map(sid, update.event).forEach { event ->
                                    when (event) {
                                        is StreamEvent.Text -> reply.append(event.text).append('\n')
                                        is StreamEvent.Done -> done.complete(Unit)
                                        else -> Unit
                                    }
                                }
                            update is EngineUpdate.Closed && update.client === client -> done.complete(Unit)
                            else -> Unit
                        }
                    }
                }
            try {
                client.prompt(sid, prompt, emptyList(), steer = false, mode = extractMode(), route = route)
                done.await()
                reply.toString().trim().takeIf { it.isNotEmpty() }
            } finally {
                collect.cancel()
                forget(sid)
            }
        }

    /** No-tools mode (the extraction twin of the decision model's chat-only mode). */
    private fun extractMode(): JsonObject =
        buildJsonObject {
            put("id", "memory-extract")
            put("name", "Memory extract")
            put("prompt", "Answer with the requested JSON only, without using any tools.")
            putJsonArray("deviceGroups") {}
            putJsonArray("tools") {}
            put("skills", true)
        }

    private companion object {
        const val COMPLETE_TIMEOUT_MS = 45_000L
        const val SESSION_PREFIX = "memory-extract-"
    }
}
