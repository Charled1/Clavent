package dev.clavent.tools.automation

import dev.clavent.automation.AgentTask
import dev.clavent.automation.QueuedTaskRun
import dev.clavent.automation.TaskRunState
import dev.clavent.automation.TaskRunner
import dev.clavent.automation.TaskToolSelection
import dev.clavent.automation.Trigger
import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import dev.clavent.tools.R
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

// TASK_UPDATE_KEYS lives in TaskBudgetEdit.kt (B4). Public since :tools extraction (G2/A1); TaskEditTest in :app.

private val TRIGGER_FIELDS = listOf("trigger", "time", "packageName", "contains", "at", "days", "event_kind")

/** [task] with the fields [args] gives; a trigger field rebuilds the trigger and is validated like task_create. */
fun taskEdit(
    task: AgentTask,
    args: Args,
    now: LocalDateTime,
): Result<AgentTask> =
    runCatching {
        val trigger =
            if (TRIGGER_FIELDS.any { args.str(it) != null } || args.int("minutes") != null) {
                val old = task.trigger
                val type = args.str("trigger") ?: old.type
                // A new type starts clean; the same type keeps the fields not given.
                val base = if (type == old.type) old else Trigger(type)
                Trigger(
                    type,
                    args.str("time") ?: base.time,
                    args.int("minutes") ?: base.minutes,
                    args.str("packageName") ?: base.packageName,
                    args.str("contains") ?: base.contains,
                    args.str("at") ?: base.at,
                    args.str("days")?.split(',')?.mapNotNull { it.trim().toIntOrNull() }?.takeIf { it.isNotEmpty() } ?: base.days,
                    args.str("event_kind") ?: base.eventKind,
                ).also { t -> t.validate(now)?.let { throw IllegalArgumentException(it) } }
            } else {
                task.trigger
            }
        val tuned = budgetEdit(task.budget, task.expiresAt, args).getOrThrow()
        task.copy(
            name = args.str("name")?.takeIf { it.isNotBlank() } ?: task.name,
            prompt = args.str("prompt")?.takeIf { it.isNotBlank() } ?: task.prompt,
            trigger = trigger,
            condition = args.str("condition")?.let { it.takeIf(String::isNotBlank) } ?: task.condition.takeIf { args.str("condition") == null },
            allowedTools = args.str("allowed_tools")?.let(TaskToolSelection::parse) ?: task.allowedTools,
            deliver = args.str("deliver")?.let { if (it == AgentTask.DELIVER_FEED) AgentTask.DELIVER_FEED else AgentTask.DELIVER_NOTIFY } ?: task.deliver,
            budget = tuned.first,
            expiresAt = tuned.second,
        )
    }.fold({ Result.success(it) }, { Result.failure(it) })

/** Prompt/tool scope changes always ask; schedule/budget loosening asks via TuneRules (B4), tightening never. */
fun widensAuthority(
    old: AgentTask,
    new: AgentTask,
): Boolean =
    new.prompt != old.prompt || !old.allowedTools.containsAll(new.allowedTools) ||
        dev.clavent.automation.TuneRules.widens(old, new)

fun renderHistory(
    runs: List<QueuedTaskRun>,
    taskId: String?,
    limit: Int,
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    fun iso(ms: Long?) = ms?.let { LocalDateTime.ofInstant(Instant.ofEpochMilli(it), zone).truncatedTo(ChronoUnit.SECONDS).toString() }
    val list =
        runs.filter { taskId == null || it.taskId == taskId }
            .sortedWith(compareByDescending<QueuedTaskRun> { it.createdAt }.thenByDescending { it.sequence })
    if (list.isEmpty()) return "No runs yet."
    return list.take(limit).joinToString("\n") { r ->
        buildString {
            append("run ${r.id.take(8)} | task ${r.taskId} ${r.request.name} | ${r.state} | queued ${iso(r.createdAt)}")
            iso(r.startedAt)?.let { append(" | started $it") }
            iso(r.endedAt)?.let { append(" | ended $it") }
            r.result?.let { append(" | result: ").append(it.replace('\n', ' ').take(160)) }
        }
    } + if (list.size > limit) "\n… ${list.size - limit} older runs" else ""
}

