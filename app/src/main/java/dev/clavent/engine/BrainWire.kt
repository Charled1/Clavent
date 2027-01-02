package dev.clavent.engine

import dev.clavent.BuildConfig
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.brain.BrainDesk
import dev.clavent.brain.BrainNative
import dev.clavent.brain.ModelPlace
import dev.clavent.brain.SentFiles
import dev.clavent.chat.SkillShelf
import dev.clavent.chat.StreamEvent
import dev.clavent.chatgpt.ChatGptPlan
import dev.clavent.diag.DiagLog
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PendingWrites
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.RemoteMcpServer
import dev.clavent.mcp.RemoteMcpTokens
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolRegistry
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.VaultRef
import dev.clavent.policy.ApprovalAnswer
import dev.clavent.policy.DshApprovals
import dev.clavent.policy.Outbound
import dev.clavent.policy.TaskCalls
import dev.clavent.ui.ApprovalLook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.util.Locale
import java.util.UUID

/** One brain per process, made when the first work comes, with everything its work may reach for. */
internal class BrainParts(private val app: ClaventApp) {
    val desk by lazy { BrainDesk(app.scope) { BrainNative(File(app.filesDir, "beyin"), it) } }
    private val home = File(app.filesDir, "home")
    val terminal = HiddenTerminal(File(app.applicationInfo.nativeLibraryDir, "libclavent_terminal.so"), home)

    /** Lessons, gaps and the diary of the work: the same books the pages of the app read. */
    val books by lazy {
        val notes = app.assets.list(NOTES).orEmpty().associateWith { name -> app.assets.open("$NOTES/$name").use { it.reader().readText() } }
        AgentBooks(File(app.filesDir, "dsh-home/android"), notes, BuildConfig.VERSION_NAME, drafts = dev.clavent.chat.SkillDrafts(app.filesDir))
    }
    private val web = WebReach(::searchPlaces)

    /** Judged by the grant of the work that asks. */
    private val taskGate: suspend (ApprovalRequest) -> ApprovalAnswer = { req ->
        val allowed = currentCoroutineContext()[TaskCalls.Grant]?.allowed.orEmpty()
        DshApprovals.forTask(allowed, app.audit::write, File(app.filesDir, "dsh-home").path, File(app.filesDir, "engine").path).answer(req)
    }

    /** In a chat the user is there: a card asks. */
    private val chatGate: suspend (ApprovalRequest) -> ApprovalAnswer = { app.dshApprovals.answer(it) }

    /** What one kind of work holds in its hands, behind its own gate. */
    inner class Hands(
        background: Boolean,
        private val gate: suspend (ApprovalRequest) -> ApprovalAnswer,
        /** A look at the web is not asked about in a chat, unless its address could carry private things away. */
        private val webAsks: (JsonObject) -> Boolean,
    ) {
        private val waits = !background
        private val writes =
            ExternalWrites(PendingWrites(File(app.noBackupFilesDir, "pending-writes")), background) { name ->
                app.approvals.request(name, app.getString(R.string.retry_unknown_title), app.getString(R.string.retry_unknown_detail) + "\n\n" + name)
            }
        private val bench = Workbench(terminal, home, gate, writes, app.fileOpener::shown)
        val remote = RemoteTools(app.scope, ::servers, gate, writes, { DiagLog.log("remote", it) })

        /** Empty until the phone's own tools are ready. */
        fun tools(): List<PhoneTool> {
            val phone = ToolRegistry.liveHandler?.all.orEmpty()
            if (phone.isEmpty()) return phone
            return phone + (if (terminal.available) bench.tools else emptyList()) + web.tools + remote.tools + skills()
        }

        /** In a chat a question stays until it is answered; only what holds the screen or a price is asked for a minute. */
        suspend fun call(
            session: String,
            name: String,
            args: JsonObject,
        ): ToolResult = if (waits && ApprovalLook.keeps(name)) withContext(TaskCalls.Patient()) { run(session, name, args) } else run(session, name, args)

        private suspend fun run(
            session: String,
            name: String,
            args: JsonObject,
        ): ToolResult =
            when {
                name == SkillReader.NAME -> skills().read(args)
                bench.has(name) -> bench.call(session, name, args)
                web.has(name) -> webCall(session, name, args)
                remote.has(name) -> remote.call(session, name, args)
                else -> ToolRegistry.liveHandler?.call(name, args) ?: ToolResult("the phone tools are not ready", Effect.FAILED)
            }

        private suspend fun webCall(
            session: String,
            name: String,
            args: JsonObject,
        ): ToolResult {
            if (webAsks(args)) {
                val answer = gate(ApprovalRequest(session, name, null, args))
                if (!answer.allowed) {
                    val why = listOfNotNull(answer.refusal?.message(name), answer.detail).joinToString(" ").ifEmpty { "not approved" }
                    return ToolResult("The call to \"$name\" was not run: $why", Effect.NEEDS_USER)
                }
            }
            val tool = web.tools.first { it.name == name }
            return try {
                tool.execute(args, Workbench.NOBODY)
            } catch (e: ToolArgumentException) {
                ToolResult(e.message.orEmpty(), Effect.FAILED)
            }
        }
    }

    val taskHands = Hands(background = true, gate = taskGate) { true }
    val chatHands = Hands(background = false, gate = chatGate) { args -> (args["url"] as? JsonPrimitive)?.contentOrNull?.let { Outbound.addressAsks(it) } == true }

    private fun servers(): List<Pair<RemoteMcpServer, String?>> {
        val all = app.remoteMcp.all().filter { it.enabled }
        // A GitHub sign-in that is about to end is renewed first (ADR-0129).
        if (all.any { it.auth == VaultRef.GITHUB }) app.github.renew()
        val keys = RemoteMcpTokens(app.secrets)
        return all.map { it to keys.of(it) }
    }

