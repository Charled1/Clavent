package dev.clavent.chat

import android.webkit.MimeTypeMap
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

sealed interface ChatItem {
    val key: String

    /** [fast]: the model router sent this turn to Haiku. */
    data class User(
        override val key: String,
        val text: String,
        val attachments: List<String> = emptyList(),
        val fast: Boolean = false,
        /** The engine's id for this message (dsh `user/message` `data.id`, D.13); null until known, or on other engines. */
        val messageId: String? = null,
        /** Sent during a run and not taken by the engine yet (Gece tasarımı A): shown as "Sırada", tap undoes it. */
        val queued: Boolean = false,
        /** Tasarım 5: this message replaced [editedFrom] when the branch was opened ("Düzenlendi", old text on tap). */
        val editedFrom: String? = null,
    ) : ChatItem

    data class Assistant(
        override val key: String,
        val text: String,
        /** Last tool image of the turn (mime to base64), shown under the reply. */
        val image: Pair<String, String>? = null,
        /** Last tool file of the turn (absolute /sdcard path), shown/opened from the reply. */
        val filePath: String? = null,
        val fileMime: String? = null,
        /**
         * Mid-turn status text a tool step followed (inline report 2026-12-10, item 1): rendered muted
         * like a status line, not as the turn's answer. Only a turn segment's last reply stays the answer.
         */
        val interim: Boolean = false,
    ) : ChatItem

    data class Tool(
        override val key: String,
        val name: String,
        val summary: String,
        val result: String? = null,
        val isError: Boolean = false,
        /** Inline image the tool returned (mime to base64), shown in the card. */
        val image: Pair<String, String>? = null,
        /** File the tool wrote (absolute /sdcard path), parsed from its result text. */
        val filePath: String? = null,
        val fileMime: String? = null,
    ) : ChatItem {
        val done get() = result != null
    }

    /**
     * A one-line chat notice. [action] rides along when the notice can be acted on (UX bulgusu 1/5): retry the
     * last user message, open Model services to fix a rejected key, or ask again after an approval expiry
     * ([actionArg] carries the expired approval's title for the last one).
     */
    data class Notice(
        override val key: String,
        val text: String,
        val isError: Boolean = false,
        val action: NoticeAction? = null,
        val actionArg: String? = null,
    ) : ChatItem

    /** E13: what the model thought before a step; shown folded. */
    data class Reasoning(override val key: String, val text: String) : ChatItem

    /** E13: one background job; its card is updated in place when it settles. */
    data class Job(override val key: String, val info: JobInfo) : ChatItem

    /** I/8: the one line a turn that kept a todo list leaves when it ends; tapping shows its steps. */
    data class TaskSummary(
        override val key: String,
        val items: List<Step>,
        val done: Int,
        val total: Int,
        val stopped: Boolean,
        val elapsedMs: Long,
        val needsCheck: Boolean = false,
        /** The agent looked at its own result again before it closed the task (ADR-0082). */
        val checked: Boolean = false,
        /** What it could not confirm, in its own words. */
        val unconfirmed: String? = null,
    ) : ChatItem {
        val kind: SummaryKind get() =
            when {
                stopped -> SummaryKind.STOPPED
                needsCheck -> SummaryKind.CHECK
                done < total -> SummaryKind.PARTIAL
                else -> SummaryKind.DONE
            }
    }
}

/** The action button a [ChatItem.Notice] can carry (UX bulgusu 1/5). */
enum class NoticeAction { RETRY_LAST, OPEN_MODELS, CHANGE_MODEL, REQUEST_AGAIN, OPEN_SKILL_DRAFT, OPEN_GAP, OPEN_TOOL }

/** The text an error notice's retry re-sends: the last user message, or null.
 *  ([Tekrar dene] on the notice; UX bulgusu 1.) */
fun lastUserText(list: List<ChatItem>): String? = list.filterIsInstance<ChatItem.User>().lastOrNull()?.text

