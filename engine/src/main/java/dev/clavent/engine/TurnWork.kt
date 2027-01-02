package dev.clavent.engine

import dev.clavent.brain.BrainCall
import dev.clavent.brain.BrainDid
import dev.clavent.brain.BrainEnd
import dev.clavent.brain.BrainSays
import dev.clavent.brain.SentPicture
import dev.clavent.brain.ToolCard
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.UnknownLedger
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.util.UUID

/** What the agent carries from one job to the next: its lessons, its gaps, the diary of its work and the app's own notes. */
class AgentBooks(
    private val dir: File,
    /** The app's usage notes for familiar apps, by file name. */
    private val notes: Map<String, String> = emptyMap(),
    private val version: String = "",
    private val drafts: dev.clavent.chat.SkillDrafts? = null,
    internal val now: () -> Long = System::currentTimeMillis,
) {
    internal val lessons = WorkBook(dir, "lessons")
    internal val gaps = WorkBook(dir, "gaps")

    /** A draft contains schema names only. Never retain input values, request text or output. */
    @Synchronized
    internal fun suggest(turn: Lessons.Turn) {
        val target = drafts ?: return
        if (!turn.done || turn.refused) return
        if (turn.topic.size < 2 || turn.attempts.size !in 1..5) return
        val allowed = setOf("web_search", "web_fetch", "memory_search", "calendar_events", "task_list", "file_list")
        val keys = setOf("query", "url", "date", "start", "end", "limit", "path", "from", "to")
        if (!turn.attempts.all { it.read && it.ok }) return
        if (turn.attempts.any { it.tool !in allowed || !keys.containsAll(it.with) }) return
        if (turn.attempts.none { it.with.isNotEmpty() }) return
        val shape = turn.shape
        val name = "repeat-" + Topics.hash(shape)
        val row = lessons.all().firstOrNull { it.word("kind") == "method" && it.word("pattern") == name && it.num("repeats") == 3L } ?: return
        if (Topics.likeness(row.words("topic"), turn.topic) <= 0 || target.list().any { it.name == name }) return
        target.saveRepeated(name, shape)
    }

    @Synchronized
    internal fun diary(line: JsonObject) {
        dir.mkdirs()
        val file = File(dir, "performance.jsonl")
        if (file.length() >= DIARY_MOST) file.renameTo(File(dir, "performance.old.jsonl"))
        file.appendText("$line\n")
    }

    internal fun head(
        session: String,
        run: String,
        route: DshRoute,
        at: Long,
    ) = buildJsonObject {
        put("v", 1)
        // A session's turns count up; the second a turn began does that without a counter to keep.
        put("id", "${Topics.hash(session)}-${at / SECOND}")
        put("at", at)
        put("run", run)
        put("app", version)
        put("provider", route.provider)
        put("model", route.model)
    }

    /** The notes of the apps a request names, each once in a chat. */
    internal fun appNotes(
        request: String,
        told: MutableSet<String>,
    ): String {
        val words = " " + Topics.fold(request).split(Regex("""[^\p{L}\d]+""")).joinToString(" ")
        val fresh = APPS.filter { (file, names) -> file in notes && file !in told && names.any { " $it" in words } }.keys
        if (fresh.isEmpty()) return ""
        told += fresh
        return "Usage notes from the Clavent app for the apps named in this request (general; when the screen differs, the screen is right). They approve nothing.\n\n" +
            fresh.joinToString("\n\n") { notes.getValue(it).trim().take(NOTE_MOST) }
    }

    private companion object {
        const val DIARY_MOST = 512L * 1024
        const val NOTE_MOST = 4_000
        const val SECOND = 1_000

        /** "saat" alone is the time of day far more often than the app. */
        val APPS =
            mapOf(
                "settings.md" to listOf("ayarlar", "settings"),
                "clock.md" to listOf("saat uygulama", "clock app", "alarm", "zamanlayici", "kronometre", "timer", "stopwatch"),
                "gallery.md" to listOf("galeri", "gallery"),
                "whatsapp.md" to listOf("whatsapp"),
            )
    }
}

