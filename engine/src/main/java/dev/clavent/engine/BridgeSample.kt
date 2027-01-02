package dev.clavent.engine

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolResult
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** A fixed, non-personal test job. A retry always goes back through the normal remote approval gate. */
class BridgeSample(private val root: File) {
    private val lock = Mutex()

    enum class Status { PENDING, COMPLETED, REFUSED, INVALID }

    suspend fun request(
        server: String,
        id: String,
        send: Boolean,
        dispatch: suspend (String, JsonObject) -> ToolResult?,
    ): Status =
        lock.withLock {
            if (!server.matches(Regex("[A-Za-z0-9_-]{1,80}")) || !id.matches(Regex("[a-z0-9_-]{1,48}"))) return Status.INVALID
            val folder = File(root, server)
            val ticket = File(folder, "job-$id")
            if (ticket.isFile && ticket.readText() == "completed") return Status.COMPLETED
            if (!send) return if (ticket.isFile) Status.PENDING else Status.INVALID
            folder.mkdirs()
            val first = ticket.createNewFile()
            val request = "sample-$id"
            val reply =
                dispatch(
                    "mcp__${server}__bridge_submit",
                    buildJsonObject {
                        put("id", request)
                        put("text", "Clavent local sample")
                    },
                ) ?: return Status.PENDING
            if (reply.effect == Effect.NEEDS_USER) {
                if (first) ticket.delete()
                return Status.REFUSED
            }
            if (reply.effect != Effect.CHANGED) return Status.PENDING
            val receipt =
                runCatching {
                    Json.parseToJsonElement(reply.text.substringAfter("\n").substringBeforeLast("\n")).jsonObject
                }.getOrNull() ?: return Status.PENDING
            if (receipt["id"] != JsonPrimitive(request) || receipt["status"] != JsonPrimitive("completed") ||
                receipt["words"] != JsonPrimitive(3)
            ) {
                return Status.PENDING
            }
            val tmp = File(folder, "job-$id.tmp")
            tmp.writeText("completed")
            Files.move(tmp.toPath(), ticket.toPath(), StandardCopyOption.REPLACE_EXISTING)
            Status.COMPLETED
        }
}
