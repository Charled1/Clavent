package dev.clavent.chat

import dev.clavent.diag.ContentRedaction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.RandomAccessFile

/**
 * Starts every prompt the app sends by itself to continue an interrupted turn. The engine (plugin-guard plan-carry.js,
 * which holds the same text) carries the turn's task list over for it, and it never shows as the user's message.
 */
const val APP_PROMPT_PREFIX = "[DSH] "

/**
 * The app's own log of dsh chats (`<dir>/<sessionId>.jsonl`, one `session.event` per line). The engine keeps its
 * sessions in its own store, but that store cannot be listed from the app, so every event a chat receives is kept
 * here: the drawer lists these files and a reopened chat is replayed from them through [DshEventMapper].
 *
 * A persisted index (`session-index.json`, one small row per chat) answers the drawer listing without
 * re-reading transcripts: [append] maintains it as events arrive, and [sessions] re-reads only the files
 * whose (mtime, size) stamp no longer matches their row.
 *
 * Seqs are logged the way DSH's LogSeqs does it: dsh notifies an event before it is durable, so a restarted engine
 * generation can hand out seqs the log already holds. A generation's first event for a session fixes an offset
 * that places it after everything logged; within a generation seqs map 1:1. Nothing here is ever written to the
 * diagnostic log.
 */
