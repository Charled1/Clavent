package dev.clavent.exam

import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import dev.clavent.BuildConfig
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.automation.WakeBudget
import dev.clavent.chat.StreamEvent
import dev.clavent.diag.DiagLog
import dev.clavent.goals.GoalQueue
import dev.clavent.goals.RunState
import dev.clavent.mcp.PhoneTool
import dev.clavent.tools.files.AgentFolder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** The agent's exam on this phone (ADR-0115): the jobs run in the app's own task queue, with file tools and nothing else. */
class ExamHost(private val app: ClaventApp) {
    private val spent = ExamSpent()
    private val desk = ExamDesk(File(Environment.getExternalStorageDirectory(), "${AgentFolder.PATH}/$FOLDER"))
    private val exam = Exam(ExamStore(File(app.filesDir, DIR)), Port())

    private val _doc = MutableStateFlow(ExamDoc())
    val doc: StateFlow<ExamDoc> = _doc

    private val _halt = MutableStateFlow<String?>(null)

    /** Why a sitting stands still; null while it goes on or none is open. */
    val halt: StateFlow<String?> = _halt

    @Volatile private var beat: Job? = null

    /** Something here needs the heartbeat. */
    val active: Boolean get() = exam.waiting

    fun engine(
        session: String,
        event: StreamEvent,
    ) = spent.engine(session, event)

    fun tools(): List<PhoneTool> = examTools({ exam.store.open() }, ::start, ::stop, ::auto)

    /** The last finished sitting. Reads a file the first time: not for the main thread. */
    fun last(): Sitting? = exam.store.open().done.lastOrNull()

    /** The page has the records in front of the user; what is new was seen. */
    fun open() = act { exam.seen() }

    fun beat() {
        if (beat?.isActive == true) return
        beat = act { sit() }
    }

    fun start() =
        act {
            exam.start()
            show()
            beat()
        }

    fun stop() =
        act {
            exam.stop()
            _halt.value = null
        }

    fun auto(on: Boolean) = act { exam.auto(on) }

    private suspend fun sit() {
        var later = 0
        while (true) {
            when (exam.tick()) {
                Pace.SOON -> later = 0
                // A sitting nobody can go on with is left to the heartbeat.
                Pace.LATER -> if (++later > LATER_MOST) break
                Pace.REST -> break
            }
            show()
            halted(later >= LATER_SAID)
            delay(if (later > 0) LATER_MS else LOOK_MS)
        }
        halted(true)
        val doc = exam.store.open()
        val last = doc.done.lastOrNull()?.takeIf { doc.news } ?: return
        if (app.mind.tell("exam-${last.id}", app.getString(R.string.exam_notify, last.good, last.counted), PAGE)) exam.seen()
    }

    /** A few seconds between two jobs are no news, so it is only said when it [stands]. */
    private fun halted(stands: Boolean) {
        val now = exam.store.open().now
        _halt.value =
            when {
                now == null || !stands -> null
                exam.stuck != null -> exam.stuck
                else -> app.getString(if (now.byUser) R.string.exam_wait_free else R.string.exam_wait_night)
            }
    }

    private fun show() {
        _doc.value = exam.store.open()
    }

    private fun act(run: suspend () -> Unit): Job =
        app.scope.launch(Dispatchers.IO) {
            try {
                run()
            } catch (stopped: CancellationException) {
                throw stopped
            } catch (e: Exception) {
                DiagLog.error(DIR, "exam failed", e)
            } finally {
                show()
            }
        }

    private inner class Port : ExamPort {
        override val version = BuildConfig.VERSION_NAME
        override val model: String get() = "${app.settings.dshProvider.value}/${app.settings.dshModel.value}"
        override val android: String = Build.VERSION.RELEASE

        /** The user who asked for it does not wait for the end of the quiet hours; nothing sounds. */
        override fun free(byNight: Boolean): Boolean {
            if (app.hold.held || app.chat.busy.value || app.tasks.running.value != null) return false
            val battery = app.getSystemService(BatteryManager::class.java)
            val charging = battery?.isCharging == true
            if (!byNight) return charging || (battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 0) >= WakeBudget.DEFAULT_BATTERY_FLOOR
            return charging && app.settings.agentJobsEnabled.value && app.getSystemService(PowerManager::class.java)?.isInteractive == false
        }

        override suspend fun blocked(): String? = app.tasks.blocked()?.let(app::getString) ?: if (desk.usable()) null else app.getString(R.string.exam_wait_files)

        override fun lay(
            id: String,
            files: Map<String, String>,
        ) = desk.lay(id, files)

        override fun folder(id: String) = desk.read(id)

        override fun clear(id: String) {
            desk.clear(id)
            spent.forget(id)
        }

        override fun ask(
            id: String,
            prompt: String,
        ): Boolean = app.tasks.enqueueGoal(EXAM + id, app.getString(R.string.exam_run_name), prompt, ExamRules.TOOLS, id) != null

        private fun run(id: String) = app.tasks.runHistory.value.firstOrNull { it.request.triggerKey == id }

        override fun state(id: String): AskEnd =
            when (val s = GoalQueue.of(run(id), spent.of(id))) {
                RunState.Going -> AskEnd.Going
                RunState.Lost -> AskEnd.Lost
                is RunState.Ended -> AskEnd.Ended(s.ok, s.text, s.seconds, s.tokens)
            }

        override fun cancel(id: String) {
            if (run(id)?.let { app.tasks.cancelRun(it.id) } != true) app.stopTask(EXAM + id)
        }
    }

    companion object {
        const val DIR = "exam"
        const val PAGE = "clavent://open/exam"
        private const val FOLDER = "sinav"
        private const val LOOK_MS = 2_000L
        private const val LATER_MS = 5_000L
        private const val LATER_SAID = 3
        private const val LATER_MOST = 60
    }
}

/** What each asking cost, from the engine's own events. */
internal class ExamSpent {
    private val tokens = ConcurrentHashMap<String, Long>()

    fun engine(
        session: String,
        event: StreamEvent,
    ) {
        val id = session.takeIf { it.startsWith(SESSION) }?.removePrefix(SESSION)?.substringBefore('_') ?: return
        if (event is StreamEvent.Done) tokens.merge(id, event.tokens, Long::plus)
    }

    fun of(id: String): Long = tokens[id] ?: 0

    fun forget(id: String) {
        tokens.remove(id)
    }

    companion object {
        /** The engine session of a task named [EXAM]…; the engine writes the colon as a dash. */
        const val SESSION = "auto_exam-"
    }
}

/** The jobs' files: one folder of its own for each asking, gone when it is judged. */
internal class ExamDesk(private val root: File) {
    fun usable(): Boolean = (root.isDirectory || root.mkdirs()) && root.canWrite()

    fun lay(
        id: String,
        files: Map<String, String>,
    ): String {
        val dir = File(root, id)
        dir.mkdirs()
        files.forEach { (name, text) -> File(dir, name).writeText(text) }
        return dir.path
    }

    /** What lies there now. Anything larger than the longest paper was not asked for and is not read. */
    fun read(id: String): Map<String, String> =
        File(root, id).listFiles().orEmpty().filter { it.isFile }.associate { it.name to if (it.length() <= MOST) it.readText() else "" }

    fun clear(id: String) {
        if (id.isBlank()) return
        File(root, id).deleteRecursively()
        // Goes only when it is empty.
        root.delete()
    }

    private companion object {
        const val MOST = 500_000L
    }
}
