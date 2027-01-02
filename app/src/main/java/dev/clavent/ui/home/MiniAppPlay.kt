package dev.clavent.ui.home

import dev.clavent.brain.MiniAnswer
import dev.clavent.brain.MiniEngine
import dev.clavent.brain.MiniEvent
import dev.clavent.game.GameFiles
import dev.clavent.mcp.ToolResult
import dev.clavent.tools.miniapp.MiniAppData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One open light mini app: every touch goes through the engine, what the app remembers is written down, and a phone tool
 * it asks for goes through [call], which is the same gate the web mini apps pass.
 */
internal class MiniAppPlay(
    val id: String,
    private val source: String,
    private val data: MiniAppData,
    private val call: suspend (String, JsonObject) -> ToolResult?,
    private val engine: (String, String, MiniEvent) -> MiniAnswer = { s, state, event -> MiniEngine.run(s, state, event) },
) {
    private val turn = Mutex()
    private var state: String? = null

    /** [blocked] is what the app hears when a tool was not allowed. */
    suspend fun send(
        event: MiniEvent,
        blocked: String,
    ): MiniAnswer {
        val first = turn.withLock { step(event) }
        var last = first
        var waiting = (first as? MiniAnswer.Page)?.wants.orEmpty()
        // An answer may ask again; a loop of asking ends here.
        repeat(MAX_ROUNDS) {
            val next =
                waiting.flatMap { want ->
                    // Outside the turn: the user may be thinking over an approval, and the page goes on meanwhile.
                    val text = call(want.tool, JsonObject(want.args.mapValues { json(it.value) }))?.text ?: blocked
                    if (want.then == 0) return@flatMap emptyList()
                    last = turn.withLock { step(MiniEvent.Answer(want.then, text)) }
                    (last as? MiniAnswer.Page)?.wants ?: return last
                }
            waiting = next
        }
        return last
    }

    suspend fun gameReady(files: GameFiles) = withContext(Dispatchers.IO) { files.put(source, state ?: data.kvGet(id, STATE).orEmpty()) }

    /** Keeps what the game remembers; false when it broke, with the reason in the app's log. */
    suspend fun gameOver(files: GameFiles): Boolean =
        withContext(Dispatchers.IO) {
            val (kept, why) = files.take()
            if (kept != null) {
                data.kvSet(id, STATE, kept)
                state = kept
            }
            if (why != null) data.appendLog(id, "app.mini: $why")
            why == null
        }

    private suspend fun step(event: MiniEvent): MiniAnswer =
        withContext(Dispatchers.IO) {
            val before = state ?: data.kvGet(id, STATE).orEmpty()
            val answer = engine(source, before, event)
            when (answer) {
                is MiniAnswer.Page -> {
                    if (answer.state != before) data.kvSet(id, STATE, answer.state)
                    state = answer.state
                }
                is MiniAnswer.Broken -> data.appendLog(id, "app.mini: ${answer.why}")
            }
            answer
        }

    private fun json(value: Any?) =
        when (value) {
            is Number -> JsonPrimitive(value)
            is Boolean -> JsonPrimitive(value)
            null -> JsonNull
            else -> JsonPrimitive(value.toString())
        }

    companion object {
        const val STATE = "app.mini state"
        private const val MAX_ROUNDS = 3
    }
}
