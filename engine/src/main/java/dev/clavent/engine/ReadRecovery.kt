package dev.clavent.engine

import dev.clavent.brain.BrainCall
import dev.clavent.mcp.UnknownLedger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.UUID

/** One interrupted read following zero or more completed sequential reads. The ticket binds the existing journal entry to the
 * message and model without duplicating arguments. Normal exit and cancellation remove it. */
class ReadRecovery(private val root: File) {
    private fun ticket(session: String) = File(root, "read-recovery/$session")

    private fun digest(
        message: String,
        route: DshRoute,
        call: BrainCall,
    ) = UnknownLedger.key("$message|$route|${call.id}", call.tool, call.arguments)

    internal suspend fun <T> during(
        session: String,
        message: String,
        route: DshRoute,
        call: BrainCall,
        read: suspend () -> T,
    ): T {
        if (!safe.matches(session)) return read()
        val file = ticket(session)
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(digest(message, route, call))
        }
        return try {
            read()
        } finally {
            file.delete()
        }
    }

    fun take(
        session: String,
        message: String,
        route: DshRoute,
    ): JsonObject? {
        if (!safe.matches(session) || message.isBlank()) return null
        val file = ticket(session)
        if (!file.isFile) return null
        return runCatching {
            val entry = interrupted(File(root, "beyin/$session.jsonl"), message)
            val call = decode(entry)
            require(file.readText() == digest(message, route, call) && file.delete())
            JsonObject(mapOf(READ to entry))
        }.getOrNull()
    }

    private enum class Stage { NEXT, ANNOUNCED, STARTED, INTERRUPTED, CLOSED }

    /** Keep just the current call. Any unexpected event after this message makes it manual. */
    private fun interrupted(
        log: File,
        message: String,
    ): JsonObject {
        var turn: String? = null
        var entry: JsonObject? = null
        var stage = Stage.NEXT
        log.forEachLine { line ->
            if (turn == null && "turn/started" !in line) return@forEachLine
            val event = Json.parseToJsonElement(line).jsonObject
            val type = event.word("type")
            if (turn == null && type != "turn/started") return@forEachLine
            val data = event.getValue("data").jsonObject
            if (turn == null) {
                if (data.word("clientMessageId") != message) return@forEachLine
                turn = event.word("turnId").also { require(it.isNotBlank()) }
                return@forEachLine
            }
            require(event.word("turnId") == turn)
            when (stage) {
                Stage.NEXT -> {
                    require(type == "message/completed")
                    entry = (data.getValue("calls") as JsonArray).single().jsonObject
                    require(checkNotNull(entry).word("class") == "read")
                    stage = Stage.ANNOUNCED
                }
                Stage.ANNOUNCED -> {
                    val call = decode(checkNotNull(entry))
                    require(type == "call/started" && data.word("class") == "read")
                    require(data.word("callId") == call.id && data.word("tool") == call.tool)
                    stage = Stage.STARTED
                }
                Stage.STARTED -> {
                    require(type == "call/ended" && data.word("callId") == checkNotNull(entry).word("callId"))
                    require(data.word("effect") == "NO_CHANGE")
                    stage =
                        if ("error" !in data) {
                            Stage.NEXT
                        } else {
                            require(data.word("error") == "INTERRUPTED")
                            Stage.INTERRUPTED
                        }
                }
                Stage.INTERRUPTED -> {
                    require(type == "turn/ended" && data.word("reason") == "interrupted")
                    stage = Stage.CLOSED
                }
                Stage.CLOSED -> error("A later turn exists")
            }
        }
        require(stage == Stage.STARTED || stage == Stage.CLOSED)
        return checkNotNull(entry)
    }

    companion object {
        const val READ = "resumeSingleRead"
        private val safe = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,120}")

        private fun JsonObject.word(key: String) = getValue(key).jsonPrimitive.content

        private fun decode(entry: JsonObject): BrainCall {
            require(entry.word("class") == "read")
            return BrainCall(entry.word("callId"), entry.word("tool"), entry.getValue("arguments").jsonObject, false)
        }

        internal fun call(mode: JsonObject): BrainCall = decode(mode.getValue(READ).jsonObject).copy(id = "read-${UUID.randomUUID()}")
    }
}
