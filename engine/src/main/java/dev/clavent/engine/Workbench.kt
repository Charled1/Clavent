package dev.clavent.engine

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ImageContent
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import dev.clavent.policy.ApprovalAnswer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.nio.file.FileSystems

/**
 * The brain's own shell and files. [judge] stands before every call (DshApprovals): refused commands and private files stay refused.
 */
class Workbench(
    private val terminal: HiddenTerminal,
    private val home: File,
    private val judge: suspend (ApprovalRequest) -> ApprovalAnswer,
    private val writes: WriteGuard,
    /** Makes a picture file small enough to send; null = it is none. */
    private val picture: (File) -> ImageContent? = { null },
) {
    val tools: List<PhoneTool> = listOf(Bash(), Read(), ReadImage(), Write(), Edit(), Glob(), Grep())
    private val byName = tools.associateBy { it.name }

    fun has(name: String) = name in byName

    suspend fun call(
        session: String,
        name: String,
        args: JsonObject,
    ): ToolResult {
        val tool = byName[name] ?: return ToolResult("no tool $name", Effect.FAILED)
        val seen = runCatching { whole(name, args) }.getOrElse { return ToolResult(it.message.orEmpty(), Effect.FAILED) }
        val answer = judge(ApprovalRequest(session, name, null, seen))
        if (!answer.allowed) {
            val why = listOfNotNull(answer.refusal?.message(name), answer.detail).joinToString(" ").ifEmpty { "not approved" }
            return ToolResult("The call to \"$name\" was not run: $why", Effect.NEEDS_USER)
        }
        // Inspecting or stopping a running command must stay available during recovery.
        val control = name == "bash" && args["process"] is JsonPrimitive && "command" !in args && "input" !in args
        if (tool.risk == Risk.READ || control) return execute(tool, args)
        // Waiting a little longer does not make the command a different action.
        val identity = if (name == "bash") JsonObject(seen - "wait_ms") else seen
        return writes.run(name, identity) { execute(tool, args) }
    }

    private suspend fun execute(
        tool: PhoneTool,
        args: JsonObject,
    ): ToolResult =
        try {
            withContext(Dispatchers.IO) { tool.execute(args, NOBODY) }
        } catch (e: ToolArgumentException) {
            ToolResult(e.message.orEmpty(), Effect.FAILED)
        } catch (e: java.io.IOException) {
            ToolResult("${e.javaClass.simpleName}: ${e.message}", if (tool.risk == Risk.READ) Effect.FAILED else Effect.UNKNOWN)
        }

    /** The gate judges the place itself, not a short name for it. */
    private fun whole(
        name: String,
        args: JsonObject,
    ): JsonObject {
        val key = if (name == "bash") "cwd" else "path"
        val path = (args[key] as? JsonPrimitive)?.contentOrNull ?: if (name == "glob" || name == "grep" || name == "bash") "." else return args
        // Looking at a running command or ending it has no words of its own to judge; what is typed into one has.
        val looks = name == "bash" && "process" in args && "input" !in args
        return JsonObject((if (looks) args + ("command" to JsonPrimitive("wait")) else args) + (key to JsonPrimitive(file(path).path)))
    }

    /** Only under the workspace home or the user's shared storage; the app's own folders are nobody's workspace. */
    private fun file(path: String): File {
        val f = (if (File(path).isAbsolute || path.startsWith("/")) File(path) else File(home, path)).canonicalFile
        val inside = listOf(home.canonicalFile, File("/storage"), File("/sdcard").canonicalFile).any { f == it || f.path.startsWith(it.path + File.separator) }
        if (!inside) throw ToolArgumentException("$path is outside the workspace and the shared storage")
        return f
    }

    private inner class Bash :
        SimpleTool(
            "bash",
            "workbench",
            Risk.SENSITIVE,
            """
            Runs a command in the phone's own shell (/system/bin/sh with toybox: no git, no python, no packages) in the workspace.
            A command that takes longer than wait_ms goes on by itself and gets a number; ask for it again with process, answer it
            with input, or end it with stop. Mini apps are compiled by miniapp_try, not here.
            Policy: always asks.
            """.trimIndent(),
            {
                string("command", "The command line; leave out with process")
                string("cwd", "Folder in the workspace; default workspace")
                integer("wait_ms", "How long to wait for the end, up to 120000; default 15000")
                integer("process", "Number of a command that goes on")
                string("input", "Text for that command, with \\n to press Enter")
                boolean("stop", "End that command")
            },
        ) {
        override suspend fun run(args: Args): ToolResult {
            val number = args.int("process")
            val input = args.str("input")
            val answer =
                when {
                    number == null ->
                        terminal.run(
                            args.reqStr("command"),
                            args.str("cwd") ?: "workspace".takeIf { File(home, it).isDirectory }.orEmpty(),
                            (args.long("wait_ms") ?: WAIT_MS).coerceIn(0, WAIT_MOST_MS),
                        )
                    args.has("command") -> throw ToolArgumentException("send either command or process")
                    args.bool("stop") == true -> terminal.stop(number)
                    input != null -> terminal.write(number, input)
                    else -> terminal.read(number)
                }
            val state = answer.running?.let { "still running, process $it" } ?: "exit code ${answer.code}"
            val effect =
                when {
                    answer.failed -> Effect.FAILED
                    answer.running != null -> Effect.UNKNOWN
                    answer.code == 0 -> Effect.CHANGED
                    else -> Effect.UNKNOWN
                }
            return ToolResult(if (answer.failed) answer.text else "$state\n${untrusted("shell", answer.text)}", effect)
        }
    }

    private inner class Read :
        SimpleTool("read", "workbench", Risk.READ, "Reads a text file, with line numbers.\nPolicy: runs directly; private files are refused.", {
            string("path", "File, in the workspace home or absolute", required = true)
            integer("offset", "First line, from 1")
            integer("limit", "How many lines, up to 2000")
        }) {
        override suspend fun run(args: Args): ToolResult {
            val f = file(args.reqStr("path"))
            if (!f.isFile) return ToolResult("no such file", Effect.FAILED)
            if (f.length() > FILE_MOST) return ToolResult("the file has ${f.length()} bytes, too many to read at once; use grep", Effect.FAILED)
            val from = (args.int("offset") ?: 1).coerceAtLeast(1)
            val lines = f.readLines()
            val shown = lines.drop(from - 1).take((args.int("limit") ?: LINES).coerceIn(1, LINES))
            val text = shown.withIndex().joinToString("\n") { (i, l) -> "${from + i}\t${l.take(LINE_MOST)}" }
            val left = lines.size - (from - 1) - shown.size
            return ToolResult(untrusted("file", text) + if (left > 0) "\n$left more lines" else "", Effect.NO_CHANGE)
        }
    }

    private inner class ReadImage :
        SimpleTool("read_image", "workbench", Risk.READ, "Shows you a picture file from the workspace or the user's storage.\nPolicy: runs directly; private files are refused.", {
            string("path", "Picture file, in the workspace home or absolute", required = true)
        }) {
        override suspend fun run(args: Args): ToolResult {
            val f = file(args.reqStr("path"))
            if (!f.isFile) return ToolResult("no such file", Effect.FAILED)
            return picture(f)?.let { ToolResult("The picture ${f.name}.", Effect.NO_CHANGE, it) } ?: ToolResult("this file does not open as a picture", Effect.FAILED)
        }
    }

    private inner class Write :
        SimpleTool("write", "workbench", Risk.SENSITIVE, "Writes a whole text file, making its folders. Replaces what was there: read it first.\nPolicy: always asks.", {
            string("path", "File, in the workspace home or absolute", required = true)
            string("content", "The whole new content", required = true)
        }) {
        override suspend fun run(args: Args): ToolResult {
            val f = file(args.reqStr("path"))
            if (f.isDirectory) return ToolResult("that is a folder", Effect.FAILED)
            f.parentFile?.mkdirs()
            val text = args.str("content") ?: throw ToolArgumentException("content is required")
            put(f, text)
            return ToolResult("Wrote ${text.toByteArray().size} bytes to ${f.path}", Effect.CHANGED)
        }
    }

    private inner class Edit :
        SimpleTool("edit", "workbench", Risk.SENSITIVE, "Replaces one exact piece of a text file. The old text must be there exactly once unless all is true.\nPolicy: always asks.", {
            string("path", "File, in the workspace home or absolute", required = true)
            string("old", "The exact text to replace", required = true)
            string("new", "What stands there afterwards", required = true)
            boolean("all", "Replace every place")
        }) {
        override suspend fun run(args: Args): ToolResult {
            val f = file(args.reqStr("path"))
            if (!f.isFile) return ToolResult("no such file", Effect.FAILED)
            val old = args.reqStr("old")
            val text = f.readText()
            val many = text.split(old).size - 1
            if (many == 0) return ToolResult("the old text is not in the file; read it again", Effect.FAILED)
            if (many > 1 && args.bool("all") != true) return ToolResult("the old text is there $many times; give more of its surroundings", Effect.FAILED)
            put(f, text.replace(old, args.str("new").orEmpty()))
            return ToolResult("Changed $many place(s) in ${f.path}", Effect.CHANGED)
        }
    }

    private inner class Glob :
        SimpleTool("glob", "workbench", Risk.READ, "Finds files by name, newest first, for example **/*.mini.\nPolicy: runs directly.", {
            string("pattern", "Pattern below path", required = true)
            string("path", "Folder; default the workspace home")
        }) {
        override suspend fun run(args: Args): ToolResult {
            val root = file(args.str("path") ?: ".")
            val match = FileSystems.getDefault().getPathMatcher("glob:${args.reqStr("pattern")}")
            val found =
                walk(root).filter {
                    val p = root.toPath().relativize(it.toPath())
                    match.matches(p)
                }.sortedByDescending { it.lastModified() }.take(FOUND + 1).toList()
            return ToolResult(untrusted("files", list(found.map { it.path })), Effect.NO_CHANGE)
        }
    }

    private inner class Grep :
        SimpleTool("grep", "workbench", Risk.READ, "Finds lines in files by a regular expression.\nPolicy: runs directly.", {
            string("pattern", "Regular expression", required = true)
            string("path", "File or folder; default the workspace home")
            string("glob", "Only files with such a name, for example *.kt")
        }) {
        override suspend fun run(args: Args): ToolResult {
            val root = file(args.str("path") ?: ".")
            val regex = runCatching { Regex(args.reqStr("pattern")) }.getOrElse { return ToolResult("bad pattern: ${it.message}", Effect.FAILED) }
            val name = args.str("glob")?.let { FileSystems.getDefault().getPathMatcher("glob:$it") }
            val hits =
                (if (root.isFile) sequenceOf(root) else walk(root)).filter { it.length() <= FILE_MOST && name?.matches(it.toPath().fileName) != false }.flatMap { f ->
                    runCatching { f.readLines() }.getOrDefault(
                        emptyList(),
                    ).withIndex().filter { regex.containsMatchIn(it.value) }.map { "${f.path}:${it.index + 1}: ${it.value.trim().take(HIT_MOST)}" }
                }.take(FOUND + 1).toList()
            return ToolResult(untrusted("files", list(hits)), Effect.NO_CHANGE)
        }
    }

    /** Links are not followed, so a walk stays where it began. */
    private fun walk(root: File): Sequence<File> =
        root.walkTopDown().onEnter { !java.nio.file.Files.isSymbolicLink(it.toPath()) && it.name != ".terminal" && it.name != ".git" }
            .filter { it.isFile && !java.nio.file.Files.isSymbolicLink(it.toPath()) }.take(WALKED)

    private fun list(all: List<String>) = if (all.isEmpty()) "nothing found" else all.take(FOUND).joinToString("\n") + if (all.size > FOUND) "\nand more; narrow it down" else ""

    private fun put(
        f: File,
        text: String,
    ) {
        val fresh = File(f.parentFile, ".${f.name}.new")
        fresh.writeText(text)
        java.nio.file.Files.move(fresh.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }

    companion object {
        private const val WAIT_MS = 15_000L
        private const val WAIT_MOST_MS = 120_000L
        private const val FILE_MOST = 2L shl 20
        private const val LINES = 2_000
        private const val LINE_MOST = 1_000
        private const val HIT_MOST = 300
        private const val FOUND = 200
        private const val WALKED = 20_000

        /** These tools never ask by themselves; the gate stands before them. */
        val NOBODY =
            object : ToolContext {
                override suspend fun requestApproval(
                    title: String,
                    detail: String,
                ) = false
            }
    }
}
