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
import dev.clavent.memoryAuto
import dev.clavent.notify.QuietHours
import dev.clavent.policy.DshApprovals
import dev.clavent.setup.FirstModel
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

internal fun wireChatEngine(app: ClaventApp): DshEngine = BrainEngine(app.scope, wireBrainChat(app))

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
                    val route = DshRoute(outcome.route.substringBefore('/'), outcome.route.substringAfter('/', ""))
                    if (route.model.isNotBlank()) app.routes.blind(route)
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
    // The user's own backups first; then, for the free service, its other free models with the same key.
    chat.backupRoutes = {
        val now = chat.current.value.route().route
        val known = app.dshProviders.catalog().definitions().firstOrNull { it.id == now.provider }?.models.orEmpty()
        app.settings.backupRoutes.value + FirstModel.standIns(now.provider, now.model, known).map { DshRoute(now.provider, it) }
    }
    val sample = BridgeSample(java.io.File(app.noBackupFilesDir, "bridge-samples"))
    chat.bridgeSample = { session, command ->
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val parts = command.split(' ')
            if (parts.size != 4 || parts[1] !in setOf("sample", "status")) return@withContext null
            val server =
                app.remoteMcp.all().singleOrNull { it.id == parts[2] && it.enabled && it.invalidReason == null }
                    ?: return@withContext null
            val status =
                sample.request(server.id, parts[3], parts[1] == "sample") { name, args ->
                    val remote = app.brain.chatHands.remote
                    remote.ready()
                    if (remote.tools.none { it.name == name && it.risk != dev.clavent.mcp.Risk.READ }) {
                        null
                    } else {
                        remote.call(session, name, args)
                    }
                }
            app.getString(
                when (status) {
                    BridgeSample.Status.PENDING -> R.string.bridge_pending
                    BridgeSample.Status.COMPLETED -> R.string.bridge_complete
                    BridgeSample.Status.REFUSED -> R.string.bridge_refused
                    BridgeSample.Status.INVALID -> R.string.bridge_usage
                },
            )
        }
    }
    chat.advise = { message, main, fixed, sensitive ->
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val prices = app.usage.recentCosts()
            val profiles = app.dshProviders.profiles.all.value
            val last = app.modelOutcomes.last.value
            val choice =
                RouteAdvice.choose(
                    message, main, app.settings.lightRoute.value, fixed, sensitive,
                    price = { prices[it.provider to it.model] },
                    available = { app.routes.usable(it) },
                    successful = { route -> last?.takeIf { it.route == routeKey(route) }?.ok },
                    levels = { route ->
                        val profile = profiles[route.provider]?.get(route.model) ?: ModelProfile()
                        when (profile.resolve(route.model, ModelFeature.REASONING).state) {
                            Support.NO -> emptyList()
                            Support.YES -> if (route.model.startsWith("gpt-5") || route.model.startsWith("o3")) ThinkLevels.UNKNOWN.ids else listOf("unknown")
                            Support.UNKNOWN -> listOf("unknown")
                        }
                    },
                )
            val store = CrewStore(app.filesDir)
            val team = recommendedAgents(message, store.templates())
            val routes = crewRoutes(store.state(), app.settings.subagentRoute.value)
            val helpers =
                team.map { id ->
                    val r = routes[id] ?: choice.route
                    prices[r.provider to r.model]
                }
            choice.copy(
                estimate =
                    RouteAdvice.estimate(
                        prices[choice.route.provider to choice.route.model], helpers,
                        if (choice.reason == "complex" || team.isNotEmpty()) 1 else 0,
                    ),
            )
        }
    }
    chat.visionRoute = { app.settings.visionRoute.value }
    chat.sees = app.routes::sees
    return chat
}

/** Background work; its approvals are the task's allow-list after hardline, never the approval center. */
internal fun wireTaskEngine(app: ClaventApp): StoppableTaskEngine =
    wireBrain(
        app,
        object : TaskTexts {
            override fun engineClosed() = app.getString(R.string.task_engine_closed)

            override fun noAnswer() = app.getString(R.string.task_engine_no_answer)

            override fun needsCheck(unconfirmed: String?) = listOfNotNull(app.getString(R.string.task_result_check), unconfirmed).joinToString("\n")

            override fun notificationFailed() = app.getString(R.string.task_notification_unconfirmed)

            override fun trouble(why: ChatTrouble) = app.troubleText(why)
        },
    )

/** One event of background work, told to every part of the app that follows such work; the app's own quick questions are nobody's. */
internal fun ClaventApp.heard(
    session: String,
    event: dev.clavent.chat.StreamEvent,
) {
    if (session.startsWith("auto_oneshot-")) return
    jobSteps.accept(session, event)
    goals.engine(session, event)
    opportunity.engine(session, event)
    exam.engine(session, event)
}

internal fun wireTasks(
    app: ClaventApp,
    taskEngine: DshTaskEngine,
): TaskRunner =
    TaskRunner(
        app,
        TaskStore(app.filesDir), app.chat.history,
        taskEngine = taskEngine, dshRoute = app.routes::main,
        credentialCheck = app.routes::blockFor,
        chatBusy = app::chatWorks,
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