    /** The main model's service first, then the user's others. */
    private fun searchPlaces(): List<SearchPlace> {
        val main = app.routes.main()
        val rest = app.dshProviders.catalog().definitions().filter { it.id != main.provider && app.dshProviders.hasKey(it.id) }.mapNotNull { s -> s.models.firstOrNull()?.let { DshRoute(s.id, it) } }
        return (listOf(main) + rest).mapNotNull { r -> placeOf(app, r)?.let { SearchPlace(it, r.model) } }
    }

    private fun skills() = SkillReader(SkillShelf(app.filesDir))

    private companion object {
        const val NOTES = "knowledge"
    }
}

/** The chats on the brain. */
internal fun wireBrainChat(app: ClaventApp): BrainChat =
    BrainChat(
        home = File(app.filesDir, "beyin-sohbet"),
        scope = app.scope,
        desk = { app.brain.desk },
        placeOf = { placeOf(app, it) },
        route = app.routes::main,
        phone = { app.brain.chatHands.tools() },
        call = { session, name, args -> app.brain.chatHands.call(session, name, args) },
        system = { BrainPrompt.chat(app.settings.personality.value, Locale.getDefault().toLanguageTag()) },
        crew = { CrewStore(app.filesDir).templates() + SubagentTemplateStore(app.filesDir).userTemplates() },
        routeOf = { id -> crewRoutes(CrewStore(app.filesDir).state(), app.settings.subagentRoute.value, SubagentTemplateStore(app.filesDir).userTemplates().map { it.id })[id] },
        logged = { File(app.filesDir, "beyin/$it.jsonl").exists() },
        files = { route, loose ->
            SentFiles(app.fileOpener::open, app.routes.sees(route) != false, loose, ModelVision::rejected) { app.routes.blind(route) }
        },
        past = { session ->
            withContext(Dispatchers.IO) {
                app.chat.dshHistory.transcript(session).mapNotNull {
                    when (it) {
                        is StreamEvent.UserText -> true to it.text
                        is StreamEvent.Text -> false to it.text
                        else -> null
                    }
                }
            }
        },
        runs = { BrainNative.available },
        trouble = { app.troubleText(it) },
        books = app.brain.books,
        ask = app.questions::ask,
        spendingCaps = {
            CrewStore(app.filesDir).state()
        },
        allowReview = { route ->
            withContext(TaskCalls.UserOnly() + TaskCalls.Patient()) {
                app.approvals.request("review_outcome", app.getString(R.string.review_title), app.getString(R.string.review_scope, route.provider, route.model))
            }
        },
        unverifiedText = app.getString(R.string.task_result_check),
        approveChange = { tool, step ->
            withContext(TaskCalls.UserOnly() + TaskCalls.Patient()) {
                app.approvals.request(
                    tool,
                    app.getString(R.string.plan_change_title),
                    app.getString(R.string.plan_change_detail, step.take(240), tool),
                )
            }
        },
        prepare = app.brain.chatHands.remote::ready,
        terminal = app.brain.terminal,
    )

/** Background work on the same brain. */
internal fun wireBrain(
    app: ClaventApp,
    texts: TaskTexts,
): BrainTaskEngine {
    val brain = app.brain
    return BrainTaskEngine(
        cool = {
            dev.clavent.automation.awaitCooling({ dev.clavent.automation.thermalLevel(app) }) {
                kotlinx.coroutines.delay(30_000L)
            }
        },
        desk = { brain.desk },
        placeOf = { placeOf(app, it) },
        route = app.routes::main,
        phone = { brain.taskHands.tools() },
        call = { name, args -> brain.taskHands.call(TASK_SESSION, name, args) },
        system = { allowed -> BrainPrompt.background(allowed, app.settings.personality.value, Locale.getDefault().toLanguageTag()) },
        taskCalls = TaskCalls.shared,
        texts = texts,
        onEvent = { session, event -> app.chat.recordDshEvent(session, event) },
        onStream = { session, events -> events.forEach { app.heard(session, it) } },
        trace = app.traces,
        nameOf = app::taskName,
        log = { DiagLog.log("brain", it) },
        runs = { BrainNative.available },
        books = brain.books,
        prepare = brain.taskHands.remote::ready,
        files = { route -> SentFiles(app.fileOpener::open, app.routes.sees(route) != false, emptyList(), ModelVision::rejected) { app.routes.blind(route) } },
    )
}

private const val TASK_SESSION = "auto_beyin"

/** A number for this run of the app; it says nothing about the user or the phone. */
private val RUN_MARK = UUID.randomUUID().toString().replace("-", "")

/** Why no work can start, in the user's words. */
internal fun ClaventApp.troubleText(why: ChatTrouble): String =
    getString(
        when (why) {
            ChatTrouble.NO_KEY -> R.string.trouble_no_key
            ChatTrouble.NO_TOOLS -> R.string.trouble_no_tools
            ChatTrouble.NO_BRAIN -> R.string.trouble_no_brain
        },
    )

/** Only a service the user gave a key for (or one that needs none). */
private fun placeOf(
    app: ClaventApp,
    route: DshRoute,
): ModelPlace? {
    val spec = app.dshProviders.catalog().definitions().firstOrNull { it.id == route.provider } ?: return null
    if (spec.id == ChatGptPlan.PROVIDER) app.chatGpt.renew()
    val key = app.dshProviders.keys()[spec.id]
    if (spec.requiresKey && key == null) return null
    val extra = ModelDiscovery.sessionHeader(spec.baseUrl)?.let { mapOf(it to RUN_MARK) }.orEmpty()
    return ModelPlace(spec.api, spec.baseUrl.trim(), key, extra)
}
