package dev.clavent.engine

import android.content.Context
import android.content.Intent
import dev.clavent.ClaventApp
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.automation.AlarmReceiver
import dev.clavent.automation.TaskRunner
import dev.clavent.automation.TaskStore
import dev.clavent.automation.bindSelfScheduling
import dev.clavent.chat.ChatSession
import dev.clavent.diag.DiagLog
import dev.clavent.goals.GoalTalk
import dev.clavent.keepalive.TokenStore
import dev.clavent.mcp.RemoteMcpServer
import dev.clavent.mcp.RemoteMcpTokens
import dev.clavent.mcp.VaultRef
import dev.clavent.memoryAuto
import dev.clavent.notify.QuietHours
import dev.clavent.policy.DshApprovals
import dev.clavent.policy.TaskCalls
import dev.clavent.settings.SecretStore
import dev.clavent.tools.approve.ApproveTool
import dev.clavent.tools.notify.NotificationStore
import dev.clavent.usage.UsageStore
import java.io.File

/**
 * Every engine approval card: hardline, then the approval center (auto/full mode), audited. Chat sessions are
 * never task sessions, so the task allow-list is empty here.
 */
internal fun wireChatApprovals(app: ClaventApp): DshApprovals =
    DshApprovals(
        approvals = app.approvals,
        audit = app.audit::write,
        taskAllow = { null },
        strings = { res, arg -> if (arg == null) app.getString(res) else app.getString(res, arg) },
        dshHome = File(app.filesDir, "dsh-home").path,
        engineRoot = File(app.filesDir, "engine").path,
        timeoutMs = DshApprovals.DEFAULT_TIMEOUT_MS,
        ownerGate = app.ownerGate::allow,
        titleRes = { tool -> ApproveTool.titleRes(tool) },
    )

internal fun wireChatEngine(app: ClaventApp): EngineConnection =
    EngineConnection(
        app,
        app.dshApprovals::answer,
        busy = { app.chat.anyBusy.value },
        route = app.routes::main,
        questions = app.questions,
        launchValues = {
            val servers = app.remoteMcp.all()
            EngineLaunchValues(
                phoneMcpToken = TokenStore.get(app),
                personality = app.settings.personality.value,
                providers = app.dshProviders.engineProviders(),
                keys = app.dshProviders.keys(),
                mcpTokens = mcpTokens(app, servers),
                remoteMcpServers = servers,
                lightRoute = app.routes.lightCode(),
            )
        },
    )
        .also { it.wireLimits({ app.approvals.fullActive.value }) { app.settings.agentLimits.value } }

/** The keys an engine start hands to the servers; a GitHub sign-in that is about to end is renewed first (ADR-0129). */
private fun mcpTokens(
    app: ClaventApp,
    servers: List<RemoteMcpServer>,
): Map<String, String> {
    if (servers.any { it.enabled && it.auth == VaultRef.GITHUB }) app.github.renew()
    return RemoteMcpTokens(app.secrets).forServers(servers)
}

internal fun wireChat(app: ClaventApp): ChatSession {
    val chat =
        ChatSession(
            app, { app.settings.speakReplies.value && app.showing },
            onTurnEnd = { provider, model, cost, tokens ->
                val now = System.currentTimeMillis()
                app.usage.add(UsageStore.Entry(now, "dsh", model, cost, tokens, provider))
            },
            dshEngine = app.dshEngine,
            dshRoute = app.routes::main,
            onTurnOutcome = { outcome ->
                app.modelOutcomes.record(outcome)
                if (outcome != null && !outcome.ok && ModelVision.rejected(outcome.error)) {
                    val provider = outcome.route.substringBefore('/')
                    val model = outcome.route.substringAfter('/', "")
                    if (model.isNotBlank()) {
                        app.dshProviders.profiles.update(provider, model) { profile ->
                            profile.copy(probes = profile.probes + (ModelFeature.VISION to false))
                        }
                    }
                }
            },
            credentialCheck = { app.routes.blockFor(it) },
            sessionRoute = app.settings::sessionRoute,
            rememberSessionRoute = app.settings::rememberSessionRoute,
            routeUsable = app.routes::usable,
            trace = app.traces,
            voice = app.voice,
            decisions = app.decisions,
            navPaths = app.navPaths,
        ).also { it.memoryAuto = app.memoryAuto() }
    // ADR-0053: while a lock-screen session is unverified every message tells the model not to share personal things.
    chat.turnPrefix = { app.ownerGate.lockedNote().orEmpty() }
    chat.approvals = app.approvals
    chat.backupRoutes = { app.settings.backupRoutes.value }
    chat.visionRoute = { app.settings.visionRoute.value }
    return chat
}

