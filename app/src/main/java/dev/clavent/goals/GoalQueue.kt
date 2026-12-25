package dev.clavent.goals

import android.content.Context
import android.os.BatteryManager
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.automation.AgentTask
import dev.clavent.automation.QueuedTaskRun
import dev.clavent.automation.TaskOrigin
import dev.clavent.automation.TaskRunState
import dev.clavent.automation.Trigger
import dev.clavent.automation.WakeBudget
import dev.clavent.chat.StreamEvent
import dev.clavent.notify.QuietHours
import dev.clavent.signal.Area
import dev.clavent.signal.Share
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** A goal's work turns in the app's own task queue: one at a time, with the goal's own list of tools and nothing else. */
internal class GoalQueue(
    private val app: ClaventApp,
    private val seen: RunLog,
) : GoalRuns {
    override suspend fun blocked(): String? = app.tasks.blocked()?.let(app::getString)

    override fun mayStart(): Boolean = app.settings.agentJobsEnabled.value && free(app)

    override fun enqueue(
        turn: Turn,
        goal: Goal,
        prompt: String,
    ): Boolean {
        val shares = app.settings.mindShares.value
        val tools =
            GoalRights.tools(goal.plan, app.settings.goals.free.value, budget = shares[Area.BUDGET] == Share.MODEL, calendar = shares[Area.CALENDAR] == Share.MODEL)
        return app.tasks.enqueueGoal(RUN + goal.id, app.getString(R.string.goals_run_name, goal.title), prompt, tools, turn.id) != null
    }

    override fun state(turn: Turn): RunState = of(app.tasks.runHistory.value.firstOrNull { it.request.triggerKey == turn.id }, seen.tokens(turn.goal))

    /** The web tools live inside the engine, so their results are seen in its events and not at the phone's own tools. */
    fun engine(
        session: String,
        event: StreamEvent,
    ) {
        val goal = session.takeIf { it.startsWith(SESSION) }?.removePrefix(SESSION)?.substringBefore('_') ?: return
        when (event) {
            is StreamEvent.ToolUse -> seen.asked(event.id, event.name.substringAfterLast("__"))
            is StreamEvent.ToolResult -> seen.engine(RUN + goal, event.toolUseId, !event.isError)
            is StreamEvent.Done -> seen.cost(RUN + goal, event.tokens ?: 0)
            else -> Unit
        }
    }

    fun remind(
        goal: Goal,
        at: LocalDateTime,
        text: String,
    ): Reminded {
        if (pending(goal.id).size >= PENDING) return Reminded.FULL
        val end = at.plusDays(1).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val task =
            AgentTask(
                id = "$REMINDER${goal.id}-${java.util.UUID.randomUUID().toString().take(8)}",
                name = goal.title,
                prompt = text,
                trigger = Trigger("once", at = at.format(AT)),
                remindOnly = true,
                origin = TaskOrigin.AGENT,
                expiresAt = end,
            )
        app.tasks.upsert(task)
        app.tasks.resyncAlarms()
        return if (app.tasks.store.all().any { it.id == task.id }) Reminded.SET else Reminded.FAILED
    }

    private fun pending(goal: String) = app.tasks.store.all().filter { it.id.startsWith("$REMINDER$goal-") && it.enabled }

    /** Reminders go with their goal. */
    fun sweep(open: Set<String>) = app.tasks.store.all().filter { it.id.startsWith(REMINDER) && it.id.removePrefix(REMINDER).substringBefore('-') !in open }.forEach { app.tasks.delete(it.id) }

    companion object {
        /** The engine session of a task named [RUN]…; the engine writes the colon as a dash. */
        private const val SESSION = "auto_goal-"
        private const val REMINDER = "goal-"
        private val AT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        private const val SECOND = 1_000

        /** No one else is at work and the phone can afford it; the corner's looks wait for the same. */
        fun free(app: ClaventApp): Boolean {
            val battery = app.getSystemService(BatteryManager::class.java)
            val level = battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 0
            val power = battery?.isCharging == true || level >= WakeBudget.DEFAULT_BATTERY_FLOOR
            return !app.hold.held && !app.chat.busy.value && app.tasks.running.value == null &&
                !QuietHours.active(app.getSharedPreferences(QuietHours.PREFS, Context.MODE_PRIVATE)) && power
        }

        fun of(
            run: QueuedTaskRun?,
            tokens: Long,
        ): RunState {
            if (run == null) return RunState.Lost
            if (run.state == TaskRunState.QUEUED || run.state == TaskRunState.RUNNING) return RunState.Going
            val seconds = ((run.endedAt ?: 0) - (run.startedAt ?: run.endedAt ?: 0)).coerceAtLeast(0) / SECOND
            return RunState.Ended(run.state == TaskRunState.SUCCEEDED, run.result.orEmpty(), seconds.toInt(), tokens)
        }
    }
}
