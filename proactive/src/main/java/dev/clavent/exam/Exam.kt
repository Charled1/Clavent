package dev.clavent.exam

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** Marks a job of the exam in the task queue. */
const val EXAM = "exam:"

@Serializable
enum class Grade {
    RIGHT,

    /** Wrong at first and right when it was asked once more. */
    SECOND,

    /** Wrong twice. */
    WRONG,

    /** The model or the engine did not come to an answer twice; it says nothing about the agent. */
    NONE,
    ;

    val good: Boolean get() = this == RIGHT || this == SECOND
}

@Serializable
data class Mark(
    val subject: Subject,
    val grade: Grade,
    val seconds: Int = 0,
    val tokens: Long = 0,
)

/** One asking of a job. [ok] is null while it runs. */
@Serializable
data class Asked(
    val id: String,
    val subject: Subject,
    val seed: Long,
    val at: Long,
    val right: Boolean? = null,
    val answered: Boolean = false,
    val seconds: Int = 0,
    val tokens: Long = 0,
) {
    val open: Boolean get() = right == null
}

/** One go through all the jobs, on one version of the app with one model. */
@Serializable
data class Sitting(
    val id: String,
    val version: String,
    val model: String,
    val at: Long,
    /** The user asked for it and may be watching; otherwise it only goes on by night. */
    val byUser: Boolean,
    val marks: List<Mark> = emptyList(),
    /** The askings of the job at hand, the last one possibly still running. */
    val asked: List<Asked> = emptyList(),
    val endedAt: Long? = null,
) {
    val good: Int get() = marks.count { it.grade.good }
    val counted: Int get() = marks.count { it.grade != Grade.NONE }
    val tokens: Long get() = marks.sumOf { it.tokens }
    val seconds: Int get() = marks.sumOf { it.seconds }
    val next: Subject? get() = Subject.entries.firstOrNull { s -> marks.none { it.subject == s } }

    fun grade(subject: Subject): Grade? = marks.firstOrNull { it.subject == subject }?.grade
}

@Serializable
data class ExamDoc(
    /** Sit it by night after every new version; costs the user's tokens, so it is off until they turn it on. */
    val auto: Boolean = false,
    /** The finished ones, oldest first. */
    val done: List<Sitting> = emptyList(),
    val now: Sitting? = null,
    /** The last finished one was not seen yet. */
    val news: Boolean = false,
)

/** What changed since the sitting before. */
data class Change(
    val before: Sitting,
    val fell: List<Subject>,
    val rose: List<Subject>,
    val sameModel: Boolean,
)

object ExamRules {
    const val KEPT = 8
    const val CALLS = 25

    /** Files and the phone's own data sheet; nothing that sends, opens or remembers. */
    val TOOLS = setOf("file_list", "file_read", "file_search", "file_stats", "file_write", "device_info")

    /** Against the last one with the same model, or else the last one at all: another model answers differently whatever the app does. */
    fun change(
        done: List<Sitting>,
        now: Sitting,
    ): Change? {
        val earlier = done.takeWhile { it.id != now.id }
        val before = earlier.lastOrNull { it.model == now.model } ?: earlier.lastOrNull() ?: return null

        fun moved(
            from: Sitting,
            to: Sitting,
        ) = Subject.entries.filter { from.grade(it)?.good == true && to.grade(it) == Grade.WRONG }
        return Change(before, moved(before, now), moved(now, before), before.model == now.model)
    }
}

/** `<dir>/sittings.json`: which job went right and what it cost. No question, no answer and nothing of the user's is in it. */
class ExamStore(dir: File) {
    private val file = File(dir, FILE)
    private var doc: ExamDoc? = null

    @Synchronized
    fun open(): ExamDoc = doc ?: read().also { doc = it }

    @Synchronized
    fun update(change: (ExamDoc) -> ExamDoc): ExamDoc {
        val old = open()
        val new = change(old)
        if (new == old) return old
        file.parentFile?.mkdirs()
        val next = File(file.path + ".tmp")
        next.writeText(JSON.encodeToString(ExamDoc.serializer(), new))
        Files.move(next.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        doc = new
        return new
    }

    /** A record that cannot be read is a lost statistic and no reason to stop the page. */
    private fun read(): ExamDoc = if (!file.isFile) ExamDoc() else runCatching { JSON.decodeFromString(ExamDoc.serializer(), file.readText()) }.getOrDefault(ExamDoc())

    companion object {
        const val FILE = "sittings.json"
        private val JSON = Json { ignoreUnknownKeys = true }
    }
}

sealed interface AskEnd {
    data object Going : AskEnd

    /** The queue does not know it, or not any more. */
    data object Lost : AskEnd

    data class Ended(
        val ok: Boolean,
        val text: String,
        val seconds: Int,
        val tokens: Long,
    ) : AskEnd
}

interface ExamPort {
    val version: String
    val model: String
    val android: String

    /** Nobody else is at work. By night: the phone also lies unused on its charger. */
    fun free(byNight: Boolean): Boolean

    /** Why no model can be reached; nothing is spent then. */
    suspend fun blocked(): String?

    /** Puts the files down and says where, in the words the model's file tools take. */
    fun lay(
        id: String,
        files: Map<String, String>,
    ): String

    fun folder(id: String): Map<String, String>

    fun clear(id: String)

    fun ask(
        id: String,
        prompt: String,
    ): Boolean

    fun state(id: String): AskEnd

    fun cancel(id: String)
}

enum class Pace {
    /** Look again in a moment. */
    SOON,