class DshHistory(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true }

    /** sessionId -> (generation, seq offset). */
    private val offsets = HashMap<String, Pair<Any, Long>>()

    /** Ids deleted in this run: late events are dropped and [ChatDshRun] never resumes or prompts them. */
    private val deleted = HashSet<String>()

    /** One indexed chat: the drawer line (title or first user text, capped) plus the file stamp that validates it. */
    private data class IndexRow(
        val id: String,
        val title: String,
        val first: String,
        val modified: Long,
        val size: Long,
    ) {
        fun entry(): ChatHistory.Entry {
            val text = if (title.isNotEmpty()) title else first
            return ChatHistory.Entry(id, text, modified, system = text.isBlank())
        }
    }

    private val indexLock = Any()
    private val index = HashMap<String, IndexRow>()
    private var lastIndexPersistMs = 0L
    private val indexFile get() = File(dir, INDEX_FILE)

    init {
        loadIndex()
    }

    private fun loadIndex() {
        if (!indexFile.isFile) return
        runCatching {
            indexFile.forEachLine { l ->
                val o = parse(l) ?: return@forEachLine
                val id = o.str("id") ?: return@forEachLine
                val row =
                    IndexRow(
                        id,
                        o.str("title").orEmpty(),
                        o.str("first").orEmpty(),
                        (o["modified"] as? JsonPrimitive)?.longOrNull ?: 0L,
                        (o["size"] as? JsonPrimitive)?.longOrNull ?: 0L,
                    )
                synchronized(indexLock) { index[id] = row }
            }
        }
        lastIndexPersistMs = System.currentTimeMillis()
    }

    /** Caller holds [indexLock]. Material changes persist at once; stamp-only ones ride the flush throttle. */
    private fun persistIndexLocked() {
        runCatching {
            dir.mkdirs()
            val tmp = File(dir, INDEX_TMP)
            tmp.writeText(
                index.values.sortedByDescending { it.modified }.joinToString("") { row ->
                    buildJsonObject {
                        put("id", row.id)
                        put("title", row.title)
                        put("first", row.first)
                        put("modified", row.modified)
                        put("size", row.size)
                    }.toString() + "\n"
                },
            )
            if (!tmp.renameTo(indexFile)) {
                tmp.copyTo(indexFile, overwrite = true)
                tmp.delete()
            }
        }
        lastIndexPersistMs = System.currentTimeMillis()
    }

    /** Keeps the row of a just-logged event current, so the next listing needs no transcript read for this chat. */
    private fun touchIndex(
        sessionId: String,
        event: JsonObject,
        file: File,
    ) {
        val newTitle =
            if (event.str("type") == "session/title") {
                (event["data"] as? JsonObject)?.str("title")?.takeIf { it.isNotBlank() }
            } else {
                null
            }
        val newText = if (event.str("type") == "user/message") userText(event) else null
        synchronized(indexLock) {
            val old = index[sessionId]
            val title = newTitle?.take(PREVIEW_LIMIT) ?: old?.title.orEmpty()
            val firstText = if (old == null || old.first.isBlank()) newText else null
            val first = firstText?.take(PREVIEW_LIMIT) ?: old?.first.orEmpty()
            index[sessionId] = IndexRow(sessionId, title, first, file.lastModified(), file.length())
            val material = old == null || title != old.title || first != old.first
            val due = System.currentTimeMillis() - lastIndexPersistMs >= INDEX_FLUSH_MS
            if (material || due) persistIndexLocked()
        }
    }

    private fun fileOf(id: String): File? = if (VALID.matches(id) && id != "." && id != "..") File(dir, "$id.jsonl") else null

    /** A log exists for [id] (the chat belongs to the dsh engine). */
    fun has(id: String): Boolean = fileOf(id)?.isFile == true

    @Synchronized fun isDeleted(id: String): Boolean = id in deleted

    /**
     * A branch (D.13): the engine seeded [child] with [source]'s first [inherited] events and returned the synthetic
     * [closers] that follow them (engine plugin-guard/session-fork.js). The app keeps its own log, so it copies the same
     * prefix (logged seqs below [inherited]) and then the closers. Nothing inherited: no log, the next prompt starts it.
     */
    @Synchronized
    fun copyPrefix(
        source: String,
        child: String,
        inherited: Int,
        closers: List<JsonObject>,
    ) {
        if (inherited <= 0) return
        val from = fileOf(source)?.takeIf { it.isFile } ?: return
        val to = fileOf(child) ?: return
        val kept =
            from.readLines().filter { l ->
                val seq = (parse(l)?.get("seq") as? JsonPrimitive)?.longOrNull
                seq != null && seq < inherited
            }
        dir.mkdirs()
        to.writeText(
            (kept + closers.map { (withoutImagePayloads(ContentRedaction.json(it)) as JsonObject).toString() })
                .joinToString("") { it + "\n" },
        )
        // The copied log does not match the child's row (if any): re-read this one file on the next listing.
        synchronized(indexLock) {
            if (index.remove(child) != null) persistIndexLocked()
        }
    }

    /** Logs [event] of [sessionId]; [generation] identifies the engine generation (any stable object, compared by identity). */
    @Synchronized
    fun append(
        sessionId: String,
        event: JsonObject,
        generation: Any = Unit,
    ) {
        if (sessionId in deleted) return
        val file = fileOf(sessionId) ?: return
        val seq = (event["seq"] as? JsonPrimitive)?.longOrNull
        var line = withoutImagePayloads(ContentRedaction.json(event)) as JsonObject
        if (seq != null) {
            var off = offsets[sessionId]?.takeIf { it.first === generation }?.second
            if (off == null) {
                val last = lastLogged(file)
                off = if (seq > last) 0L else last + 1 - seq
                offsets[sessionId] = generation to off
            }
            line = JsonObject(line + ("seq" to JsonPrimitive(seq + off)))
        }
        val appended =
            runCatching {
                dir.mkdirs()
                // A crash can leave a partial last line without its newline: start the new event on its own line.
                val lead = if (endsWithoutNewline(file)) "\n" else ""
                file.appendText(lead + line.toString() + "\n")
            }.isSuccess
        if (appended) touchIndex(sessionId, event, file)
    }

    private fun endsWithoutNewline(file: File): Boolean =
        file.isFile && file.length() > 0 &&
            RandomAccessFile(file, "r").use { r ->
                r.seek(r.length() - 1)
                r.read() != '\n'.code
            }

    /** Newest logged seq (-1 when none): the log's last line that has one. */
    private fun lastLogged(file: File): Long {
        if (!file.isFile) return -1
        var last = -1L
        file.forEachLine { l ->
            (parse(l)?.get("seq") as? JsonPrimitive)?.longOrNull?.let { last = it }
        }
        return last
    }

    /**
     * One entry per logged chat, newest first; the title is dsh's `session/title` (last wins), else the first
     * user text. Answered from the persisted index: only logs whose stamp changed (or are new) are re-read,
     * and the index is rewritten whenever that happens — so a steady-state listing reads no transcript at all.
     */
    fun sessions(): List<ChatHistory.Entry> {
        val files =
            (dir.listFiles { f -> f.extension == "jsonl" } ?: emptyArray())
                .map { Triple(it, it.lastModified(), it.length()) }
                .sortedByDescending { it.second }
        val known = synchronized(indexLock) { index.toMap() }
        val found = LinkedHashMap<String, IndexRow>()
        val dirty = HashMap<String, IndexRow>()
        for ((file, modified, size) in files) {
            val id = file.nameWithoutExtension
            val row = known[id]
            if (row != null && row.modified == modified && row.size == size) {
                found[id] = row
            } else {
                val scanned = scanTitles(file) ?: continue
                val fresh = IndexRow(id, scanned.first, scanned.second, modified, size)
                found[id] = fresh
                dirty[id] = fresh
            }
        }
        val removed = known.keys - found.keys
        if (dirty.isNotEmpty() || removed.isNotEmpty()) {
            synchronized(indexLock) {
                dirty.forEach { (id, row) -> index[id] = row }
                removed.forEach { index.remove(it) }
                persistIndexLocked()
            }
        }
        return found.values.sortedByDescending { it.modified }.map { it.entry() }
    }

    /** The indexed entries as they stand, without touching any transcript (the drawer's first frame). */
    fun cachedSessions(): List<ChatHistory.Entry> =
        synchronized(indexLock) {
            index.values.sortedByDescending { it.modified }.map { it.entry() }
        }

    /** (session title, first user text) of one log, previews capped; null when the log cannot be read. */
    private fun scanTitles(file: File): Pair<String, String>? {
        var title: String? = null
        var first: String? = null
        // A log deleted (or half-written) under us skips that chat, never the whole listing.
        val ok =
            runCatching {
                file.forEachLine { l ->
                    val isTitle = l.contains("\"session/title\"")
                    if (!isTitle && (first != null || !l.contains("\"user/message\""))) return@forEachLine
                    val e = parse(l) ?: return@forEachLine
                    when (e.str("type")) {
                        "session/title" ->
                            (e["data"] as? JsonObject)?.str("title")?.takeIf { it.isNotBlank() }?.let { title = it }
                        "user/message" -> if (first == null) first = userText(e)
                    }
                }
            }.isSuccess
        return if (ok) title.orEmpty().take(PREVIEW_LIMIT) to first.orEmpty().take(PREVIEW_LIMIT) else null
    }

    /** The events that reproduce a chat, oldest first, in the shape ChatRun.loadTranscript consumes. */
    fun transcript(sessionId: String): List<StreamEvent> {
        val file = fileOf(sessionId)?.takeIf { it.isFile } ?: return emptyList()
        val out = mutableListOf<StreamEvent>()
        runCatching {
            file.forEachLine { l ->
                val e = parse(l) ?: return@forEachLine
                // An odd event is skipped, it never costs the rest of the transcript.
                runCatching {
                    if (e.str("type") == "user/message") {
                        val id = (e["data"] as? JsonObject)?.str("id")
                        userText(e)?.let { out += StreamEvent.UserText(it, id) }
                    } else {
                        out += DshEventMapper.map(sessionId, e)
                    }
                }
            }
        }
        return out
    }

    /**
     * One page of a chat transcript ending at [beforeOffset] (byte offset, exclusive; -1 = end of
     * file): the newest [maxEvents] events the page's lines produce, oldest first, plus the byte
     * offset where the page starts (the next page's end), or null when the page reached the file
     * start. Pages walk backwards with no gaps or duplicates, so concatenating them oldest-first
     * reproduces [transcript] exactly, while only the page's bytes are read and parsed.
     */
    fun transcriptPage(
        sessionId: String,
        beforeOffset: Long,
        maxEvents: Int,
    ): Pair<List<StreamEvent>, Long?> {
        val file = fileOf(sessionId)?.takeIf { it.isFile }
        val end =
            if (file == null || maxEvents < 1) {
                0L
            } else if (beforeOffset < 0) {
                file.length()
            } else {
                minOf(beforeOffset, file.length())
            }
        if (end <= 0L || file == null) return emptyList<StreamEvent>() to null
        return collectPage(file, sessionId, end, maxEvents)
    }

    private fun collectPage(
        file: File,
        sessionId: String,
        end: Long,
        maxEvents: Int,
    ): Pair<List<StreamEvent>, Long?> {
        val offsets = mutableListOf<Long>()
        val events = mutableListOf<List<StreamEvent>>()
        var totalEvents = 0
        var windowEnd = end
        var reachedStart = false
        var leftover = ByteArray(0)
        while (totalEvents < maxEvents && !reachedStart) {
            val windowStart = maxOf(0L, windowEnd - PAGE_CHUNK_BYTES)
            val lines = splitLogLines(readLogRange(file, windowStart, windowEnd) + leftover, windowStart)
            val complete = if (windowStart == 0L) lines else lines.drop(1)
            for (line in complete.asReversed()) {
                val produced = eventsOfLine(sessionId, String(line.bytes, Charsets.UTF_8))
                offsets += line.offset
                events += produced
                totalEvents += produced.size
                if (totalEvents >= maxEvents) break
            }
            if (totalEvents >= maxEvents) break
            leftover = lines.first().bytes
            if (windowStart == 0L) {
                reachedStart = true
            } else {
                windowEnd = windowStart
            }
        }
        val oldest = offsets.lastOrNull()
        val cursor = if (reachedStart || oldest == 0L) null else oldest
        return events.asReversed().flatten() to cursor
    }

    /** The events one log line reproduces, mirroring [transcript]; odd lines yield none. */
    private fun eventsOfLine(
        sessionId: String,
        line: String,
    ): List<StreamEvent> {
        val e = parse(line) ?: return emptyList()
        return runCatching {
            if (e.str("type") == "user/message") {
                val id = (e["data"] as? JsonObject)?.str("id")
                userText(e)?.let { listOf(StreamEvent.UserText(it, id)) } ?: emptyList()
            } else {
                DshEventMapper.map(sessionId, e)
            }
        }.getOrDefault(emptyList())
    }

    /** Deletes the log and remembers the id, so nothing resumes or re-sends it afterwards. */
    @Synchronized
    fun delete(sessionId: String) {
        deleted += sessionId
        offsets.remove(sessionId)
        synchronized(indexLock) {
            if (index.remove(sessionId) != null) persistIndexLocked()
        }
        fileOf(sessionId)?.delete()
    }

    /**
     * `image` blocks lose their base64 `data` before an event reaches disk (the block and mime stay): a
     * reopened chat never turns stored payloads back into items, so persisting ~1 MB per screenshot only
     * bloated the log that listings and transcripts scan line by line.
     */
    private fun withoutImagePayloads(
        element: JsonElement,
        inImage: Boolean = false,
    ): JsonElement =
        when (element) {
            is JsonArray -> JsonArray(element.map { withoutImagePayloads(it, inImage) })
            is JsonObject -> {
                val image = inImage || (element["type"] as? JsonPrimitive)?.contentOrNull == "image"
                JsonObject(
                    element.entries.associate { (key, value) ->
                        val blanked = image && key == "data" && value is JsonPrimitive
                        key to if (blanked) JsonPrimitive("") else withoutImagePayloads(value, image)
                    },
                )
            }
            else -> element
        }

    private fun parse(line: String) = runCatching { json.parseToJsonElement(line) as? JsonObject }.getOrNull()

    /** The text the user typed: a `user/message` whose source is the user (not a tool or system injection). */
    private fun userText(e: JsonObject): String? {
        val data = e["data"] as? JsonObject ?: return null
        if (((data["source"] as? JsonObject)?.str("kind") ?: "user") != "user") return null
        val text =
            when (val c = data["content"]) {
                is JsonArray ->
                    c.mapNotNull { (it as? JsonObject)?.takeIf { o -> o.str("type") == "text" }?.str("text") }.joinToString("\n")
                is JsonPrimitive -> c.contentOrNull.orEmpty()
                else -> ""
            }
        // The app's own continue prompt is not something the user wrote; the live chat never shows it either.
        return text.takeIf { it.isNotBlank() && !it.startsWith(APP_PROMPT_PREFIX) }
    }

    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

    private companion object {
        val VALID = Regex("[A-Za-z0-9._-]+")
        const val INDEX_FILE = "session-index.json"
        const val INDEX_TMP = "session-index.json.tmp"
        const val PREVIEW_LIMIT = 2048
        const val INDEX_FLUSH_MS = 5_000L
    }
}