/** I/8 (moved from TaskCard.kt with the :chat extraction, G2/A1): one item of the agent's todo list. */
enum class StepState { DONE, ACTIVE, PENDING }

data class Step(val text: String, val state: StepState)

/** How a task ended: every step done, the turn ended with steps left, or the user stopped it. */
enum class SummaryKind { DONE, PARTIAL, STOPPED, CHECK }

/**
 * A tool (or reasoning) step is about to follow: every reply of the current turn so far is interim
 * status text (item 1). Earlier turns keep their settled shape; marking never unmarks.
 */
fun markRepliesInterim(items: List<ChatItem>): List<ChatItem> {
    val start = items.indexOfLast { it is ChatItem.User } + 1
    if (start >= items.size) return items
    return items.mapIndexed { i, item ->
        if (i >= start && item is ChatItem.Assistant && !item.interim) item.copy(interim = true) else item
    }
}

/**
 * At turn end (and on transcript load): in each turn segment every reply but the last is interim.
 * Monotonic — a reply already marked interim (a step followed it live) stays marked even when it
 * ends up the segment's last, e.g. a turn stopped right after a tool call.
 */
fun markInterimReplies(items: List<ChatItem>): List<ChatItem> {
    val interimIndexes = HashSet<Int>()
    var segment: MutableList<Int> = mutableListOf()

    fun flush() {
        segment.dropLast(1).forEach(interimIndexes::add)
        segment = mutableListOf()
    }
    items.forEachIndexed { i, item ->
        when (item) {
            is ChatItem.User -> flush()
            is ChatItem.Assistant -> segment.add(i)
            else -> Unit
        }
    }
    flush()
    if (interimIndexes.isEmpty()) return items
    return items.mapIndexed { i, item ->
        if (i in interimIndexes && item is ChatItem.Assistant && !item.interim) item.copy(interim = true) else item
    }
}

/**
 * The file a tool result reports ("Wrote /sdcard/…" is the forge tools'
 * format), as path to mime type; null when the text names no known file.
 * Common media/document/text extensions resolve from the built-in table;
 * anything else falls back to the system-wide [MimeTypeMap]
 * so new file kinds get a tappable card without editing this list.
 */
fun toolFileFromText(text: String): Pair<String, String>? {
    val path =
        Regex("/sdcard/[^\\s()\\[\\]\"']+").find(text)?.value?.trimEnd('.', ',') ?: return null
    val ext = path.substringAfterLast('.', "").lowercase()
    if (ext.isEmpty() || ext == path) return null
    val mime =
        BUILTIN_FILE_MIME[ext]
            ?: runCatching { MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) }.getOrNull()
            ?: return null
    return path to mime
}

private val BUILTIN_FILE_MIME =
    mapOf(
        "png" to "image/png",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "webp" to "image/webp",
        "gif" to "image/gif",
        "mp4" to "video/mp4",
        "webm" to "video/webm",
        "mov" to "video/quicktime",
        "pdf" to "application/pdf",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "zip" to "application/zip",
        "tar" to "application/x-tar",
        "txt" to "text/plain",
        "log" to "text/plain",
        "md" to "text/markdown",
        "json" to "application/json",
        "csv" to "text/csv",
    )

/** Tools whose result writes a file worth opening from chat (others mention paths in prose). */
val MEDIA_FILE_TOOLS =
    setOf(
        "image_transform",
        "image_chart",
        "doc_create",
        "document_create",
        "media_end_save",
        "media_generate_image",
        "media_generate_video",
        "media_video_status",
        "archive_create",
        "archive_extract",
        "video_assemble",
        "diff_apply",
        "file_write",
    )

/** E13: puts [info] on the card of the same job, or appends a new card (also for a job first seen settled). */
fun upsertJob(
    items: List<ChatItem>,
    info: JobInfo,
    newKey: () -> String,
): List<ChatItem> {
    val i = items.indexOfFirst { it is ChatItem.Job && it.info.id == info.id }
    if (i < 0) return items + ChatItem.Job(newKey(), info)
    return items.toMutableList().also { it[i] = (it[i] as ChatItem.Job).copy(info = info) }
}