    /** Someone waits for it, but not this very moment. */
    LATER,

    /** Nothing to do or not now. */
    REST,
}

/** Sits the exam job by job. Everything is written down first, so a closed app goes on where it was. */
class Exam(
    val store: ExamStore,
    private val port: ExamPort,
    private val now: () -> Long = System::currentTimeMillis,
    private val seed: () -> Long = { kotlin.random.Random.nextLong(0, SEEDS) },
) {
    /** Why the sitting stands still, in the user's words. */
    @Volatile var stuck: String? = null
        private set

    val waiting: Boolean get() = store.open().let { it.now != null || nightly(it) }

    private fun nightly(doc: ExamDoc) = doc.auto && doc.done.none { it.version == port.version }

    private fun fresh(byUser: Boolean) = Sitting(id(), port.version, port.model, now(), byUser)

    private fun id() = UUID.randomUUID().toString().take(ID)

    @Synchronized
    fun start() {
        store.update { if (it.now != null) it.copy(now = it.now.copy(byUser = true)) else it.copy(now = fresh(true)) }
    }

    /** What is not finished counts for nothing. */
    @Synchronized
    fun stop() {
        store.open().now?.let(::drop)
        stuck = null
    }

    private fun drop(s: Sitting) {
        s.asked.forEach {
            if (it.open) port.cancel(it.id)
            port.clear(it.id)
        }
        store.update { it.copy(now = null) }
    }

    fun auto(on: Boolean) = store.update { it.copy(auto = on) }

    fun seen() = store.update { it.copy(news = false) }

    suspend fun tick(): Pace {
        val doc = store.open()
        val s = doc.now ?: if (nightly(doc) && port.free(byNight = true)) store.update { it.copy(now = it.now ?: fresh(false)) }.now!! else return Pace.REST
        // Half of it on another version or model would be neither the one nor the other.
        if (s.version != port.version || s.model != port.model) {
            drop(s)
            if (s.byUser) start()
            return Pace.SOON
        }
        val open = s.asked.lastOrNull { it.open }
        if (open != null) return settle(open)
        val subject = s.next ?: return finish()
        if (!port.free(!s.byUser)) return later(s)
        stuck = port.blocked()
        if (stuck != null) return Pace.REST
        return put(s, subject)
    }

    private fun put(
        s: Sitting,
        subject: Subject,
    ): Pace {
        val a = Asked(id(), subject, seed(), now())
        if (!change(s.id) { it.copy(asked = it.asked + a) }) return Pace.SOON
        val paper = Papers.of(subject, a.seed, port.android)
        val folder = if (paper.files.isEmpty()) "" else port.lay(a.id, paper.files)
        if (!port.ask(a.id, Papers.prompt(paper, folder))) return settled(a, AskEnd.Ended(false, "", 0, 0))
        return Pace.SOON
    }

    private fun settle(a: Asked): Pace =
        when (val end = port.state(a.id)) {
            AskEnd.Going -> Pace.SOON
            AskEnd.Lost -> if (now() - a.at in 0 until LOST_MS) Pace.SOON else settled(a, AskEnd.Ended(false, "", 0, 0))
            is AskEnd.Ended -> settled(a, end)
        }

    private fun settled(
        a: Asked,
        end: AskEnd.Ended,
    ): Pace {
        val paper = Papers.of(a.subject, a.seed, port.android)
        val right = end.ok && paper.right(Papers.answer(end.text).orEmpty(), port.folder(a.id))
        port.clear(a.id)
        store.update { doc ->
            val s = doc.now ?: return@update doc
            val all = s.asked.map { if (it.id == a.id) it.copy(right = right, answered = end.ok, seconds = end.seconds, tokens = end.tokens) else it }
            if (all == s.asked) return@update doc
            val grade =
                when {
                    right -> if (all.any { it.answered && it.right == false }) Grade.SECOND else Grade.RIGHT
                    all.size < TRIES -> null
                    all.none { it.answered } -> Grade.NONE
                    all.count { it.answered } < TRIES && all.size < MOST -> null
                    all.count { it.answered } < TRIES -> Grade.NONE
                    else -> Grade.WRONG
                }
            doc.copy(now = if (grade == null) s.copy(asked = all) else s.copy(asked = emptyList(), marks = s.marks + Mark(a.subject, grade, all.sumOf { it.seconds }, all.sumOf { it.tokens })))
        }
        // The service that is down now will be down for the next job too.
        return if (end.ok) Pace.SOON else later(store.open().now)
    }

    private fun later(s: Sitting?) = if (s?.byUser == true) Pace.LATER else Pace.REST

    private fun finish(): Pace {
        store.update { doc ->
            val s = doc.now?.takeIf { it.next == null } ?: return@update doc
            doc.copy(done = (doc.done + s.copy(endedAt = now())).takeLast(ExamRules.KEPT), now = null, news = true)
        }
        return Pace.REST
    }

    /** False when the user stopped it in between. */
    private fun change(
        id: String,
        how: (Sitting) -> Sitting,
    ): Boolean = store.update { doc -> if (doc.now?.id == id) doc.copy(now = how(doc.now)) else doc }.now?.id == id

    companion object {
        /** Wrong once can be bad luck. */
        const val TRIES = 2

        /** Askings of one job, those without an answer included. */
        const val MOST = 3
        private const val ID = 8
        private const val SEEDS = 1_000_000L
        private const val LOST_MS = 15 * 60_000L
    }
}
