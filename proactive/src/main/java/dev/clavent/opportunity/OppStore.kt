package dev.clavent.opportunity

import dev.clavent.budget.Money
import dev.clavent.country.Home
import dev.clavent.diag.DiagLog
import dev.clavent.signal.DateText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate

@Serializable
enum class LookKind {
    /** Searches for ideas. */
    SEARCH,

    /** Searches for what speaks against them, in a session of its own. */
    COUNTER,

    /** Writes the next texts of the running trial. */
    DRAFT,
}

@Serializable
enum class LookState { OPEN, DONE, FAILED }

/** One run of the model. It is written before the run is queued, so one that was lost still counts as spent. */
@Serializable
data class Look(
    val id: String,
    val kind: LookKind,
    val at: Long,
    val state: LookState = LookState.OPEN,
    /** Pages the phone saw open. */
    val pages: Int = 0,
    val seconds: Int = 0,
    val tokens: Long = 0,
)

/** What the user was not told yet; the newest one is enough. */
@Serializable
enum class News { IDEAS, POSTS, NUMBERS, RESULT, REST }

@Serializable
data class OppDoc(
    val on: Boolean = false,
    /** The user's hours a week. */
    val hours: Int = HOURS,
    /** What the user knows well, in their own words. */
    val topics: List<String> = emptyList(),
    @Serializable(with = DateText::class) val startedOn: LocalDate? = null,
    /** The user wants a look before Monday. */
    val wanted: Boolean = false,
    /** Ideas the user brought up; the next look checks them like any other. */
    val wishes: List<String> = emptyList(),
    val ideas: List<Idea> = emptyList(),
    val dropped: List<Dropped> = emptyList(),
    val looks: List<Look> = emptyList(),
    val news: News? = null,
    /** The most a trial may cost, in kuruş. Only the user raises it. */
    val money: Long = MONEY,
    /** What an hour of the user counts for, in kuruş. */
    val hour: Long = HOUR,
    val trials: List<Trial> = emptyList(),
    /** Three in a row did not work: the corner waits for the user's word. */
    val rest: Boolean = false,
    /** Trials there were when the user last said "go on". */
    val goneOn: Int = 0,
) {
    val trial: Trial? get() = trials.lastOrNull { it.running }

    fun with(trial: Trial): OppDoc = copy(trials = trials.map { if (it.id == trial.id) trial else it })

    fun idea(id: String): Idea? = ideas.firstOrNull { it.id == id }

    fun with(idea: Idea): OppDoc = copy(ideas = ideas.map { if (it.id == idea.id) idea else it })

    /** Something here needs the heartbeat. */
    val alive: Boolean get() = on || news != null || trial != null || looks.any { it.state == LookState.OPEN }

    companion object {
        const val HOURS = 2
        val HOUR_RANGE = 1..8
        private val pocket: Long get() = Home.now.pocket * Money.one
        val MONEY: Long get() = pocket * 5
        val MONTH: Long get() = pocket * 10
        val MONEY_RANGE: LongRange get() = 0L..MONTH

        /** In Turkey the net minimum wage of 2026, 28.075,50 TRY, over 225 hours; elsewhere a start the user sets right. */
        val HOUR: Long get() = pocket * 5 / 2
        val HOUR_VALUES: LongRange get() = pocket..pocket * 20
        const val MAX_LOOKS = 200
        const val MAX_DROPPED = 200
        const val MAX_IDEAS = 100
        const val MAX_WISHES = 5
        const val MAX_TOPICS = 6
        const val TOPIC = 60
    }
}

/**
 * `<dir>/corner.sealed` in app storage, sealed like the goals: it says what the user is good at and hopes for. Nothing is
 * read before [open], which may wait for the key store and so belongs off the main thread.
 */
class OppStore(
    private val dir: File,
    private val seal: (String) -> String = { it },
    private val unseal: (String) -> String = { it },
) {
    private val file = File(dir, FILE)
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow(OppDoc())
    private var opened = false
    val state: StateFlow<OppDoc> = _state

    @Synchronized
    fun open(): OppDoc {
        if (!opened) {
            _state.value = load()
            opened = true
        }
        return _state.value
    }

    /** Written before anyone sees it: a look that was counted stays counted when the process dies. */
    @Synchronized
    fun update(change: (OppDoc) -> OppDoc): OppDoc {
        val old = open()
        val next = change(old)
        // A plan the user said yes to never changes, whoever asks.
        for (t in old.trials) check(next.trials.any { it.id == t.id && it.plan == t.plan }) { "a trial's plan is fixed" }
        if (next == old) return next
        write(next)
        _state.value = next
        return next
    }

    private fun write(doc: OppDoc) {
        dir.mkdirs()
        val tmp = File(dir, "$FILE.tmp")
        tmp.writeText(seal(json.encodeToString(OppDoc.serializer(), doc)))
        if (!tmp.renameTo(file)) {
            file.delete()
            check(tmp.renameTo(file)) { "corner not saved" }
        }
    }

    /** What a backup carries: the answers, the ideas and why the others went. */
    fun export(to: File) {
        val doc = open()
        if (doc.startedOn == null) return
        to.parentFile?.mkdirs()
        to.writeText(json.encodeToString(OppDoc.serializer(), doc.copy(looks = emptyList(), wanted = false, news = null)))
    }

    /** A corner that came in with a backup waits, stopped, until the user starts it; the readable copy is removed. */
    private fun restored(): OppDoc? {
        val from = File(dir, EXPORT).takeIf { it.isFile } ?: return null
        val doc = runCatching { json.decodeFromString(OppDoc.serializer(), from.readText()) }.getOrNull()?.copy(on = false)
        doc?.let(::write)
        from.delete()
        return doc
    }

    private fun load(): OppDoc {
        restored()?.let { return it }
        if (!file.isFile) return OppDoc()
        return runCatching { json.decodeFromString(OppDoc.serializer(), unseal(file.readText())) }.getOrElse {
            DiagLog.log("opportunity", "record unreadable, starting empty")
            runCatching { file.copyTo(File(dir, "$FILE.bak"), overwrite = true) }
            OppDoc()
        }
    }

    companion object {
        private const val FILE = "corner.sealed"

        /** The copy a backup writes and a restore puts back into the same folder. */
        const val EXPORT = "corner.json"
    }
}