/** E13: the jobs of this chat still running. */
fun runningJobs(items: List<ChatItem>): List<JobInfo> = items.mapNotNull { (it as? ChatItem.Job)?.info?.takeIf { j -> j.running } }

/**
 * Puts the engine's message [id] on the first user row without one after the last row that has one (rows are added in
 * send order, ids arrive in that order). Unchanged when the id is already there or no row is waiting.
 */
fun assignMessageId(
    items: List<ChatItem>,
    id: String,
): List<ChatItem> {
    if (items.any { it is ChatItem.User && it.messageId == id }) return items
    val lastWithId = items.indexOfLast { it is ChatItem.User && it.messageId != null }
    val at =
        (lastWithId + 1 until items.size).firstOrNull {
            (items[it] as? ChatItem.User)?.messageId == null && items[it] is ChatItem.User
        }
    if (at == null) return items
    return items.toMutableList().also { it[at] = (it[at] as ChatItem.User).copy(messageId = id) }
}

/** The message with engine id [id] was taken by the engine: it no longer waits. */
fun markDelivered(
    items: List<ChatItem>,
    id: String,
): List<ChatItem> =
    if (items.none { it is ChatItem.User && it.queued && it.messageId == id }) {
        items
    } else {
        items.map { if (it is ChatItem.User && it.messageId == id) it.copy(queued = false) else it }
    }

/** The turn ended or was stopped: nothing waits any more. */
fun clearQueued(items: List<ChatItem>): List<ChatItem> =
    if (items.none { it is ChatItem.User && it.queued }) {
        items
    } else {
        items.map { if (it is ChatItem.User && it.queued) it.copy(queued = false) else it }
    }

/** An undone waiting message leaves the chat. */
fun removeUser(
    items: List<ChatItem>,
    key: String,
): List<ChatItem> = items.filterNot { it is ChatItem.User && it.key == key }

/** Only a message the engine knows by id can start a branch (D.13). */
fun canBranch(item: ChatItem.User): Boolean = item.messageId != null

/**
 * Turn-end promotion of the last tool image/file onto the final reply: a media tool's file
 * wins; otherwise the /sdcard path named in the reply itself is attached when [fileExists]
 * confirms it (the file may have been written without a media tool — device report
 * 2026-12-13). Earlier turns are untouched; no assistant in the turn, no change.
 */
fun promoteLastToolMediaToReply(
    items: List<ChatItem>,
    fileExists: (String) -> Boolean,
): List<ChatItem> {
    val turnStart = items.indexOfLast { it is ChatItem.User }.let { if (it < 0) 0 else it + 1 }
    val assistantIdx = items.indexOfLast { it is ChatItem.Assistant }
    val assistant = items.getOrNull(assistantIdx) as? ChatItem.Assistant
    val media = lastMediaTool(items, turnStart)
    val file = if (media == null) replyFile(assistant, fileExists) else null
    return when {
        assistant == null || assistantIdx < turnStart -> items
        media != null ->
            if (assistant.image == media.image && assistant.filePath == media.filePath) {
                items
            } else {
                withAssistant(items, assistant) {
                    it.copy(image = media.image, filePath = media.filePath, fileMime = media.fileMime)
                }
            }
        file != null ->
            if (assistant.filePath == file.first && assistant.fileMime == file.second) {
                items
            } else {
                withAssistant(items, assistant) {
                    it.copy(filePath = file.first, fileMime = file.second)
                }
            }
        else -> items
    }
}

/** The turn's last tool step carrying an image or a promoted file, or null. */
private fun lastMediaTool(
    items: List<ChatItem>,
    turnStart: Int,
): ChatItem.Tool? =
    items.drop(turnStart).filterIsInstance<ChatItem.Tool>()
        .lastOrNull { it.image != null || (it.name in MEDIA_FILE_TOOLS && it.filePath != null) }

