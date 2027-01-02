package dev.clavent.chat

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * One tiny durable record per chat whose dsh turn is running (`<dir>/<sessionId>.turn`): the engine session id,
 * the user message id the engine answered the prompt with (null until it does), and when the turn started.
 *
 * Written when a turn starts and cleared when it ends (Done, park or stop), so a record still present when the
 * chat is next opened means the app process died mid-turn; the chat then restores its parked/interrupted state
 * (Continue / Send again) instead of the turn vanishing silently (2.0 report item 28).
 *
 * The record never holds message text — only ids and the start time — and nothing here is ever written to the
 * diagnostic log. A record that cannot be read (crash mid-write) is simply ignored, losing only the restore.
 */
class TurnInFlightStore(private val dir: File) {
    @Synchronized
    fun mark(
        sessionId: String,
        userMessageId: String?,
        startedAtMillis: Long,
        deferredUntil: Long = 0,
    ) {
        val file = fileOf(sessionId) ?: return
        val content = "$startedAtMillis\n${userMessageId.orEmpty()}\n" + if (deferredUntil > 0) "$deferredUntil\n" else ""
        runCatching {
            dir.mkdirs()
            val tmp = File(dir, "$sessionId.turn.tmp")
            tmp.writeText(content)
            val moved =
                runCatching { Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING) }.isSuccess
            if (!moved) {
                tmp.delete()
                file.writeText(content)
            }
        }
    }

    @Synchronized
    fun clear(sessionId: String) {
        val file = fileOf(sessionId) ?: return
        // A delete can transiently fail (on Windows a just-closed reader still holds the file briefly):
        // retry a few times so a cleared turn never masquerades as a killed one.
        repeat(CLEAR_ATTEMPTS) {
            if (!file.exists() || file.delete()) return
            Thread.sleep(CLEAR_RETRY_MS)
        }
    }

    @Synchronized
    fun defer(
        sessionId: String,
        until: Long,
    ): Boolean {
        val record = find(sessionId) ?: return false
        mark(sessionId, record.userMessageId, record.startedAtMillis, until)
        return find(sessionId)?.deferredUntil == until
    }

    fun find(sessionId: String): TurnInFlight? {
        val lines =
            fileOf(sessionId)?.takeIf { it.isFile }?.let { f -> runCatching { f.readLines() }.getOrNull() }
        val startedAt = lines?.firstOrNull()?.trim()?.toLongOrNull()
        return if (lines == null || startedAt == null) {
            null
        } else {
            val messageId = lines.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
            TurnInFlight(sessionId, messageId, startedAt, lines.getOrNull(2)?.toLongOrNull() ?: 0)
        }
    }

    /** Every record left behind, oldest turn first. */
    fun leftover(): List<TurnInFlight> =
        (dir.listFiles { f -> f.extension == "turn" } ?: emptyArray())
            .mapNotNull { find(it.nameWithoutExtension) }
            .sortedBy { it.startedAtMillis }

    /** A single entry per chat, excluding active and deferred turns. No message content. */
    fun due(
        now: Long,
        busy: Set<String>,
    ): Set<String> = leftover().filter { it.deferredUntil <= now && it.sessionId !in busy }.mapTo(linkedSetOf()) { it.sessionId }

    private fun fileOf(id: String): File? {
        return if (VALID.matches(id) && id != "." && id != "..") File(dir, "$id.turn") else null
    }

    private companion object {
        val VALID = Regex("[A-Za-z0-9._-]+")
        const val CLEAR_ATTEMPTS = 20
        const val CLEAR_RETRY_MS = 5L
    }
}

/** A turn that was in flight when its record was left behind; ids only, never message text. */
data class TurnInFlight(
    val sessionId: String,
    val userMessageId: String?,
    val startedAtMillis: Long,
    val deferredUntil: Long = 0,
)
