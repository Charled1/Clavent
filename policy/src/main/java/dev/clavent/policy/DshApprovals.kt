package dev.clavent.policy

import dev.clavent.diag.ContentRedaction
import dev.clavent.diag.DiagLog
import dev.clavent.engine.ApprovalRequest
import dev.clavent.memory.MemoryContentPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.concurrent.atomic.AtomicInteger

/**
 * Every approval card the embedded dsh engine raises passes through here, in this order:
 * 1. hardline: shell commands go through [Hardline.blockedShell]; shell commands and file writes that touch the
 *    engine's own files ([dshHome], [engineRoot]) are refused — a higher dsh config layer could otherwise switch
 *    off the engine-side guard. Runs before anything else, so neither full-approval mode nor a task allow-list
 *    can lift it;
 * 2. task calls: only [taskAllow]; the user is never asked and neither approval mode applies. With [taskOnly] (the
 *    task engine's own peer, see [forTask]) every call is a task call whatever its session id; otherwise sessions
 *    named `auto_<taskId>_<uuid>` are;
 * 3. everything else: [approvals] (the phone's approval center decides auto/full mode), bounded by [timeoutMs] unless
 *    the call is patient ([TaskCalls.Patient]: a chat waits for its user).
 * Every decision is written to [audit] (command text goes there, never to DiagLog).
 */