/** The existing /sdcard file named in [assistant]'s reply text, or null. */
private fun replyFile(
    assistant: ChatItem.Assistant?,
    fileExists: (String) -> Boolean,
): Pair<String, String>? = assistant?.let { toolFileFromText(it.text)?.takeIf { file -> fileExists(file.first) } }

/** [items] with [assistant] (by key) replaced by [transform]'s result. */
private fun withAssistant(
    items: List<ChatItem>,
    assistant: ChatItem.Assistant,
    transform: (ChatItem.Assistant) -> ChatItem.Assistant,
): List<ChatItem> = items.map { if (it is ChatItem.Assistant && it.key == assistant.key) transform(it) else it }

/** E13: one background job as the chat shows it. [status]: running, stopping, completed, failed or killed. */
data class JobInfo(
    val id: String,
    val kind: String,
    val label: String,
    val startedAt: Long,
    val status: String,
    val finishedAt: Long?,
    val detail: String?,
) {
    val running get() = status == RUNNING || status == STOPPING

    companion object {
        const val RUNNING = "running"
        const val STOPPING = "stopping"

        /** A job saved as running in a reopened chat, until the engine says otherwise. */
        const val UNKNOWN = "unknown"
    }
}

/** Events parsed from one line of `claude -p --output-format stream-json --verbose`. */
sealed interface StreamEvent {
    data class Init(
        val sessionId: String,
        val slashCommands: List<String> = emptyList(),
        val mcpServers: List<Pair<String, String>> = emptyList(),
    ) : StreamEvent

    /** User-typed text; only present in saved transcripts (history), not in the live stream. */
    data class UserText(val text: String, val id: String? = null) : StreamEvent

    /** dsh accepted a prompt sent from this chat and named it [id] (D.13): it belongs to the oldest user row without one. */
    data class UserMessageId(val id: String) : StreamEvent

    /** The engine took the message with this id into the running turn (dsh `user/message`). */
    data class UserDelivered(val id: String) : StreamEvent

    data class Text(val text: String) : StreamEvent

    /** A piece of the reply being written right now (`--include-partial-messages`); the full [Text] follows. */
    data class Delta(val text: String) : StreamEvent

    data class ToolUse(val id: String, val name: String, val summary: String) : StreamEvent

    data class ToolResult(
        val toolUseId: String,
        val text: String,
        val isError: Boolean,
        /** First inline image block of the result (mime to base64), if the engine sent one. */
        val image: Pair<String, String>? = null,
    ) : StreamEvent

    /** E13: what the model thought before this step (dsh reasoning part). Never logged. */
    data class Reasoning(val text: String) : StreamEvent

    /** E13: the engine entered or left plan mode (dsh plan/mode). */
    data class PlanMode(val active: Boolean) : StreamEvent

    /** E13: a background job started or finished (dsh job/registered, job/settled). */
    data class Job(val info: JobInfo) : StreamEvent

    /** The engine retries the provider call (`llm/retry`); shown as "retrying (n/max)". */
    data class Retrying(
        val attempt: Int,
        val maxAttempts: Int,
        val delayMs: Long? = null,
    ) : StreamEvent

    /**
     * How far the turn is: [steps] answers of the model so far. A call made again with the same words counts in [again];
     * [tool] is the one repeated most, [times] how often it was called. Nothing stops by itself for it.
     */
    data class Pace(
        val steps: Int,
        val again: Int = 0,
        val tool: String = "",
        val times: Int = 0,
    ) : StreamEvent

    /** The agent's todo list (dsh `todo/write`): [done] of [total] items finished; total 0 = no list. [items]: the list itself (I/8). */
    data class Steps(
        val done: Int,
        val total: Int,
        val items: List<Step> = emptyList(),
        val replanning: Boolean = false,
        val revision: Int = 0,
    ) : StreamEvent

