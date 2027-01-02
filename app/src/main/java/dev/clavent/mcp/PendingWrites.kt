package dev.clavent.mcp

import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files

/**
 * One empty file per unresolved write, outside backups. An owner-independent digest lets a
 * new chat recognise a lost result. A process death releases the in-memory claim but leaves
 * the file. Keep the claim across the approval wait, including between different handlers.
 */
class PendingWrites(private val directory: File) {
    internal suspend fun guard(
        tool: String,
        args: JsonObject,
        run: suspend (Boolean) -> CallOutcome,
    ): CallOutcome {
        val file = File(directory, UnknownLedger.key("", tool, args))
        if (!synchronized(active) { active.add(file) }) {
            return CallOutcome(ToolResult("This action is already pending. Check its result first.", Effect.FAILED), true)
        }
        try {
            val retry =
                try {
                    Files.createDirectories(directory.toPath())
                    Files.createFile(file.toPath())
                    false
                } catch (_: FileAlreadyExistsException) {
                    if (!file.isFile) return unavailable()
                    true
                } catch (_: IOException) {
                    return unavailable()
                } catch (_: SecurityException) {
                    return unavailable()
                }
            val outcome = run(retry)
            // A denial or failed retry tells us nothing about the earlier attempt.
            val result = outcome.result
            val resolved = result.effect == Effect.CHANGED || result.effect == Effect.SWITCHED_APP
            val firstAnswered = !retry && result.effect != Effect.UNKNOWN
            if (firstAnswered || (resolved && !outcome.refused)) {
                // A failed cleanup only causes an extra confirmation, never an unguarded replay.
                file.delete()
            }
            return outcome
        } finally {
            synchronized(active) { active.remove(file) }
        }
    }

    private fun unavailable() = CallOutcome(ToolResult("Cannot save recovery state. The action did not run.", Effect.FAILED), true)

    private companion object {
        val active = mutableSetOf<File>()
    }
}
