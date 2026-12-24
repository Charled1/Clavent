package dev.clavent.chat

import android.database.sqlite.SQLiteDatabase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File

/**
 * Chat sessions of the removed OpenCode engine, read from its own store (opencode.db inside the old
 * rootfs) for the legacy archive viewer (A5, ADR-0066). OpenCode never wrote Claude Code transcripts,
 * so without this its old sessions would be unreadable once the engine itself is gone.
 *
 * [messagePartEvents] (the JSON mapping of one message+part row) is pure and unit-tested; only the
 * SQL is Android-bound. The database is opened read-only: viewing an archive never writes to the store.
 */
class OpenCodeHistory(private val dbFile: File) {
    /** One session row for the drawer; [firstUserText] drives the background filter and the fallback title. */
    data class Row(val id: String, val title: String, val firstUserText: String?, val updated: Long)

    val exists get() = dbFile.isFile

    /** (mtime, size) of the store file: the legacy index reuses its rows while the store is untouched. */
    val dbStamp: Pair<Long, Long> get() = dbFile.lastModified() to dbFile.length()

    /** Newest sessions first; null when the engine has never run (no database yet). */
    fun sessions(limit: Int): List<Row> =
        when {
            !exists -> emptyList()
            else ->
                runCatching {
                    open(READ).use { db ->
                        db.rawQuery(
                            "SELECT id, title, time_updated FROM session WHERE time_archived IS NULL " +
                                "ORDER BY time_updated DESC LIMIT ?",
                            arrayOf(limit.toString()),
                        ).use { c ->
                            val rows = mutableListOf<Row>()
                            while (c.moveToNext()) {
                                val id = c.getString(0)
                                rows += Row(id, c.getString(1).orEmpty(), firstUserText(db, id), c.getLong(2))
                            }
                            rows
                        }
                    }
                }.getOrDefault(emptyList())
        }

    /** The events that reproduce a chat, oldest first, in [ChatSession.loadTranscript]'s shape. */
    fun transcript(id: String): List<StreamEvent> =
        when {
            !exists -> emptyList()
            else ->
                runCatching {
                    open(READ).use { db ->
                        rows(db, id, unbounded = true).toMutableList()
                    }
                }.getOrDefault(emptyList())
        }

    /** Deletes the session (messages and parts go with it, ON DELETE CASCADE). */
    fun delete(id: String): Boolean =
        runCatching {
            open(SQLiteDatabase.OPEN_READWRITE).use { db -> db.delete("session", "id = ?", arrayOf(id)) > 0 }
        }.getOrDefault(false)

    /** The session's first user text, from the first user message's first text part (bounded walk). */
    private fun firstUserText(
        db: SQLiteDatabase,
        sessionId: String,
    ): String? =
        rows(db, sessionId, unbounded = false)
            .filterIsInstance<StreamEvent.UserText>()
            .firstOrNull()
            ?.text

    private fun rows(
        db: SQLiteDatabase,
        sessionId: String,
        unbounded: Boolean,
    ): List<StreamEvent> {
        val limit = if (unbounded) "" else " LIMIT 400"
        return db.rawQuery(
            "SELECT m.data, p.data FROM part p JOIN message m ON p.message_id = m.id " +
                "WHERE p.session_id = ? ORDER BY m.time_created, m.id, p.time_created, p.id$limit",
            arrayOf(sessionId),
        ).use { c ->
            val events = mutableListOf<StreamEvent>()
            while (c.moveToNext()) events += messagePartEvents(c.getString(0), c.getString(1))
            events
        }
    }

    private fun open(flags: Int) = SQLiteDatabase.openDatabase(dbFile.path, null, flags)

    companion object {
        private const val READ = SQLiteDatabase.OPEN_READONLY

        /**
         * One message row + one part row of the store → chat events. Tool parts carry their final
         * state, so a finished tool yields its use and result together; a "running" row saved
         * mid-turn and reasoning rows are not chat content. Pure: unit-tested without SQLite.
         */
        fun messagePartEvents(
            messageData: String,
            partData: String,
        ): List<StreamEvent> {
            val msg = parseObject(messageData)
            val part = parseObject(partData)
            return if (msg == null || part == null) {
                emptyList()
            } else {
                when (part.str("type")) {
                    "text" -> textEvents(msg, part)
                    "tool" -> toolEvents(part)
                    else -> emptyList()
                }
            }
        }

        private fun textEvents(
            msg: JsonObject,
            part: JsonObject,
        ): List<StreamEvent> {
            // The engine stores every user message wrapped in double quotes ("selam" is stored
            // as "\"selam\""; 35 of 37 user parts in the real db are quoted). Strip the wrapper so
            // the restored chat, the drawer titles and the background filter see the real text.
            val text = part.str("text").orEmpty().removeSurrounding("\"")
            return when {
                text.isBlank() -> emptyList()
                msg.str("role") == "user" -> listOf(StreamEvent.UserText(text))
                msg.str("role") == "assistant" -> listOf(StreamEvent.Text(text))
                else -> emptyList()
            }
        }

        private fun toolEvents(part: JsonObject): List<StreamEvent> {
            val state = part["state"] as? JsonObject
            val callId = part.str("callID").orEmpty()
            val name = part.str("tool").orEmpty()
            if (state == null) return emptyList()
            val use =
                StreamEvent.ToolUse(
                    callId,
                    name,
                    StreamParser.summarize(state["input"] as? JsonObject),
                )
            return when (state.str("status")) {
                "complete" -> {
                    val output = state["output"]
                    val result =
                        when (output) {
                            is JsonPrimitive -> output.contentOrNull.orEmpty()
                            null -> ""
                            else -> output.toString()
                        }
                    listOf(use, StreamEvent.ToolResult(callId, result, false))
                }
                "error" -> listOf(use, StreamEvent.ToolResult(callId, state.str("error") ?: "tool failed", true))
                else -> emptyList()
            }
        }

        private fun parseObject(data: String): JsonObject? {
            return runCatching { Json.parseToJsonElement(data) as? JsonObject }.getOrNull()
        }

        private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    }
}