    /** [models]: the models that worked on the turn (from `modelUsage`), for the diagnostics log. [tokens]:
     *  input+output+cache tokens of the turn (from `usage`), for the usage meter (M-8). */
    data class Done(
        val sessionId: String?,
        val isError: Boolean,
        val text: String?,
        val costUsd: Double?,
        val models: List<String> = emptyList(),
        val tokens: Long = 0,
        /** Why the app ended the turn itself (a string resource), shown instead of [text]; null for the engine's own end. */
        val failure: Int? = null,
    ) : StreamEvent
}

object StreamParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(line: String): List<StreamEvent> {
        val obj = runCatching { json.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: return emptyList()
        return when (obj.str("type")) {
            "system" ->
                if (obj.str("subtype") == "init") {
                    listOfNotNull(
                        obj.str("session_id")?.let { id ->
                            StreamEvent.Init(
                                id,
                                (obj["slash_commands"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                                (obj["mcp_servers"] as? JsonArray)?.filterIsInstance<JsonObject>()?.map {
                                    it.str("name").orEmpty() to it.str("status").orEmpty()
                                }.orEmpty(),
                            )
                        },
                    )
                } else {
                    emptyList()
                }
            "assistant" ->
                content(obj).mapNotNull { block ->
                    when (block.str("type")) {
                        "text" -> block.str("text")?.takeIf { it.isNotBlank() }?.let { StreamEvent.Text(it) }
                        "tool_use" ->
                            StreamEvent.ToolUse(
                                block.str("id").orEmpty(),
                                block.str("name").orEmpty(),
                                summarize(block["input"] as? JsonObject),
                            )
                        else -> null
                    }
                }
            "user" -> {
                if ((obj["isMeta"] as? JsonPrimitive)?.booleanOrNull == true) return emptyList()
                val raw = (obj["message"] as? JsonObject)?.get("content")
                if (raw is JsonPrimitive) return listOfNotNull(raw.contentOrNull?.takeIf(::isTypedText)?.let { StreamEvent.UserText(it) })
                content(obj).mapNotNull { block ->
                    when (block.str("type")) {
                        "tool_result" ->
                            StreamEvent.ToolResult(
                                block.str("tool_use_id").orEmpty(),
                                resultText(block["content"]),
                                (block["is_error"] as? JsonPrimitive)?.booleanOrNull == true,
                            )
                        "text" -> block.str("text")?.takeIf(::isTypedText)?.let { StreamEvent.UserText(it) }
                        else -> null
                    }
                }
            }
            "result" ->
                listOf(
                    StreamEvent.Done(
                        obj.str("session_id"),
                        (obj["is_error"] as? JsonPrimitive)?.booleanOrNull == true || obj.str("subtype")?.startsWith("error") == true,
                        obj.str("result"),
                        (obj["total_cost_usd"] as? JsonPrimitive)?.doubleOrNull,
                        (obj["modelUsage"] as? JsonObject)?.keys?.toList().orEmpty(),
                        tokensOf(obj["usage"] as? JsonObject),
                    ),
                )
            "stream_event" -> {
                // Sub-agent output is shown through its tool step, not typed into the main reply.
                if (obj["parent_tool_use_id"] is JsonObject || obj.str("parent_tool_use_id") != null) return emptyList()
                val event = obj["event"] as? JsonObject ?: return emptyList()
                val delta = event["delta"] as? JsonObject
                if (event.str("type") == "content_block_delta" && delta?.str("type") == "text_delta") {
                    listOfNotNull(delta.str("text")?.takeIf { it.isNotEmpty() }?.let { StreamEvent.Delta(it) })
                } else {
                    emptyList()
                }
            }
            else -> emptyList()
        }
    }

    /** Stops the turn in progress without ending the process, so the next message does not wait for a restart. */
    fun interrupt(requestId: String): String =
        buildJsonObject {
            put("type", "control_request")
            put("request_id", requestId)
            putJsonObject("request") { put("subtype", "interrupt") }
        }.toString()

    /** A user turn for `--input-format stream-json`: text plus optional base64 images. */
    fun userMessage(
        text: String,
        images: List<Pair<String, String>> = emptyList(),
    ): String =
        buildJsonObject {
            put("type", "user")
            putJsonObject("message") {
                put("role", "user")
                put(
                    "content",
                    buildJsonArray {
                        images.forEach { (mime, data) ->
                            add(
                                buildJsonObject {
                                    put("type", "image")
                                    putJsonObject("source") {
                                        put("type", "base64")
                                        put("media_type", mime)
                                        put("data", data)
                                    }
                                },
                            )
                        }
                        add(
                            buildJsonObject {
                                put("type", "text")
                                put("text", text)
                            },
                        )
                    },
                )
            }
        }.toString()

    /** Switches the model of a running `claude -p` process for the next turns; null = back to the account default. */
    fun setModel(
        requestId: String,
        model: String?,
    ): String =
        buildJsonObject {
            put("type", "control_request")
            put("request_id", requestId)
            putJsonObject("request") {
                put("subtype", "set_model")
                if (model != null) put("model", model)
            }
        }.toString()

    /** Transcripts also hold command echoes and system reminders that the user never typed. */
    private fun isTypedText(text: String) = text.isNotBlank() && !text.startsWith("<") && !text.startsWith("Caveat:")

    private fun content(obj: JsonObject): List<JsonObject> = ((obj["message"] as? JsonObject)?.get("content") as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

    private fun resultText(content: JsonElement?): String =
        when (content) {
            is JsonPrimitive -> content.contentOrNull.orEmpty()
            is JsonArray ->
                content.filterIsInstance<JsonObject>().joinToString("\n") { b ->
                    if (b.str("type") == "image") "[image]" else b.str("text").orEmpty()
                }
            else -> ""
        }

    /** One readable line for a tool card: the most telling argument first. */
    fun summarize(input: JsonObject?): String {
        if (input == null || input.isEmpty()) return ""
        (input["steps"] as? JsonArray)?.let { return stepNames(it).let { n -> if (n.isEmpty()) "" else "steps: $n" } }
        (input["todos"] as? JsonArray)?.let { list -> return list.filterIsInstance<JsonObject>().mapNotNull { it.str("content") }.joinToString(" › ").replace('\n', ' ').take(160) }
        val preferred =
            listOf(
                "command",
                "uri",
                "text",
                "node",
                "file_path",
                "url",
                "pattern",
                "query",
                "name",
                "package",
                "key",
                "direction",
                "description",
            )
        val key = preferred.firstOrNull { it in input } ?: input.keys.first()
        val value = (input[key] as? JsonPrimitive)?.contentOrNull ?: input[key].toString()
        return "$key: ${value.replace('\n', ' ').take(160)}"
    }

    /** What each step of a screen series was about: the app, the element or the text; a bare scroll has nothing to name. */
    private fun stepNames(steps: JsonArray): String =
        steps.filterIsInstance<JsonObject>()
            .mapNotNull { s -> listOf("app", "target", "value", "key").firstNotNullOfOrNull { s.str(it) }?.replace('\n', ' ')?.trim()?.ifEmpty { null } }
            .joinToString(" › ").take(160)

    /** Input+output+cache tokens of a turn; the quota-relevant number (M-8). */
    private fun tokensOf(usage: JsonObject?): Long = usage?.entries?.sumOf { (it.value as? JsonPrimitive)?.longOrNull ?: 0L } ?: 0L

    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
}

/** The steps the bubble shows: those of the first working chat that has a list. Pairs are (busy, steps). */
fun activeSteps(runs: List<Pair<Boolean, StreamEvent.Steps?>>): StreamEvent.Steps? = runs.firstOrNull { (busy, steps) -> busy && steps != null }?.second

/**
 * Whether a stopped turn gets the M-10 one-line wrap-up turn. Not on dsh (OpenCode audit P0.1): Stop there ends the
 * engine, so a wrap-up restarted it, ran the model again after the user asked it to stop and showed the internal
 * prompt as a user message; the next message resumes the session anyway.
 */
fun wrapsUpAfterStop(
    dsh: Boolean,
    hadActivity: Boolean,
): Boolean = !dsh && hadActivity

/**
 * The reply a finished turn announces (G1/D5): a stopped turn announces nothing, and its
 * streamed text ([lastReplyText]) is dropped with it — otherwise the next tool-only turn,
 * whose Done carries no text, would replay the stopped turn's words as its own reply.
 * Unstopped turns keep the Done-text, falling back to the streamed text (OpenCode Dones
 * often carry none).
 */
fun turnReply(
    doneText: String?,
    lastReplyText: String?,
    stopped: Boolean,
): String = if (stopped) "" else (doneText ?: lastReplyText).orEmpty()

/**
 * Next follow state from a scroll snapshot (G1/D7): only a user scroll updates it —
 * the scroll-down button's own animation emits scrolling=true with more=true on the
 * way down and used to switch follow straight back off.
 */
fun followAfterScrollEvent(
    programmatic: Boolean,
    scrolling: Boolean,
    canScrollForward: Boolean,
    currentFollow: Boolean,
): Boolean = if (scrolling && !programmatic) !canScrollForward else currentFollow

/** One trace per turn: a message steered into a running turn joins its open trace (OpenCode audit P1.11). */
fun opensTrace(openTrace: String?): Boolean = openTrace == null

/** The draft [tool] saved, when it is a finished `skill_propose` step: its result names it ("Draft \"x\" saved"). */
fun skillProposeDraftName(tool: ChatItem.Tool): String? =
    if (tool.name.substringAfterLast("__") != "skill_propose" || !tool.done || tool.isError) {
        null
    } else {
        DRAFT_SAVED.find(tool.result.orEmpty())?.groupValues?.get(1)?.takeIf(String::isNotBlank)
            ?: tool.summary.removePrefix("name: ").takeIf { it.isNotBlank() && it != tool.summary }
    }

/** The drafts saved by the last turn in [items] (after its last user row), once each, for the chat notices. */
fun skillDraftsSavedInLastTurn(items: List<ChatItem>): List<String> {
    val start = items.indexOfLast { it is ChatItem.User } + 1
    return items.drop(start).filterIsInstance<ChatItem.Tool>().mapNotNull(::skillProposeDraftName).distinct()
}

/** The entries of the book of gaps (ADR-0108) the last turn in [items] wrote, as id to name: task_abort's answer names them. */
fun gapsWrittenInLastTurn(items: List<ChatItem>): List<Pair<String, String>> {
    val start = items.indexOfLast { it is ChatItem.User } + 1
    return items.drop(start).filterIsInstance<ChatItem.Tool>()
        .filter { it.name == "task_abort" && it.done && !it.isError }
        .mapNotNull { GAP_WRITTEN.find(it.result.orEmpty()) }
        .map { it.groupValues[2] to it.groupValues[1] }
        .distinct()
}

/** The tools of its own (ADR-0109) the agent put in front of the user in the last turn of [items], as id to name. */
fun toolsProposedInLastTurn(items: List<ChatItem>): List<Pair<String, String>> {
    val start = items.indexOfLast { it is ChatItem.User } + 1
    return items.drop(start).filterIsInstance<ChatItem.Tool>()
        .filter { it.name.substringAfterLast("__") == "own_tool_propose" && it.done && !it.isError }
        .mapNotNull { TOOL_WAITS.find(it.result.orEmpty()) }
        .map { it.groupValues[2] to it.groupValues[1] }
        .distinct()
}

private val TOOL_WAITS = Regex(""""(.+)" \(id ([a-z0-9-]+)\) now waits""")

private val GAP_WRITTEN = Regex("""book of gaps: "(.+)" \(([0-9a-f]{12})\)""")

private val DRAFT_SAVED = Regex("""Draft "([^"]+)" saved""")