/**
 * dsh tasks: each run is its own `libdshnode.so` process (never the chat's :engine); its approvals are the
 * task's allow-list after hardline and the engine-file guard, never the approval center.
 */
internal fun wireTaskEngine(app: ClaventApp): TaskEngine =
    TaskEngine(
        launcher =
            TaskEngineLauncher(
                app,
                dev.clavent.engine.engineProviders(app, app.dshProviders),
                SecretStore(app),
                { app.settings.personality.value },
                { app.routes.lightCode() },
                { mcpTokens(app, it) },
            ),
        decisions = app.decisions,
        approvalsFor = { allowed ->
            DshApprovals.forTask(
                allowed = allowed,
                audit = app.audit::write,
                dshHome = File(app.filesDir, "dsh-home").path,
                engineRoot = File(app.filesDir, "engine").path,
            )::answer
        },
        taskCalls = TaskCalls.shared,
        cwd = File(app.filesDir, "home").path,
        texts =
            object : TaskEngine.Texts {
                override fun timedOut(seconds: Long) = app.getString(R.string.task_engine_timed_out, seconds.toInt())

                override fun engineClosed() = app.getString(R.string.task_engine_closed)

                override fun noAnswer() = app.getString(R.string.task_engine_no_answer)

                override fun needsCheck(unconfirmed: String?) = listOfNotNull(app.getString(R.string.task_result_check), unconfirmed).joinToString("\n")

                override fun notificationFailed() = app.getString(R.string.task_notification_unconfirmed)
            },
        log = { DiagLog.log("task-engine", it) },
        route = app.routes::main,
        onEvent = { session, event -> app.chat.recordDshEvent(session, event) },
        onStream = { session, events ->
            if (!session.startsWith("auto_oneshot-")) {
                events.forEach {
                    app.jobSteps.accept(session, it)
                    app.goals.engine(session, it)
                    app.opportunity.engine(session, it)
                    app.exam.engine(session, it)
                }
            }
        },
        trace = app.traces,
        nameOf = app::taskName,
        windowScope = app.scope,
    )
        .also {
            it.agentLimits = { app.settings.agentLimits.value }
            it.taskLimits = GoalTalk::limits
        }

internal fun wireTasks(
    app: ClaventApp,
    taskEngine: TaskEngine,
): TaskRunner =
    TaskRunner(
        app,
        TaskStore(app.filesDir), app.chat.history,
        taskEngine = taskEngine, dshRoute = app.routes::main,
        credentialCheck = app.routes::blockFor,
        chatBusy = { app.chat.busy.value },
        hold = app.hold,
        notifications = NotificationStore.shared.posted,
        alarmIntent = { ctx, id ->
            Intent(ctx, AlarmReceiver::class.java)
                .putExtra(AlarmReceiver.EXTRA_TASK, id)
        },
        openIntent = { ctx ->
            Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        },
        quietHours = {
            QuietHours.active(
                app.getSharedPreferences(QuietHours.PREFS, Context.MODE_PRIVATE),
            )
        },
    ).also { runner ->
        // An alarm-woken process has no connector engine; KeepAliveService builds it (retried).
        runner.ensureConnectors = { dev.clavent.keepalive.KeepAliveService.start(app) }
        bindSelfScheduling(runner, app)
    }