class DshApprovals(
    private val approvals: Approvals,
    private val audit: (String) -> Unit,
    private val taskAllow: (sessionId: String) -> Set<String>?,
    /** Localized card titles: (resource, optional format argument). Production passes context.getString. */
    private val strings: (Int, String?) -> String,
    /** `<filesDir>/dsh-home` (DSH_HOME): config layers incl. `android/app-layer.patch.yml`. */
    dshHome: String,
    /** `<filesDir>/engine`: the unpacked engine bundles. */
    engineRoot: String,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    /** This peer belongs to a task engine: every request is decided by [taskAllow] alone; [approvals] is never used. */
    private val taskOnly: Boolean = false,
    /** ADR-0053: engine shell/file/read/remote-MCP calls of a lock-screen session; false = the owner did not confirm. */
    private val ownerGate: (suspend (String) -> Boolean)? = null,
    /**
     * Card title resource for a tool name (G2/A1 seam): production passes ApproveTool.titleRes
     * (app R strings); the default keeps the tool name as the format argument with no resource.
     */
    private val titleRes: (String) -> Pair<Int, String?> = { name -> 0 to name },
) {
    private val guard =
        EngineFilesGuard(dshHome, engineRoot, protectedPaths(dshHome.replace('\\', '/').trimEnd('/').substringBeforeLast('/')))

    /**
     * Audit writes that failed (report B): the decision itself always stands, but the failure is counted
     * here and logged by exception class only, so the Diagnostics screen can surface it.
     */
    private val auditFailures = AtomicInteger(0)
    val auditFailureCount: Int get() = auditFailures.get()

    suspend fun decide(req: ApprovalRequest): Boolean = answer(req).allowed

    /** Never throws (except cancellation): any internal failure is an audited DENY with its reason (A9). */
    suspend fun answer(req: ApprovalRequest): ApprovalAnswer =
        try {
            decideOrThrow(req)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            deny(req, Refusal.ERROR, "internal error: ${e.javaClass.simpleName}", "?")
        }

    private fun deny(
        req: ApprovalRequest,
        refusal: Refusal,
        via: String,
        detail: String,
        why: String? = null,
    ): ApprovalAnswer {
        record(req, false, via, detail)
        return ApprovalAnswer(false, refusal, why)
    }

    private suspend fun decideOrThrow(req: ApprovalRequest): ApprovalAnswer {
        val kind = kindOf(req.toolName)
        val detail = detailFor(kind, req.toolName, req.input)
        refusal(kind, req.toolName, req.input)?.let { return deny(req, Refusal.HARDLINE, "hardline: $it", detail, why = it) }
        if (taskOnly || req.sessionId.startsWith(TASK_PREFIX)) {
            val allowed = taskAllow(req.sessionId)?.contains(req.toolName) == true
            record(req, allowed, "task allow-list", detail)
            return if (allowed) ApprovalAnswer.ALLOWED else ApprovalAnswer.refused(Refusal.TASK_ALLOW_LIST)
        }
        if (ownerGate != null && ownerGated(req.toolName) && !ownerGate.invoke(req.toolName)) {
            return deny(req, Refusal.OWNER_UNVERIFIED, "owner not confirmed", detail)
        }
        // Chat reads never asked before they reached the app; past the secret-path guard they still do not. Task
        // reads above are different: an unattended run may only read what its allow-list explicitly grants.
        if (kind == Kind.READ) {
            record(req, true, "read", detail)
            return ApprovalAnswer.ALLOWED
        }
        val (res, arg) = titleRes(kind.claudeName ?: req.toolName)
        val title = strings(res, arg)
        val answer =
            try {
                val ask = suspend { approvals.ask("dsh_${req.toolName}", title, detail) }
                // Data that leaves the phone is outward: Autonomous mode shows its card.
                val card = suspend { if (leavesPhone(kind, req.input)) withContext(TaskCalls.Outward()) { ask() } else ask() }
                if (currentCoroutineContext()[TaskCalls.Patient] != null) card() else withTimeoutOrNull(timeoutMs) { card() }
            } catch (e: CancellationException) {
                // The engine went away while the card was up (JsonRpcPeer cancels its handlers): the approval center
                // already withdrew the card; the call counts as rejected and nothing is answered.
                record(req, false, "cancelled: engine gone", detail)
                throw e
            } catch (e: Exception) {
                return deny(req, Refusal.ERROR, "approval error: ${e.javaClass.simpleName}", detail)
            }
        if (answer == null) return deny(req, Refusal.NOT_ANSWERED, "approval timed out", detail)
        record(req, answer.allowed, answer.refusal?.code ?: "user", detail)
        return answer
    }

    private fun leavesPhone(
        kind: Kind,
        input: JsonObject,
    ): Boolean =
        when (kind) {
            Kind.SHELL -> shellText(input).let { command -> Outbound.shellAsks(command).also { Outbound.noteShell(command) } }
            Kind.OTHER -> input.str("url")?.let { Outbound.addressAsks(it) } == true
            else -> false
        }

    private fun refusal(
        kind: Kind,
        tool: String,
        input: JsonObject,
    ): String? {
        // This runs before the engine's approval card and audit detail. A rejected credential must never be shown or
        // logged merely because the model tried to put it in an explicit memory.
        if (isMemorySave(tool) && MemoryContentPolicy.findSecret(allStrings(input)) != null) {
            return "memory_save contains secret-like content"
        }
        return when (kind) {
            Kind.SHELL -> {
                val command = shellText(input)
                if (command.isBlank()) {
                    "shell call without a command"
                } else {
                    Hardline.blockedShell(command, allowVariables = tool.lowercase() != "adb_shell")
                        ?: guard.shellRefusal(command, input.str("cwd"))
                }
            }
            Kind.PATCH -> {
                val paths = patchPaths(input)
                if (paths.isEmpty()) {
                    guard.shellRefusal(allStrings(input), null)
                } else {
                    paths.firstNotNullOfOrNull { guard.fileRefusal(it, input.str("cwd")) }
                }
            }
            Kind.FILE -> {
                val paths = PATH_KEYS.mapNotNull { input.str(it) }
                if (paths.isEmpty()) {
                    "file change without a path"
                } else {
                    paths.firstNotNullOfOrNull {
                        guard.fileRefusal(
                            it,
                            input.str("cwd"),
                        )
                    }
                }
            }
            Kind.READ -> {
                // grep/glob walk a tree: refused when it holds a secret location, not only when it is one.
                val search = tool.lowercase() in SEARCH_TOOLS
                val paths = PATH_KEYS.mapNotNull { input.str(it) }
                val cwd = input.str("cwd")
                // A glob pattern is a path below `path`; a grep pattern is a regex, not a path.
                val pattern = if (tool.lowercase() == "glob") input.str("pattern")?.let { guard.secretNameRefusal(it) } else null
                pattern ?: paths.ifEmpty { listOf(".") }.firstNotNullOfOrNull { guard.readRefusal(it, cwd, search) }
            }
            Kind.OTHER -> PATH_KEYS.mapNotNull { input.str(it) }.firstNotNullOfOrNull { guard.readRefusal(it, input.str("cwd"), false) }
        }
    }

    private fun record(
        req: ApprovalRequest,
        allowed: Boolean,
        via: String,
        detail: String,
    ): Boolean {
        val safeDetail = ContentRedaction.text(detail).take(MAX_DETAIL)
        val line = "dsh session=${req.sessionId} tool=${req.toolName} ${if (allowed) "ALLOW" else "DENY"} via=$via detail=$safeDetail"
        try {
            audit(line)
        } catch (e: Exception) {
            // An audit sink failure must not turn into an approval; the decision stands. It must not be
            // silent either (threat model: every decision lands in the audit log): count it and leave a
            // DiagLog line with the exception class only — never the decision content.
            auditFailures.incrementAndGet()
            DiagLog.error("audit", "audit write failed: ${e.javaClass.simpleName}")
        }
        return allowed
    }

    /** What the user reads on the card: the command or the path, never file content; always bounded. */
    private fun detailFor(
        kind: Kind,
        tool: String,
        input: JsonObject,
    ): String {
        val text =
            when (kind) {
                Kind.SHELL -> shellText(input).let { c -> input.str("cwd")?.let { "$c\n($it)" } ?: c }
                Kind.FILE, Kind.READ -> PATH_KEYS.mapNotNull { input.str(it) }.joinToString("\n").ifEmpty { "?" }
                Kind.PATCH -> patchPaths(input).joinToString("\n").ifEmpty { "?" }
                Kind.OTHER ->
                    when {
                        isRemoteMcp(tool) -> ContentRedaction.text(input.toString())
                        isMemorySave(tool) -> memoryApprovalDetail(input)
                        else -> describeClaudeTool(tool, input)
                    }
            }
        return if (text.length <= MAX_DETAIL) text else text.take(MAX_DETAIL - 1) + "…"
    }

    private fun shellText(input: JsonObject): String = SHELL_KEYS.firstNotNullOfOrNull { input.str(it) } ?: ""

    private fun isMemorySave(tool: String): Boolean = tool.substringAfterLast("__").equals("memory_save", ignoreCase = true)

    /** ADR-0053 (device check 2.8): every engine tool waits for the owner except web lookups; phone tools have PolicyEngine's gate. */
    private fun ownerGated(tool: String): Boolean = !tool.startsWith("mcp__phone__") && tool.lowercase() !in WEB_TOOLS

    private fun isRemoteMcp(tool: String): Boolean = tool.startsWith("mcp__") && !tool.startsWith("mcp__phone__")

    private fun memoryApprovalDetail(input: JsonObject): String {
        if (MemoryContentPolicy.findSecret(allStrings(input)) != null) return "Save explicit memory rejected: secret-like content"
        val rawText = input.str("text").orEmpty()
        val kind = JsonPrimitive(input.str("kind")?.take(20) ?: "fact").toString()
        val id = input.str("id")?.take(40)?.let { " id=${JsonPrimitive(it)}" }.orEmpty()
        val text = JsonPrimitive(MemoryContentPolicy.redact(rawText)).toString()
        return "Save explicit memory kind=$kind$id text=$text"
    }

    /** File headers of an apply_patch body (`*** Update File: p`, `+++ b/p`, …). */
    private fun patchPaths(input: JsonObject): List<String> =
        allStrings(input).lines().mapNotNull { line ->
            PATCH_HEADERS.firstOrNull { line.startsWith(it) }?.let { h ->
                line.removePrefix(h).trim().removePrefix("a/").removePrefix("b/").takeIf { it.isNotEmpty() && it != "/dev/null" }
            }
        } + PATH_KEYS.mapNotNull { input.str(it) }

    private fun allStrings(input: JsonObject) =
        input.values.mapNotNull {
            (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content
        }.joinToString("\n")

    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private enum class Kind(val claudeName: String?) { SHELL("Bash"), FILE("Write"), PATCH("Write"), READ("Read"), OTHER(null) }

    private fun kindOf(tool: String) =
        when (tool.lowercase()) {
            in SHELL_TOOLS -> Kind.SHELL
            in FILE_TOOLS -> Kind.FILE
            "apply_patch" -> Kind.PATCH
            in READ_TOOLS -> Kind.READ
            else -> Kind.OTHER
        }

    companion object {
        /**
         * The approval hook of one task run's engine: hardline, the engine-file guard, then [allowed]; anything else is
         * rejected. No approval center behind it, so nothing can prompt the user or be auto-approved by full mode.
         */
        fun forTask(
            allowed: Set<String>,
            audit: (String) -> Unit,
            dshHome: String,
            engineRoot: String,
        ) = DshApprovals(
            approvals = NeverAsk,
            audit = audit,
            taskAllow = { allowed },
            strings = { _, _ -> "" },
            dshHome = dshHome,
            engineRoot = engineRoot,
            taskOnly = true,
        )

        /** Unreachable in task mode; were it reached, the call would be an audited DENY (internal error). */
        private object NeverAsk : Approvals {
            override suspend fun request(
                tool: String,
                title: String,
                detail: String,
            ): Boolean = throw IllegalStateException("task approvals never ask")
        }

        const val TASK_PREFIX = "auto_"

        /**
         * Same-uid files that hold the phone-mcp token or the CLI login: the app's shared_prefs (phone_mcp.xml) and the
         * legacy Claude Code config/credentials in proot. Engine tools may neither read nor write them; /proc/<pid>/
         * environ, cmdline and mem are refused by rule (EngineFilesGuard). Also handed to plugin-guard
         * (DSH_ANDROID_PROTECTED_PATHS) for reads inside the engine.
         */
        fun protectedPaths(filesDir: String): List<String> {
            val files = filesDir.replace('\\', '/').trimEnd('/')
            val data = files.substringBeforeLast('/')
            return listOf(
                "$data/shared_prefs",
                "$files/rootfs/root/.claude.json",
                "$files/rootfs/root/.claude",
                "$files/traces",
                "$files/dsh-log",
                "$files/tasks.json",
                "$files/tasks.json.bak",
                "$files/.tasks.json.tmp",
                "$files/templates.json",
                "$files/templates.json.bak",
                "$files/.templates.json.tmp",
                "$files/task-queue.json",
                "$files/task-queue.json.bak",
                "$files/.task-queue.json.tmp",
                "$files/remote-mcp.json",
                "$files/remote-mcp.json.bak",
                "$files/.remote-mcp.json.tmp",
                // ADR-0004: YAML connectors run unattended; the agent changes them only through the
                // connector_save/connector_delete tools (SENSITIVE), never through engine files/shell.
                "$files/connectors",
                // ADR-0106: goals run by themselves; only their own tools and the screen change them.
                "$files/goals",
                // ADR-0061: installed mini apps are agent-written code; the agent changes them only
                // through the miniapp_* tools (install/rollback/delete are SENSITIVE).
                "$files/apps",
                // ADR-0109: tools the agent wrote; what the user approved may only change through own_tool_propose.
                "$files/own-tools",
            )
        }

        const val MAX_DETAIL = 600

        /** Backstop over the approval center's own 60 s timeout: the engine never waits forever. */
        const val DEFAULT_TIMEOUT_MS = 65_000L

        private val SHELL_TOOLS = setOf("bash", "shell", "pwsh", "terminal_open", "terminal_send", "adb_shell", "termux_run")

        /** dsh file readers; plugin-guard routes unattended task reads here via TASK_READ_TOOLS (chat reads do not ask). */
        private val WEB_TOOLS = setOf("web_search", "web_fetch", "websearch", "webfetch")
        private val READ_TOOLS = setOf("read", "read_image", "grep", "glob")
        private val SEARCH_TOOLS = setOf("grep", "glob")
        private val FILE_TOOLS = setOf("write", "edit", "str_replace_editor", "multi_edit", "multiedit")
        private val SHELL_KEYS = listOf("command", "cmd", "text", "input", "data", "keys", "script")
        private val PATH_KEYS = listOf("path", "file_path", "filePath", "notebook_path", "new_path", "old_path", "target", "destination")
        private val PATCH_HEADERS =
            listOf("*** Add File:", "*** Update File:", "*** Delete File:", "*** Move to:", "+++ ", "--- ", "diff --git ")
    }
}

/** Card detail for a Claude Code tool call (shared with ApproveTool, G2/A1): the command, path or URL, never content. */
fun describeClaudeTool(
    tool: String,
    input: JsonObject,
): String {
    fun s(key: String) = (input[key] as? JsonPrimitive)?.contentOrNull

    return when (tool) {
        "Bash" -> s("command") ?: input.toString()
        "Edit", "MultiEdit", "Write", "NotebookEdit" -> s("file_path") ?: s("notebook_path") ?: input.toString()
        "WebFetch" -> s("url") ?: input.toString()
        else -> input.toString().take(600)
    }
}

/**
 * Path rules for the engine's own files. Everything under [dshHome] and [engineRoot] is off limits to engine
 * tools (stricter than "only *.yml": no tool has a reason to write there). Android's `/data/data` ↔
 * `/data/user/0` alias is covered, relative paths are resolved against the tool's cwd (and `cd` inside a
 * command), symlinks are followed through the nearest existing ancestor, and destructive or recursive commands
 * may not target a protected root or any of its ancestors (`find .. -delete`, `ln -s .. up`, `rm -rf /…`).
 */
internal class EngineFilesGuard(dshHome: String, engineRoot: String, secretPaths: List<String> = emptyList()) {
    private val roots: List<List<String>> = rootsOf(listOf(dshHome, engineRoot))

    /**
     * Token holders (DshApprovals.protectedPaths) plus `/proc/<pid>/{environ,cmdline,mem}` by rule: never read or
     * written, in any mode. Same uid is not a real boundary (threat model): this closes the direct paths, it cannot
     * stop every indirect one.
     */
    private val secretRoots: List<List<String>> = rootsOf(secretPaths)
    private val secretNames = secretPaths.map { clean(it).substringAfterLast('/') }.toSet() + SECRET_FILE_NAMES

    /**
     * Names refused wherever they appear even when the path resolves. Generic folder names of protected roots
     * (`apps`, `connectors`, `traces`, `dsh-log`) only count for paths we cannot resolve: a resolved path is judged
     * by the exact roots, so the workspace's own `workspace/apps` stays writable (t16 device report).
     */
    private val distinctSecretNames = secretNames.filter { '.' in it }.toSet() + SECRET_FILE_NAMES

    /**
     * Threat model (OpenCode audit P0.0): engine tools may change the app data dir only inside the workspace (HOME,
     * `files/home`) and TMPDIR (`cache/tmp`); the audit log, `files/bin` on the engine's PATH, the databases and every
     * other store stay closed to shell, file and patch tools in every mode. Derived from [dshHome] (`<data>/files/dsh-home`);
     * off when it does not sit in a `files` dir (then the data dir is unknown).
     */
    private val filesDir = clean(dshHome).substringBeforeLast('/').takeIf { it.substringAfterLast('/') == "files" }
    private val dataDir = filesDir?.substringBeforeLast('/')
    private val homeDir = filesDir?.let { normalize("$it/home") }
    private val tmpDir = dataDir?.let { normalize("$it/cache/tmp") }
    private val dataRoots: List<List<String>> = rootsOf(listOfNotNull(dataDir))
    private val openRoots: List<List<String>> = rootsOf(listOfNotNull(homeDir, tmpDir))

    /** Inside the app data dir and not inside an open root (exact segments there: a glob never counts as open). */
    private fun privateInside(abs: String): Boolean {
        if (relation(abs, dataRoots) != Relation.INSIDE) return false
        val p = segments(abs)
        return openRoots.none { r -> p.size >= r.size && r.indices.all { p[it] == r[it] } }
    }

    /**
     * The engine also looks for skills in `.dsh` and `.agents` of the workspace. A skill is lasting instructions, so it
     * may only come from a draft the user activated: these folders are closed as a whole. A shell glob never matches a
     * leading dot by itself, so only a pattern that writes one counts.
     */
    private fun skillHit(abs: String): Boolean {
        val home = homeDir ?: return false
        val inside = listOfNotNull(abs, if (hasGlob(abs)) null else realPath(abs)).filter { relation(it, rootsOf(listOf(home))) == Relation.INSIDE }
        return inside.any { path ->
            segments(path).any { seg -> SKILL_HOMES.any { seg == it || (seg.startsWith(".") || seg.startsWith("{")) && segMatches(seg, it) } }
        }
    }

    private fun privateHit(abs: String) = privateInside(abs) || (!hasGlob(abs) && realPath(abs)?.let(::privateInside) == true)

    /** $HOME and $TMPDIR (plain or braced) are the workspace and scratch dirs the engine sets; nothing else is resolved. */
    private fun expandVars(text: String): String {
        var out = text
        homeDir?.let { out = out.replace(HOME_VAR, Regex.escapeReplacement(it)) }
        tmpDir?.let { out = out.replace(TMP_VAR, Regex.escapeReplacement(it)) }
        return out
    }

    private fun expandTilde(text: String): String = if (homeDir == null) text else text.replace(TILDE, Regex.escapeReplacement(homeDir))

    private fun rootsOf(paths: List<String>) =
        paths
            .flatMap { r -> aliases(normalize(clean(r))) + listOfNotNull(realPath(normalize(clean(r)))) }
            .distinct()
            .map { segments(it) }

    /**
     * A read (or a tree walk when [search]) of [path]: refused when it is a secret location, or — for a walk — when
     * it holds one (an ancestor, or anything under /proc).
     */
    fun readRefusal(
        path: String,
        cwd: String?,
        search: Boolean,
    ): String? {
        // No cwd: the engine runs tools in its workspace (as in fileRefusal).
        val base = (cwd?.let { clean(it) }?.takeIf { isAbs(it) } ?: homeDir)?.let { normalize(it) }
        val resolved = resolve(clean(path), base)
        if (resolved == null) return secretNameRefusal(path)
        val forms = listOfNotNull(resolved, if (hasGlob(resolved)) null else realPath(resolved))
        for (f in forms) {
            if (secretRelation(f) == Relation.INSIDE) return "app secrets are off limits ($path)"
            if (search && (secretRelation(f) == Relation.ANCESTOR || procRelation(f) != Relation.NONE)) {
                return "searching here would reach app secrets ($path)"
            }
        }
        return secretNameRefusal(path, resolved = true)
    }

    /** A path or pattern naming a secret (`shared_prefs`, `environ`, `.claude.json`, …) as a whole segment (globs are judged by path). */
    fun secretNameRefusal(
        text: String,
        resolved: Boolean = false,
    ): String? {
        val names = if (resolved) distinctSecretNames else secretNames
        val segs = normalize(clean(text)).split('/')
        return if (segs.any { it in names }) "app secrets are off limits ($text)" else null
    }

    /** INSIDE for a secret root or a `/proc/<pid>[/task/<tid>]/{environ,cmdline,mem}`; ANCESTOR above a root. */
    private fun secretRelation(abs: String): Relation {
        val p = segments(abs)
        if (p.isNotEmpty() && segMatches(p[0], "proc")) {
            val leaf = p.last()
            val shape = p.size == 3 || (p.size == 5 && segMatches(p[2], "task"))
            if (shape && PROC_SECRETS.any { segMatches(leaf, it) }) return Relation.INSIDE
        }
        return relation(abs, secretRoots)
    }

    /** INSIDE anything under /proc, ANCESTOR for `/`. */
    private fun procRelation(abs: String) = relation(abs, PROC_ROOT)

    private val dshName = clean(dshHome).substringAfterLast('/')
    private val engineName = clean(engineRoot).substringAfterLast('/')
    private val tails = listOf(tail(clean(dshHome)), tail(clean(engineRoot)))

    fun fileRefusal(
        path: String,
        cwd: String?,
    ): String? {
        readRefusal(path, cwd, search = false)?.let { return it }
        val base = cwd?.let { clean(it) }?.takeIf { isAbs(it) }?.let { normalize(it) }
        val resolved = resolve(clean(path), base)
        val hit =
            if (resolved == null) {
                unresolvedHit(normalize(clean(path)))
            } else {
                insideAny(resolved) || realPath(resolved)?.let { insideAny(it) } == true
            }
        if (hit) return "engine files are off limits ($path)"
        // No cwd: the engine runs tools in its workspace.
        val inData = resolve(expandTilde(clean(path)), base ?: homeDir)
        if (inData != null && skillHit(inData)) return "skills are added only by the user: use skill_propose ($path)"
        return if (inData != null && privateHit(inData)) "app data outside the workspace is off limits ($path)" else null
    }

    fun shellRefusal(
        command: String,
        cwd: String?,
    ): String? {
        if ('`' in command) return "command substitution is not allowed; write literal commands"
        if (cwd != null && fileRefusal(".", cwd) != null) return "commands may not run inside the engine's files or app data"
        val text = expandVars(expandTilde(command.replace("'", "").replace("\"", "").replace("\\", "")))
        // Variables are allowed in the engine shell since 2026-12-05 ($?, echo $HOME); a path built from one we cannot
        // resolve is refused, so the path rules below always see the real location.
        UNRESOLVED_PATH_VAR.find(text)?.let { return "paths through shell variables must be written literally (${it.value})" }
        if (tails.any { text.contains(it) } || roots.any { text.contains(join(it)) }) return "engine files are off limits"
        if (SECRET_TEXT.containsMatchIn(text) || secretRoots.any { text.contains(join(it)) }) return "app secrets are off limits"
        val segments = text.split(SEGMENT_SPLIT).map { seg -> seg.split(WORD_SPLIT).filter { it.isNotEmpty() } }
        val destructive = segments.flatten().any { w -> w.substringAfterLast('/') in DESTRUCTIVE || w in FIND_ACTIONS }
        val searching = destructive || segments.flatten().any { w -> w.substringAfterLast('/') in SEARCHERS }
        var dir = cwd?.let { clean(it) }?.takeIf { isAbs(it) }?.let { normalize(it) }
        // Where the app-data rule resolves words: like [dir], but starting in the workspace and following a globbed
        // `cd` as a pattern (a glob is never open, so that fails closed).
        var dataDirAt = dir ?: homeDir
        for (words in segments) {
            for (word in words) {
                if (word.contains("app-layer", ignoreCase = true)) return "engine files are off limits ($word)"
                if (word.startsWith("-")) continue
                wordRefusal(word, dir, destructive)?.let { return it }
                secretWordRefusal(word, dir, searching)?.let { return it }
                privateWordRefusal(word, dataDirAt)?.let { return it }
            }
            if (words.firstOrNull() in CD) {
                val target = words.getOrNull(1)
                dir = if (target == null || hasGlob(target)) null else resolve(target, dir)
                dataDirAt = if (target == null) homeDir else resolve(target, dataDirAt)
            }
        }
        return null
    }

    /** A shell word naming app data outside the workspace. */
    private fun privateWordRefusal(
        word: String,
        dir: String?,
    ): String? {
        if (homeDir == null) return null
        val abs = resolve(word, dir) ?: return null
        if (skillHit(abs)) return "skills are added only by the user: use skill_propose ($word)"
        return if (privateHit(abs)) "app data outside the workspace is off limits ($word)" else null
    }

    private fun wordRefusal(
        word: String,
        dir: String?,
        destructive: Boolean,
    ): String? {
        val abs = resolve(word, dir)
        if (abs == null) {
            val n = normalize(word)
            if (unresolvedHit(n) || n.split('/').any { segMatches(it, dshName) || segMatches(it, engineName) }) {
                return "engine files are off limits ($word)"
            }
            val walksUp = n == "" || n.startsWith("..") || word.startsWith("~") || hasGlob(n.substringBefore('/'))
            return if (destructive && walksUp) "destructive command on a location that may hold the engine's files ($word)" else null
        }
        val forms = listOfNotNull(abs, if (hasGlob(abs)) null else realPath(abs))
        val relations = forms.map { relation(it) }
        if (Relation.INSIDE in relations) return "engine files are off limits ($word)"
        if (destructive && Relation.ANCESTOR in relations) return "destructive command on a parent of the engine's files ($word)"
        return null
    }

    /** A shell word that names a secret, or — in a searching/destructive command — a tree holding one. */
    private fun secretWordRefusal(
        word: String,
        dir: String?,
        searching: Boolean,
    ): String? {
        val abs = resolve(word, dir) ?: return secretNameRefusal(word)
        val forms = listOfNotNull(abs, if (hasGlob(abs)) null else realPath(abs))
        for (f in forms) {
            if (secretRelation(f) == Relation.INSIDE) return "app secrets are off limits ($word)"
            if (searching && (secretRelation(f) == Relation.ANCESTOR || procRelation(f) != Relation.NONE)) {
                return "this command would walk into app secrets ($word)"
            }
        }
        return secretNameRefusal(word, resolved = true)
    }

    private enum class Relation { INSIDE, ANCESTOR, NONE }

    /** Glob-aware: INSIDE when the path is (or may be) a protected root or below one; ANCESTOR when above one. */
    private fun relation(
        abs: String,
        among: List<List<String>> = roots,
    ): Relation {
        val p = segments(abs)
        var best = Relation.NONE
        for (r in among) {
            val n = minOf(p.size, r.size)
            if ((0 until n).all { segMatches(p[it], r[it]) }) {
                if (p.size >= r.size) return Relation.INSIDE
                best = Relation.ANCESTOR
            }
        }
        return best
    }

    private fun insideAny(abs: String) =
        relation(abs) == Relation.INSIDE || dshName in segments(abs) ||
            "/${abs.trim('/')}/".let { w -> tails.any { w.contains("/$it/") } }

    /** A relative path with no usable cwd: a `dsh-home` segment, or `../…engine…`, may well be ours. */
    private fun unresolvedHit(n: String): Boolean {
        val segs = n.split('/')
        if (dshName in segs) return true
        if ("/$n/".let { w -> tails.any { w.contains("/$it/") } }) return true
        return segs.firstOrNull() == ".." && engineName in segs
    }

    private fun segMatches(
        seg: String,
        name: String,
    ): Boolean {
        if (seg == name) return true
        if (!hasGlob(seg)) return false
        return try {
            globRegex(seg).matches(name)
        } catch (e: IllegalArgumentException) {
            true // An unreadable pattern is treated as a hit (fail closed).
        }
    }

    private fun globRegex(seg: String): Regex =
        Regex(
            buildString {
                for (c in seg) {
                    when (c) {
                        '*' -> append(".*")
                        '?' -> append('.')
                        '[', ']', '-', '^' -> append(c)
                        '!' -> append('^')
                        '{' -> append("(?:")
                        ',' -> append('|')
                        '}' -> append(')')
                        else -> append(Regex.escape(c.toString()))
                    }
                }
            },
        )

    private companion object {
        val SKILL_HOMES = listOf(".dsh", ".agents")
        val SEGMENT_SPLIT = Regex("[;|&\\n()]+")
        val WORD_SPLIT = Regex("[\\s<>=]+")
        val DRIVE = Regex("^[A-Za-z]:(/|$)")
        val CD = setOf("cd", "pushd")
        val TILDE = Regex("""(?<=^|[\s=<>;|&(])~(?=/|$|[\s;|&)])""")

        // [$]/[{] classes, not \$ escapes: Android ICU regex misreads \$ (device crash, 2026-12-11).
        val HOME_VAR = Regex("""[$]([{]HOME[}]|HOME(?![A-Za-z0-9_]))""")
        val TMP_VAR = Regex("""[$]([{]TMPDIR[}]|TMPDIR(?![A-Za-z0-9_]))""")

        /** A variable that is part of a path (next to a slash) and was not resolved above. */
        val UNRESOLVED_PATH_VAR = Regex("""[$][{]?[A-Za-z_][A-Za-z0-9_]*[}]?/|/[^\s;|&]*[$][{]?[A-Za-z_]""")
        val PROC_ROOT = listOf(listOf("proc"))
        val PROC_SECRETS = listOf("environ", "cmdline", "mem")
        val SECRET_FILE_NAMES = setOf("environ", "phone_mcp.xml", "shared_prefs", ".claude.json")

        /** Text-level backstop for the token holders (quotes and backslashes already removed). */
        val SECRET_TEXT =
            Regex(
                listOf(
                    """(?<![\w.-])environ(?![\w-])|shared_prefs|phone_mcp|\.claude\.json""",
                    """/proc/\S*/(?:cmdline|mem)(?![\w-])|DSH_ANDROID_KEY|[A-Za-z0-9_]*_AUTHORIZATION""",
                ).joinToString(""),
            )

        /** Commands that read file contents across whole trees (find/ls/du only list names). */
        val SEARCHERS = setOf("grep", "egrep", "fgrep", "rg", "ag", "strings", "zip", "7z", "tar", "od", "hexdump", "xxd")

        /** Commands that delete, move, overwrite, relink or run code over the paths they are given. */
        val DESTRUCTIVE =
            setOf(
                "rm", "rmdir", "unlink", "mv", "cp", "rsync", "ln", "chmod", "chown", "chgrp", "tar", "unzip", "truncate",
                "shred", "dd", "sed", "tee", "install", "xargs", "patch", "git", "sh", "bash", "zsh", "node", "python",
                "python3", "perl", "ruby",
            )
        val FIND_ACTIONS = setOf("-delete", "-exec", "-execdir", "-ok", "-okdir", "-fprint", "-fprintf", "-fls")

        fun hasGlob(s: String) = s.any { it == '*' || it == '?' || it == '{' } || (s.contains('[') && s.indexOf(']') > s.indexOf('['))

        fun clean(path: String) = path.trim().replace('\\', '/').let { if (it.length > 1) it.trimEnd('/') else it }

        fun isAbs(p: String) = p.startsWith("/") || DRIVE.containsMatchIn(p)

        fun tail(path: String) = path.split('/').filter { it.isNotEmpty() }.takeLast(2).joinToString("/")

        fun segments(abs: String) = abs.split('/').filter { it.isNotEmpty() }

        fun join(segs: List<String>) =
            segs.joinToString(
                "/",
                prefix =
                    if (segs.firstOrNull()?.let {
                            DRIVE.containsMatchIn(it)
                        } == true
                    ) {
                        ""
                    } else {
                        "/"
                    },
            )

        /** Absolute normalized path, or null when [word] is relative and there is no cwd (or it starts with `~`). */
        fun resolve(
            word: String,
            dir: String?,
        ): String? {
            val w = clean(word)
            return when {
                isAbs(w) -> normalize(w)
                w.startsWith("~") || dir == null -> null
                else -> normalize("$dir/$w")
            }
        }

        fun aliases(root: String): List<String> =
            when {
                root.startsWith("/data/user/0/") -> listOf(root, "/data/data/" + root.removePrefix("/data/user/0/"))
                root.startsWith("/data/data/") -> listOf(root, "/data/user/0/" + root.removePrefix("/data/data/"))
                else -> listOf(root)
            }

        /** Follows symlinks/junctions through the nearest existing ancestor; null when nothing can be resolved. */
        fun realPath(abs: String): String? =
            try {
                var f = java.io.File(abs)
                val rest = ArrayDeque<String>()
                while (!f.exists()) {
                    val parent = f.parentFile ?: return null
                    rest.addFirst(f.name)
                    f = parent
                }
                val real = clean(f.toPath().toRealPath().toString())
                normalize(if (rest.isEmpty()) real else real.trimEnd('/') + "/" + rest.joinToString("/"))
            } catch (e: Exception) {
                null // IOException, SecurityException, InvalidPathException: fall back to the textual checks.
            }

        /** Collapses `.`, `..` and empty segments without touching the file system; keeps leading `..` of relative paths. */
        fun normalize(path: String): String {
            val drive = DRIVE.find(path)?.value?.take(2)
            val body = if (drive != null) path.drop(2) else path
            val absolute = drive != null || body.startsWith("/")
            val out = ArrayDeque<String>()
            for (s in body.split('/')) {
                when {
                    s.isEmpty() || s == "." -> Unit
                    s == ".." ->
                        if (out.isNotEmpty() && out.last() != "..") {
                            out.removeLast()
                        } else if (!absolute) {
                            out.addLast("..")
                        }
                    else -> out.addLast(s)
                }
            }
            val joined = out.joinToString("/")
            return when {
                drive != null -> "$drive/$joined"
                absolute -> "/$joined"
                else -> joined
            }
        }
    }
}
