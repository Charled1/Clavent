package dev.clavent.tools.automation

import dev.clavent.automation.AgentTask
import dev.clavent.automation.TaskOrigin
import dev.clavent.automation.TaskRunner
import dev.clavent.automation.TaskToolSelection
import dev.clavent.automation.Trigger
import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SchemaBuilder
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.schema
import dev.clavent.tools.R
import kotlinx.serialization.json.JsonObject
import java.time.LocalDateTime
import java.time.ZoneId

private abstract class SimpleTool(
    override val name: String,
    override val risk: Risk,
    override val group: String,
    override val description: String,
    build: SchemaBuilder.() -> Unit = {},
) : PhoneTool {
    private val built = schema(build)
    override val inputSchema: JsonObject = built.first
    override val needsUnlock = false

    override suspend fun execute(
        args: JsonObject,
        ctx: ToolContext,
    ) = run(Args(args, built.second), ctx)

    abstract suspend fun run(
        args: Args,
        ctx: ToolContext,
    ): ToolResult
}

/** [origin]: the chat an agent call binds to right now, or null (E2, [dev.clavent.automation.Origin]). */
fun automationTools(
    runner: TaskRunner,
    origin: () -> String? = { null },
): List<PhoneTool> =
    listOf(
        object : SimpleTool(
            "task_list",
            Risk.READ,
            "automation",
            "List automation tasks (scheduled or triggered prompts that Claude runs on its own), " +
                "with trigger, state and last result.\nPolicy: read runs directly.",
        ) {
            override suspend fun run(
                args: Args,
                ctx: ToolContext,
            ): ToolResult {
                val tasks = runner.store.all()
                if (tasks.isEmpty()) return ToolResult("No tasks.", Effect.NO_CHANGE)
                val list =
                    tasks.joinToString("\n") { t ->
                        "${t.id} | ${t.name} | ${t.origin} | ${runner.describe(t.trigger)} | " +
                            "${if (t.enabled) "on" else "off"} | runs=${t.budget.maxRunsPerDay}/d | " +
                            "gap=${t.budget.minGapMinutes}m exp=${t.expiresAt ?: 0} | " +
                            "last=${t.lastResult?.take(80) ?: "never"}"
                    }
                return ToolResult(list, Effect.NO_CHANGE)
            }
        },
        object : SimpleTool(
            "task_create",
            Risk.WRITE,
            "automation",
            "Follow the bundled otomasyon-kurucu skill for the exact trigger fields, quiet hours and examples. " +
                "Create an automation task: Claude will run `prompt` by itself on the trigger and notify the user " +
                "of the result. trigger: daily (time HH:mm), weekly (days 1=Mon…7=Sun plus time), " +
                "interval (minutes ≥ 5), notification (packageName and/or contains), event (event_kind: " +
                "notification, app_foreground, charging, screen_on, screen_off or network; " +
                "packageName/contains filter the notification kind), once (at: yyyy-MM-dd HH:mm local; " +
                "fires once, possibly minutes late), manual. remind_only=true (only with once; recurring " +
                "reminders are not supported): at that time the app posts `prompt` as a plain reminder " +
                "notification and Claude does not run; use it for \"remind me …\" requests and write " +
                "`prompt` as the reminder text itself. condition: an optional rule evaluated by the model " +
                "against the previous run's result (e.g. \"tell me only if the price dropped by 50\"); when " +
                "it does not hold, the task writes a single line \"koşul sağlanmadı\" instead of the normal result. " +
                "Write the prompt so it stands alone (it runs in a fresh session). deliver: notify (default) " +
                "or feed (result goes to the Proactive feed). allowed_tools: comma-separated tools allowed " +
                "without asking; empty denies gated tools.\n" +
                "Policy: always asks on the phone unless auto-approve is on.",
            {
                string("name", "Short name", required = true)
                string("prompt", "What to do each time", required = true)
                string(
                    "trigger",
                    "Trigger type",
                    required = true,
                    enum = listOf("daily", "weekly", "interval", "notification", "once", "manual", "event"),
                )
                string("days", "weekly only: comma-separated ISO days, 1=Monday … 7=Sunday, e.g. 1,3,5")
                string("time", "HH:mm for daily")
                integer("minutes", "Minutes for interval (≥ 5)")
                string("packageName", "App package for notification triggers, e.g. com.whatsapp")
                string("contains", "Text the notification must contain")
                string("at", "yyyy-MM-dd HH:mm (local) for once")
                string("event_kind", "event only: notification/app_foreground/charging/screen_on/screen_off/network")
                boolean("remind_only", "Plain reminder: post `prompt` as a notification at that time, without running Claude")
                string(
                    "condition",
                    "Optional rule checked by the model against the previous result, e.g. 'tell me only if the price dropped by 50'",
                )
                string(
                    "allowed_tools",
                    "Comma-separated tools this unattended task may use: bash, read, write, notif_read, " +
                        "mcp__phone__notif_reply, task_create… Empty means no approval-gated tool may run.",
                )
                string("deliver", "notify (default) or feed (result goes to the Proactive feed)", enum = listOf("notify", "feed"))
            },
        ) {
            override suspend fun run(
                args: Args,
                ctx: ToolContext,
            ): ToolResult {
                val task =
                    taskFromArgs(args, LocalDateTime.now(), origin()).getOrElse {
                        return ToolResult("Invalid trigger: ${it.message}", Effect.FAILED)
                    }
                val trigger = task.trigger
                if (!runner.agentJobsEnabled()) return ToolResult("Agent-created jobs are turned off.", Effect.FAILED)
                if (!ctx.requestApproval(
                        runner.text(R.string.auto_approve_title),
                        "${task.name}\n${runner.describe(trigger)}\n\n${task.prompt}",
                    )
                ) {
                    return ToolResult("The user declined creating this task.", Effect.NEEDS_USER)
                }
                runner.upsert(task)
                return ToolResult("Created task ${task.id} (${runner.describe(trigger)}).", Effect.CHANGED)
            }
        },
        object : SimpleTool(
            "task_delete",
            Risk.WRITE,
            "automation",
            "Delete an automation task by id.\nPolicy: runs directly.",
            { string("id", "Task id from task_list", required = true) },
        ) {
            override suspend fun run(
                args: Args,
                ctx: ToolContext,
            ): ToolResult {
                val id = args.reqStr("id")
                return if (runner.store.delete(id)) {
                    runner.refresh()
                    ToolResult("Deleted $id.", Effect.CHANGED)
                } else {
                    ToolResult("No task $id.", Effect.FAILED)
                }
            }
        },
        object : SimpleTool(
            "task_run",
            Risk.WRITE,
            "automation",
            "Run an automation task now (in the background; the result arrives as a notification).\nPolicy: runs directly.",
            {
                string("id", "Task id from task_list", required = true)
                boolean("urgent", "Only when the user requests urgency. Go before normal queued tasks without interrupting running work.")
            },
        ) {
            override suspend fun run(
                args: Args,
                ctx: ToolContext,
            ): ToolResult {
                val id = args.reqStr("id")
                if (runner.store.all().none { it.id == id }) return ToolResult("No task $id.", Effect.FAILED)
                runner.run(id, origin = origin(), urgent = args.bool("urgent") == true)
                return ToolResult("Started $id.", Effect.CHANGED)
            }
        },
    )