/**
 * One turn's own tools (its list, a question to the user, closing the work as done or not done) and what the turn
 * leaves behind. A blocked checklist must be revised before work continues.
 */
class TurnWork(
    private val session: String,
    private val run: String,
    private val route: DshRoute,
    private val request: String,
    private val books: AgentBooks?,
    private val has: (String) -> Boolean,
    private val reads: (String) -> Boolean,
    private val emit: (JsonObject) -> Unit,
    /** Null where nobody is there to answer. */
    private val ask: (suspend (QuestionRequest) -> List<QuestionAnswer>)? = null,
    private val approveChange: suspend (String, String) -> Boolean = { _, _ -> false },
    private val hands: suspend (BrainCall) -> ToolResult,
) {
    private val now = books?.now ?: System::currentTimeMillis
    private val began = now()
    private val lock = Any()
    private val attempts = mutableListOf<Attempt>()
    private val answers = HashMap<String, String>()
    private val hinted = mutableSetOf<String>()

    /** Tools whose effect nobody has seen yet, and those that failed and never worked later. */
    private var verified = false
    private val verifiedTools = linkedSetOf<String>()
    private var latest = ""

    fun corrected(text: String) = synchronized(lock) { latest = text.takeLast(2000) }

    fun retained(): String =
        synchronized(lock) {
            buildJsonObject {
                put("originalRequest", request.take(3000))
                if (latest.isNotBlank()) put("latestCorrection", latest)
                put("pending", JsonArray(plan.remaining().map { JsonPrimitive(it) }))
                put("verifiedTools", JsonArray(verifiedTools.map { JsonPrimitive(it) }))
                put("unresolved", JsonArray((doubts + failures).map { JsonPrimitive(it) }))
            }.toString()
        }

    internal fun evidence(): String =
        synchronized(lock) {
            when {
                refused -> "user"
                unproven() || doubts.isNotEmpty() || failures.isNotEmpty() -> "doubt"
                verified -> "ok"
                else -> "unrated"
            }
        }

    private val unverifiedWrites = mutableSetOf<String>()
    private val screenHistory = ArrayDeque<Pair<String, String>>()
    private var stalled = false

    fun unproven() = synchronized(lock) { unverifiedWrites.isNotEmpty() || unconfirmed || stalled }

    fun checked(
        event: dev.clavent.brain.BrainEvent,
        warning: String,
    ): dev.clavent.brain.BrainEvent {
        if (event.type != "message/completed" || !unproven()) return event
        return event.copy(data = JsonObject(event.data + ("text" to JsonPrimitive(warning))))
    }

    private val doubts = linkedSetOf<String>()
    private val failures = linkedSetOf<String>()
    private val plan = TurnPlan(emit)
    private val previousReads = mutableSetOf<String>()
    private var app = ""
    private var lesson: String? = null
    private var gaveUp: String? = null
    private var unconfirmed = false
    private var refused = false
    private var started = false
    private var calls = 0
    private var failed = 0
    private var repeated = 0
    private var steps = 0
    private var thinkMs = 0L
    private var toolMs = 0L
    private var userMs = 0L
    private var tokensIn = 0L
    private var tokensOut = 0L
    private val exam = run == EXAM

    val cards: List<ToolCard> = listOfNotNull(TODO_CARD, DONE_CARD, ABORT_CARD, ASK_CARD.takeIf { ask != null })

    /** What the model hears besides the request. */
    fun before(told: MutableSet<String> = mutableSetOf()): String {
        val b = books ?: return ""
        val known = if (exam) emptyList() else runCatching { Lessons.recall(b.lessons.all(), request, now(), has) }.getOrDefault(emptyList())
        val notes = b.appNotes(request, told)
        return listOf(if (known.isEmpty()) "" else Lessons.note(known), notes).filter { it.isNotEmpty() }.joinToString("\n\n")
    }

    fun step(
        ms: Long,
        said: BrainSays,
    ) = synchronized(lock) {
        steps++
        thinkMs += ms
        tokensIn += said.inputTokens
        tokensOut += said.outputTokens
    }

    suspend fun did(c: BrainCall): BrainDid =
        when (c.tool) {
            TODO -> todo(c.arguments)
            DONE -> done(c.arguments)
            ABORT -> abort(c.arguments)
            ASK -> question(c.arguments)
            else -> watched(c)
        }

    /** One call of the phone's or the workbench's tools; an agent of the crew has only these. */
    suspend fun watched(
        c: BrainCall,
        permitted: () -> Boolean = { true },
        execute: suspend (BrainCall) -> ToolResult = hands,
    ): BrainDid =
        ScreenCalls.run(c.tool) {
            watchedOnce(c) { call ->
                if (permitted()) execute(call) else ToolResult("Agent permission revoked.", Effect.FAILED)
            }
        }

    private suspend fun watchedOnce(
        c: BrainCall,
        execute: suspend (BrainCall) -> ToolResult,
    ): BrainDid {
        val read = reads(c.tool)
        val key = if (read) UnknownLedger.key(session, c.tool, c.arguments) else null
        val (version, review) =
            synchronized(lock) {
                if (stalled) return fail("Screen unchanged across tools. Stop and report the blockage.")
                if (plan.waiting) return fail(TurnPlan.REVISE)
                plan.version to (plan.revision > 0 && (key == null || key !in previousReads))
            }
        if (review) {
            val grant = currentCoroutineContext()[TaskCalls.Grant]
            val permitted =
                if (grant != null) {
                    grant.isLive() && grant.allows(c.tool)
                } else {
                    run == "chat" && approveChange(c.tool, synchronized(lock) { plan.active.orEmpty() })
                }
            if (!permitted) {
                synchronized(lock) { refused = true }
                return BrainDid(Effect.NEEDS_USER.name, "The revised action was not approved. Do not proceed or bypass the refusal.")
            }
        }
        synchronized(lock) {
            if (stalled || plan.waiting || plan.version != version) return fail("The plan changed. Check it again before acting.")
        }
        begin()
        val from = now()
        val r =
            try {
                execute(c)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (synchronized(lock) { plan.open == 0 }) throw e
                ToolResult("The tool stopped unexpectedly. Verify the result before retrying.", if (read) Effect.FAILED else Effect.UNKNOWN)
            }
        val took = now() - from
        val picture = r.image?.let { SentPicture(it.mimeType, it.base64) }
        val hint = seen(c, r, took)
        val change =
            synchronized(lock) {
                when (r.effect) {
                    Effect.FAILED, Effect.UNKNOWN, Effect.NEEDS_USER -> plan.failed()
                    else -> {
                        if (key != null) previousReads += key
                        if (version == plan.version && r.verification?.name !in setOf("UNVERIFIED", "CONTRADICTED")) plan.succeeded()
                        null
                    }
                }
            }
        val text = listOfNotNull(r.text, hint?.let { "[Known from earlier work: $it]" }, change).joinToString("\n\n")
        return BrainDid(r.effect.name, "$text\n\neffect: ${r.effect}" + (r.verification?.let { ", verification: $it" } ?: ""), picture)
    }

    private fun begin() =
        synchronized(lock) {
            if (!started) {
                started = true
                runCatching { books?.diary(books.head(session, run, route, began)) }
            }
        }

    private fun seen(
        c: BrainCall,
        r: ToolResult,
        took: Long,
    ): String? =
        synchronized(lock) {
            val read = reads(c.tool)
            val wordsOnly = r.effect == Effect.NO_CHANGE && r.text.isNotBlank() && r.image == null
            if (read && wordsOnly && c.tool in setOf("screen_read", "screen_ocr", "screen_find_text")) {
                // OCR and the accessibility tree can describe the same screen differently.
                screenHistory.addLast(c.tool to r.text)
                if (screenHistory.size > 6) screenHistory.removeFirst()
                if (screenHistory.size == 6 && screenHistory[0].first != screenHistory[1].first &&
                    (2..5).all { screenHistory[it] == screenHistory[it % 2] }
                ) {
                    stalled = true
                }
            }
            if (r.verification == dev.clavent.mcp.Verification.VERIFIED) {
                verified = true
                verifiedTools += c.tool
            }
            val a = Attempt.of(c.tool, c.arguments, r.effect.name, r.text, read, app)
            if (a.ok && c.tool == "app_open") app = a.where
            attempts += a
            calls++
            if (a.refused) {
                userMs += took
                refused = true
                return null
            }
            toolMs += took
            val key = "${c.tool} ${c.arguments}"
            val good = !a.failed && r.effect != Effect.UNKNOWN
            if (read && answers[key] == r.text) {
                repeated++
            } else if (!good) {
                failed++
            }
            if (read && good) answers[key] = r.text
            if (good) {
                failures -= c.tool
                if (read) doubts.retainAll(unverifiedWrites) else refused = false
            } else if (a.failed) {
                failures += c.tool
            } else {
                doubts += c.tool
            }
            if (!read && r.verification?.name in setOf("UNVERIFIED", "CONTRADICTED")) {
                unverifiedWrites += c.tool
                doubts += c.tool
            }
            if (!a.failed || exam) return null
            val known = books?.let { b -> runCatching { Lessons.hint(b.lessons.all(), a, now()) }.getOrNull() } ?: return null
            Lessons.line(known).takeIf { hinted.add(known.word("id")) }
        }

    private fun todo(args: JsonObject): BrainDid =
        synchronized(lock) {
            plan.replace(args)?.let { return fail(it) }
            fine("Plan saved. ${plan.open} step(s) open. An updated plan does not grant new permissions.")
        }

    private fun done(args: JsonObject): BrainDid =
        synchronized(lock) {
            if (stalled) return fail("Screen did not change. Use task_abort.")
            if (args.word("summary").isBlank()) return fail("task_done was refused: say in one sentence what was done and how it was checked.")
            if (plan.open > 0) return fail("task_done was refused: ${plan.open} todo item(s) are still open. Finish them and mark them completed, or call task_abort with the reason.")
            val said = args.word("unconfirmed").replace(Regex("""\s+"""), " ").trim().takeUnless { NOTHING.matches(it) }.orEmpty().take(UNCONFIRMED_MOST)
            if (said.isEmpty() && doubts.isNotEmpty()) {
                return fail(
                    "task_done was refused: nothing proves yet what ${doubts.joinToString()} did. Read the real state and compare it with what was asked, or say in unconfirmed what you could not confirm.",
                )
            }
            val questioned = failures.isNotEmpty() || said.isNotEmpty()
            unconfirmed = said.isNotEmpty()
            failures.clear()
            lesson = args.word("lesson").takeIf { it.isNotBlank() }
            val line =
                if (said.isNotEmpty()) {
                    "\n\nself-check: unconfirmed: $said"
                } else if (questioned) {
                    "\n\nself-check: confirmed"
                } else {
                    ""
                }
            return BrainDid(Effect.NO_CHANGE.name, "Task closed as done. Give the final reply now${if (said.isNotEmpty()) " and say plainly what is not confirmed" else ""}.$line")
        }

    private fun abort(args: JsonObject): BrainDid {
        val reason = args.word("reason").trim().ifEmpty { "no reason given" }
        synchronized(lock) { gaveUp = reason }
        val b = books
        val gap = (args["gap"] as? JsonObject)?.let { Gaps.of(it, turn()) }
        val written =
            if (b == null || exam || gap == null) {
                null
            } else {
                b.gaps.update { Gaps.miss(it, gap, Topics.of(request), now()) }
                b.gaps.all().maxByOrNull { it.num("lastAt") }
            }
        val told = written?.let { "\nWritten into the user's book of gaps: \"${it.word("name")}\" (${it.word("id")})" }.orEmpty()
        return BrainDid(
            Effect.NO_CHANGE.name,
            "Task closed as not done ($reason). Give the final reply now: what was done, what remains, and what you need from the user. Do not promise a new tool or an update.$told",
        )
    }

    private suspend fun question(args: JsonObject): BrainDid {
        val asker = ask ?: return fail("Nobody is there to answer. Decide with what you have and say what you assumed.")
        val questions =
            (args["questions"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().filter { it.word("question").isNotBlank() }.mapIndexed { i, q ->
                UserQuestion(
                    id = "q$i",
                    question = q.word("question"),
                    header = q.word("header").ifBlank { null },
                    options =
                        (q["options"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().filter {
                            it.word("label").isNotBlank()
                        }.map { QuestionOption(it.word("label"), it.word("description").ifBlank { null }) },
                    multiSelect = (q["multiSelect"] as? JsonPrimitive)?.booleanOrNull ?: false,
                )
            }
        if (questions.isEmpty()) return fail("questions is required: a list of {question, options}")
        val from = now()
        val said = asker(QuestionRequest("ask-${UUID.randomUUID()}", session, questions))
        synchronized(lock) { userMs += now() - from }
        val lines =
            questions.map { q ->
                val a = said.firstOrNull { it.id == q.id }
                val words = a?.let { it.selected + listOfNotNull(it.custom) }.orEmpty().joinToString(", ")
                "${q.question}\n-> ${words.ifEmpty { "(the user skipped this question)" }}"
            }
        return fine("The user's answer:\n" + lines.joinToString("\n"))
    }

    private fun turn() =
        synchronized(lock) {
            Lessons.Turn(attempts.toList(), Topics.of(request), told = lesson, blocked = gaveUp, done = !unproven() && gaveUp == null && failures.isEmpty() && doubts.isEmpty())
        }

    /** Null = the user stopped it. */
    fun end(end: BrainEnd?) {
        val b = books ?: return
        if (!started) return
        val (outcome, why) = outcome(end)
        val at = now()
        runCatching {
            b.diary(
                JsonObject(
                    b.head(session, run, route, began) +
                        buildJsonObject {
                            put("ms", at - began)
                            put("think", thinkMs)
                            put("tools", toolMs)
                            put("user", userMs)
                            put("steps", steps)
                            put("calls", calls)
                            put("failed", failed)
                            put("repeated", repeated)
                            put("outcome", outcome)
                            why?.let { put("why", it) }
                            putJsonObject("tokens") {
                                put("in", tokensIn)
                                put("out", tokensOut)
                            }
                        },
                ),
            )
        }
        if (exam || end == null) return
        val turn = turn()
        runCatching { b.lessons.update { Lessons.learn(it, turn, at) } }
        if (outcome == "ok" && run == "chat") runCatching { b.suggest(turn) }
        if (outcome == "ok") runCatching { b.gaps.update { Gaps.hit(it, turn.topic, at) } }
    }

    private fun outcome(end: BrainEnd?): Pair<String, String?> =
        when {
            end == null -> "user" to "stopped"
            !end.ok -> if (end.reason == "cancelled") "user" to "stopped" else "failed" to "error"
            gaveUp != null -> "failed" to "gave_up"
            refused -> "user" to "declined"
            unproven() || doubts.isNotEmpty() -> "doubt" to "unproven"
            failures.isNotEmpty() -> "doubt" to "failed_step"
            else -> "ok" to null
        }

    private fun fail(why: String) = BrainDid(Effect.FAILED.name, why)

    private fun fine(what: String) = BrainDid(Effect.NO_CHANGE.name, what)

    companion object {
        const val TODO = "todo_write"
        const val DONE = "task_done"
        const val ABORT = "task_abort"
        const val ASK = "ask_user_question"
        const val EXAM = "exam"
        private const val UNCONFIRMED_MOST = 300

        /** Models fill an optional field with these when they mean "nothing". */
        private val NOTHING = Regex("""(none|nothing|no|n/?a|null|yok|hiçbiri|-+)?[.!]?""", RegexOption.IGNORE_CASE)

        private fun JsonObjectBuilder.text(
            name: String,
            about: String,
            one: List<String>? = null,
        ) = putJsonObject(name) {
            put("type", "string")
            put("description", about)
            one?.let { putJsonArray("enum") { it.forEach { w -> add(JsonPrimitive(w)) } } }
        }

        private fun JsonObjectBuilder.shape(
            vararg need: String,
            properties: JsonObjectBuilder.() -> Unit,
        ) {
            put("type", "object")
            putJsonObject("properties", properties)
            putJsonArray("required") { need.forEach { add(JsonPrimitive(it)) } }
        }

        private fun JsonObjectBuilder.list(
            name: String,
            about: String,
            vararg need: String,
            properties: JsonObjectBuilder.() -> Unit,
        ) = putJsonObject(name) {
            put("type", "array")
            put("description", about)
            putJsonObject("items") { shape(*need, properties = properties) }
        }

        private val TODO_CARD =
            ToolCard(
                TODO,
                "For work with three or more steps, keep a visible plan. If a step fails, retain completed steps and replace the blocked action before continuing. Send the whole list each time, and mark a step completed only when it is.",
                buildJsonObject {
                    shape("todos") {
                        list("todos", "The whole list, in order.", "content", "status") {
                            text("content", "The step, in the user's language.")
                            text("status", "Where it stands.", listOf("pending", "in_progress", "completed"))
                        }
                    }
                },
                write = false,
                resource = TODO,
            )
        private val DONE_CARD =
            ToolCard(
                DONE,
                "Close work of several steps as DONE once everything asked is finished and checked, then give the final reply. Refused while list items are open or an action's result is in doubt.",
                buildJsonObject {
                    shape("summary") {
                        text("summary", "What was done and how it was checked, in one sentence.")
                        text("unconfirmed", "Only when you could not confirm a result: what, in one sentence in the user's language. The user sees it.")
                        text("lesson", "Only when something failed first and another way then worked: what to do next time, in one general sentence that names the tool or app. No personal data.")
                    }
                },
                write = false,
                resource = DONE,
            )
        private val ABORT_CARD =
            ToolCard(
                ABORT,
                "Close the work as NOT done when it cannot be finished: blocked by the app, a login or captcha, a missing permission, a refusal, or something only the user can decide. Then give the final reply.",
                buildJsonObject {
                    shape("reason") {
                        text("reason", "Why it cannot be finished, in one sentence.")
                        text("done", "What was done.")
                        text("remaining", "What remains and what is needed from the user.")
                        putJsonObject("gap") {
                            put(
                                "description",
                                "Fill this when something was missing (a tool, a part of the app, a permission, a sign-in): it goes into the user's book of gaps. Leave it out when the user only has to " +
                                    "decide, said no, or a site was down. In the user's language and in general words: no names, amounts or addresses, nothing from the request or a message.",
                            )
                            shape("work", "needs", "missing") {
                                text("work", "The kind of work in 2 to 6 words, e.g. \"Finding a ticket in e-mail\".")
                                text(
                                    "needs",
                                    "Who can close it. tool: a small tool of your own. app: an update of the app. user: a permission or sign-in only the user can give. never: something you do not do.",
                                    Gaps.NEEDS,
                                )
                                text("missing", "What exactly is missing, in one short sentence.")
                                text("grant", "Only with needs = user: what the user has to give.", Gaps.GRANTS)
                                list("tried", "The ways you really tried, at most 4.", "way", "stop") {
                                    text("way", "What you tried, in a few words.")
                                    text("stop", "Where it ended, in a few words.")
                                }
                            }
                        }
                    }
                },
                write = false,
                resource = ABORT,
            )
        private val ASK_CARD =
            ToolCard(
                ASK,
                "Ask the user one to three questions with ready answers to tap, when the work cannot go on without their choice. They may also type an answer of their own or skip.",
                buildJsonObject {
                    shape("questions") {
                        list("questions", "One to three questions.", "question", "options") {
                            text("question", "The question, in the user's language.")
                            text("header", "Two or three words above it.")
                            list("options", "Two to four answers.", "label") {
                                text("label", "The answer, short.")
                                text("description", "What it means.")
                            }
                            putJsonObject("multiSelect") { put("type", "boolean") }
                        }
                    }
                },
                write = false,
                resource = ASK,
            )
    }
}

/** The foreground belongs to the device, across all turns and workers in this process. */
internal object ScreenCalls {
    private val lock = kotlinx.coroutines.sync.Mutex()

    suspend fun <T> run(
        tool: String,
        action: suspend () -> T,
    ): T = if (tool.startsWith("screen_") || tool == "app_open") lock.withLock { action() } else action()
}