/** task_update, task_pause, task_history, task_cancel_run (tool set: the agent could create tasks but not manage them). */
fun taskEditTools(
    runner: TaskRunner,
    now: () -> LocalDateTime = LocalDateTime::now,
): List<PhoneTool> =
    listOf(
        object : SimpleTool(
            "task_update",
            "automation",
            Risk.WRITE,
            "Change a task by id (task_list): name, prompt, trigger fields (as in task_create, incl. event_kind), " +
                "condition (empty clears), allowed_tools, deliver, budget/expiry fields. Policy: asks when widening.",
            {
                string("id", "Task id from task_list", required = true)
                string("name", "New name")
                string("prompt", "New prompt")
                string(
                    "trigger",
                    "New trigger type",
                    enum = listOf("daily", "weekly", "interval", "notification", "once", "manual", "event"),
                )
                string("time", "HH:mm")
                integer("minutes", "Interval minutes (≥ 5)")
                string("packageName", "Notification trigger app")
                string("contains", "Notification trigger text")
                string("at", "yyyy-MM-dd HH:mm for once")
                string("days", "weekly: 1=Mon … 7=Sun, comma-separated")
                string("event_kind", "event only: notification/app_foreground/charging/screen_on/screen_off/network")
                string("condition", "Rule against the previous result; empty clears it")
                string("allowed_tools", "Comma-separated tools the task may use without asking")
                string("deliver", "notify or feed", enum = listOf("notify", "feed"))
                integer("max_runs_per_day", "Wake budget: automatic runs per day (lower tightens)")
                integer("max_alarms_per_day", "Wake budget: alarm wakes per day (lower tightens)")
                integer("min_gap_minutes", "Wake budget: minimum minutes between runs (higher tightens)")
                string("quiet_from", "Wake budget quiet start HH:mm; empty clears")
                string("quiet_to", "Wake budget quiet end HH:mm; empty clears")
                integer("battery_floor", "Wake budget: defer below this battery percent (higher tightens)")
                boolean("allow_screen_off", "Wake budget: allow automatic wakes while the screen is off")
                string("expires_at", "Expiry yyyy-MM-dd HH:mm local; empty clears (earlier tightens)")
            },
        ) {
            override suspend fun run(
                args: Args,
                ctx: ToolContext,
            ): ToolResult {
                val id = args.reqStr("id")
                val old =
                    runner.store.all().firstOrNull { it.id == id }
                        ?: return ToolResult("NOT_FOUND: no task $id; see task_list.", Effect.FAILED)
                val new = taskEdit(old, args, now()).getOrElse { return ToolResult("Invalid trigger: ${it.message}", Effect.FAILED) }
                if (new == old) return ToolResult("Nothing changed for $id.", Effect.NO_CHANGE)
                val changes = dev.clavent.automation.TuneRules.wideningChanges(old, new)
                val body =
                    "${new.name}\n${runner.describe(new.trigger)}\n\n${new.prompt}\n" +
                        changes.joinToString("\n")
                if (widensAuthority(old, new) &&
                    !ctx.requestApproval(runner.text(R.string.auto_approve_title), body)
                ) {
                    return ToolResult("The user declined changing this task.", Effect.NEEDS_USER)
                }
                runner.upsert(new)
                return ToolResult("Updated $id (${runner.describe(new.trigger)}).", Effect.CHANGED)
            }
        },
        taskPauseTool(runner),
        object : SimpleTool(
            "task_history",
            "automation",
            Risk.READ,
            "Past and queued runs of automation tasks, newest first: run id, state (QUEUED/RUNNING/SUCCEEDED/FAILED/CANCELLED), " +
                "times and the start of the result. Optional id to show one task; limit default 10, max 50.\nPolicy: read runs directly.",
            {
                string("id", "Task id (default: all tasks)")
                integer("limit", "Default 10, max 50")
            },
        ) {
            override suspend fun run(
                args: Args,
                ctx: ToolContext,
            ): ToolResult {
                val text = renderHistory(runner.runHistory.value, args.str("id"), (args.int("limit") ?: 10).coerceIn(1, 50))
                return ToolResult(untrusted("task-history", text), Effect.NO_CHANGE)
            }
        },
        taskCancelRunTool(runner),
    )

/** task_pause on its own so taskEditTools stays within the long-method budget. */
private fun taskPauseTool(runner: TaskRunner): PhoneTool =
    object : SimpleTool(
        "task_pause",
        "automation",
        Risk.WRITE,
        "Pause (paused=true) or resume (paused=false) an automation task without deleting it.\nPolicy: runs directly.",
        {
            string("id", "Task id from task_list", required = true)
            boolean("paused", "true pauses, false resumes", required = true)
        },
    ) {
        override suspend fun run(
            args: Args,
            ctx: ToolContext,
        ): ToolResult {
            val id = args.reqStr("id")
            val paused = args.bool("paused") ?: return ToolResult("paused is required", Effect.FAILED)
            val old =
                runner.store.all().firstOrNull { it.id == id }
                    ?: return ToolResult("NOT_FOUND: no task $id; see task_list.", Effect.FAILED)
            if (old.enabled == !paused) return ToolResult("$id is already ${if (paused) "paused" else "on"}.", Effect.NO_CHANGE)
            runner.upsert(old.copy(enabled = !paused))
            return ToolResult(if (paused) "Paused $id." else "Resumed $id.", Effect.CHANGED)
        }
    }

/** task_cancel_run on its own so taskEditTools stays within the long-method budget. */
private fun taskCancelRunTool(runner: TaskRunner): PhoneTool =
    object : SimpleTool(
        "task_cancel_run",
        "automation",
        Risk.WRITE,
        "Cancel a queued or running task run (run id from task_history), e.g. one that is stuck.\nPolicy: runs directly.",
        { string("run_id", "Run id (or its first 8 characters) from task_history", required = true) },
    ) {
        override suspend fun run(
            args: Args,
            ctx: ToolContext,
        ): ToolResult {
            val prefix = args.reqStr("run_id").trim()
            val live = setOf(RunState.QUEUED, RunState.RUNNING)
            val matches = runner.runHistory.value.filter { it.id.startsWith(prefix) && it.state in live }
            val run =
                matches.singleOrNull() ?: return ToolResult(
                    if (matches.isEmpty()) "NOT_FOUND: no queued or running run $prefix." else "AMBIGUOUS: give more of the run id.",
                    Effect.FAILED,
                )
            return if (runner.cancelRun(run.id)) {
                ToolResult("Cancelled run ${run.id.take(8)} (${run.request.name}).", Effect.CHANGED)
            } else {
                ToolResult("Run ${run.id.take(8)} could not be cancelled (it may have just finished).", Effect.FAILED)
            }
        }
    }

private typealias RunState = TaskRunState
