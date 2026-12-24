package dev.clavent.health

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate

data class TrialMemory(
    /** Set up and not started; only the user's tap on the screen starts it. */
    val draft: TrialSetup? = null,
    /** The agent wrote the draft and the user has not opened it yet. */
    val fresh: Boolean = false,
    /** The oldest first; at most one of them is running. */
    val trials: List<Trial> = emptyList(),
)

/** Which habit a person tries out says something about them, so the file is sealed like the records. */
interface TrialStore {
    fun read(): TrialMemory

    fun write(memory: TrialMemory)

    val version: StateFlow<Int>
}

class MemoryTrialStore(private var memory: TrialMemory = TrialMemory()) : TrialStore {
    private val ticks = MutableStateFlow(0)
    override val version: StateFlow<Int> = ticks

    override fun read() = memory

    override fun write(memory: TrialMemory) {
        this.memory = memory
        ticks.value++
    }
}

class SharedTrialStore(
    context: Context,
    private val cipher: FieldCipher,
) : TrialStore {
    private val prefs = context.getSharedPreferences("health_trials", Context.MODE_PRIVATE)
    private val ticks = MutableStateFlow(0)
    override val version: StateFlow<Int> = ticks

    override fun read(): TrialMemory {
        val lines = prefs.getString(ALL, null)?.let { runCatching { cipher.decrypt(it) }.getOrNull() }?.lines().orEmpty()
        // One unreadable line costs that trial, never the others.
        return lines.fold(TrialMemory()) { m, line -> runCatching { m.with(line.split('\t')) }.getOrDefault(m) }
    }

    override fun write(memory: TrialMemory) {
        val draft = memory.draft?.let { listOf((listOf(DRAFT, "${memory.fresh}") + fields(it)).joinToString("\t")) }.orEmpty()
        val trials = memory.trials.takeLast(KEPT).map { t -> (listOf(TRIAL) + fields(t.setup) + fields(t)).joinToString("\t") }
        prefs.edit().putString(ALL, cipher.encrypt((draft + trials).joinToString("\n"))).apply()
        ticks.value++
    }

    private fun TrialMemory.with(f: List<String>): TrialMemory =
        when (f[0]) {
            DRAFT -> copy(draft = setup(f.drop(2)), fresh = f[1].toBoolean())
            TRIAL -> copy(trials = trials + trial(setup(f.drop(1)), f.drop(1 + SETUP_FIELDS)))
            else -> this
        }

    private fun fields(s: TrialSetup) = listOf(s.topic.name, "${s.value}", "${s.weeks}", s.outcome.name, "${s.evening}")

    private fun setup(f: List<String>) = TrialSetup(TrialTopic.valueOf(f[0]), f[1].toInt(), f[2].toInt(), TrialOutcome.valueOf(f[3]), f[4].toBoolean()).also { require(it.valid) }

    private fun fields(t: Trial) =
        listOf(
            t.order.joinToString("") { if (it) "1" else "0" },
            t.starts.joinToString(","),
            t.done.entries.joinToString(",") { (d, yes) -> "$d=$yes" },
            t.end?.name.orEmpty(),
            "${t.extended}",
            "${t.seen}",
            "${t.rests}",
        )

    private fun trial(
        s: TrialSetup,
        f: List<String>,
    ): Trial {
        val done = f[2].split(',').filter { it.isNotEmpty() }.associate { it.split('=').let { (d, yes) -> LocalDate.parse(d) to yes.toBoolean() } }
        val end = f[3].takeIf { it.isNotEmpty() }?.let(TrialEnd::valueOf)
        val t = Trial(s, f[0].map { it == '1' }, f[1].split(',').map(LocalDate::parse), done, end, f[4].toBoolean(), f[5].toBoolean(), f[6].toInt())
        require(t.order.size == t.starts.size)
        return t
    }

    private companion object {
        const val ALL = "all"
        const val DRAFT = "draft"
        const val TRIAL = "trial"
        const val SETUP_FIELDS = 5
        const val KEPT = 12
    }
}