/** The task task_create would make from [args]. Public since :tools extraction (G2/A1). */
fun taskFromArgs(
    args: Args,
    now: LocalDateTime,
    origin: String? = null,
): Result<AgentTask> {
    val trigger =
        Trigger(
            args.reqStr("trigger"),
            args.str("time"),
            args.int("minutes"),
            args.str("packageName"),
            args.str("contains"),
            args.str("at"),
            args.str("days")?.split(',')?.mapNotNull { it.trim().toIntOrNull() }?.takeIf { it.isNotEmpty() },
            args.str("event_kind"),
        )
    trigger.validate(now)?.let { return Result.failure(IllegalArgumentException(it)) }
    if (args.bool("remind_only") == true && trigger.type != "once") {
        return Result.failure(
            IllegalArgumentException("remind_only yalnızca once tetikleyicisiyle kullanılır"),
        )
    }
    return Result.success(
        AgentTask(
            name = args.reqStr("name"),
            prompt = args.reqStr("prompt"),
            trigger = trigger,
            remindOnly = args.bool("remind_only") == true,
            condition = args.str("condition")?.takeIf { it.isNotBlank() },
            allowedTools = TaskToolSelection.parse(args.str("allowed_tools").orEmpty()),
            deliver = if (args.str("deliver") == AgentTask.DELIVER_FEED) AgentTask.DELIVER_FEED else AgentTask.DELIVER_NOTIFY,
            originSession = origin,
            // B3: created by the agent (this tool always asks first), so it is badged, listed separately and
            // expires after the default agent lifetime unless the user edits it.
            origin = TaskOrigin.AGENT,
            expiresAt =
                now.plusDays(TaskOrigin.AGENT_EXPIRY_DAYS.toLong())
                    .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
        ),
    )
}
