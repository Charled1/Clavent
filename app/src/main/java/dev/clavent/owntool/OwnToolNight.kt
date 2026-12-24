package dev.clavent.owntool

import android.os.BatteryManager
import android.os.PowerManager
import dev.clavent.ClaventApp
import dev.clavent.diag.DiagLog
import dev.clavent.mcp.ToolRegistry
import dev.clavent.memory.Gap
import dev.clavent.memory.GapStanding
import dev.clavent.tools.own.OwnBenchStore
import dev.clavent.tools.own.OwnMoment
import dev.clavent.tools.own.OwnNeed
import dev.clavent.tools.own.OwnNightRules
import dev.clavent.tools.own.OwnSmithPort
import dev.clavent.tools.own.OwnToolRunner
import dev.clavent.tools.own.OwnToolSmith
import dev.clavent.tools.own.OwnToolStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/** The night's tool writer (ADR-0109, stage 3) on this phone: the gap book gives the jobs, the main model writes. */
class OwnToolNight(
    private val app: ClaventApp,
    store: OwnToolStore,
    runner: OwnToolRunner,
) {
    val bench = OwnBenchStore(File(app.filesDir, "own-tools/night/bench.json"))

    private val port =
        object : OwnSmithPort {
            override fun perWeek() = app.settings.ownToolsPerWeek.value

            override fun moment() =
                OwnMoment(
                    held = app.hold.held,
                    charging = app.getSystemService(BatteryManager::class.java)?.isCharging == true,
                    idle = app.getSystemService(PowerManager::class.java)?.isInteractive == false,
                )

            override fun needs() = toolNeeds(app.gaps.all(), app.gaps.enabled)

            override fun about(tool: String): String? = ToolRegistry.liveHandler?.aboutOf(tool)

            override val example by lazy { app.ownTools.example() }

            override val language: String
                get() = app.resources.configuration.locales[0].getDisplayLanguage(Locale.ENGLISH)

            /** By night there is time for the main model; the request counts toward the day's background limit. */
            override suspend fun ask(prompt: String): String? {
                if (!app.settings.takeProactiveRequest()) return null
                val result = app.tasks.oneShot(prompt, null, null)
                return result.text.takeIf { result.ok && it.isNotBlank() }
            }
        }

    private val smith = OwnToolSmith(bench, store, runner, port)

    /** A job may be written for tonight; keeps the heartbeat quiet otherwise. */
    val waiting: Boolean
        get() = port.perWeek() > 0 && OwnNightRules.pick(port.needs(), bench.now().attempts) != null

    private val _writing = MutableStateFlow<String?>(null)

    /** The gap a tool is being written for right now because the user asked. */
    val writing: StateFlow<String?> = _writing

    @Volatile private var beat: Job? = null

    /** The heartbeat's nudge: never waits for the model, and never starts beside a running one. */
    fun beat() {
        if (beat?.isActive == true) return
        beat = app.scope.launch(Dispatchers.IO) { guarded { smith.tick() } }
    }

    /** "Şimdi yaz". [done]: false when the model did not answer. */
    fun writeNow(
        gap: String,
        done: (Boolean) -> Unit,
    ) {
        if (!_writing.compareAndSet(null, gap)) return
        app.scope.launch(Dispatchers.IO) {
            var answered = false
            try {
                guarded { answered = smith.writeNow(gap) }
            } finally {
                _writing.value = null
            }
            done(answered)
        }
    }

    private suspend fun guarded(work: suspend () -> Unit) {
        try {
            work()
        } catch (stopped: CancellationException) {
            throw stopped
        } catch (e: Exception) {
            DiagLog.error("own-tools", "night writing failed", e)
        }
    }
}

/** The gaps a tool of the agent's own would close; none while the book is switched off. */
internal fun toolNeeds(
    gaps: List<Gap>,
    on: Boolean,
): List<OwnNeed> =
    if (!on) {
        emptyList()
    } else {
        gaps.filter { it.standing == GapStanding.NEEDS_TOOL }
            .map { g -> OwnNeed(g.id, g.name, g.missing, g.tried.map { it.stop }.filter { it.isNotBlank() }, g.misses.size) }
    }
