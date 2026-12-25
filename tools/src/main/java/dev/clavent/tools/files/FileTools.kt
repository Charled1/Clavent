package dev.clavent.tools.files

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Environment
import dev.clavent.mcp.Args
import dev.clavent.mcp.DryRunnable
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SchemaBuilder
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.UndoLedger
import dev.clavent.mcp.Verification
import dev.clavent.mcp.untrusted
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import java.time.Instant

/**
 * Shared-storage file tools (PLAN §2 P1): list, read, search, stats, move, delete (to a trash, undoable) and restore.
 * File content is someone else's text, so it comes back as untrusted.
 */
fun fileTools(context: Context): List<PhoneTool> {
    val rules = lazy { FileRules(Environment.getExternalStorageDirectory()) }
    return listOf(
        FileList(context, rules),
        FileRead(context, rules),
        FileSearch(context, rules),
        FileStats(context, rules),
        FileMove(context, rules),
        FileDelete(context, rules),
        FileRestore(context, rules),
        FileWrite(context, rules),
    )
}

private const val GROUP = "files"
private const val MAX_READ = 60_000

private abstract class FileTool(
    private val context: Context,
    protected val rulesLazy: Lazy<FileRules>,
    name: String,
    risk: Risk,
    description: String,
    build: SchemaBuilder.() -> Unit,
) : SimpleTool(name, GROUP, risk, description, build) {
    protected val rules get() = rulesLazy.value

    override suspend fun run(args: Args): ToolResult {
        val perm = if (risk == Risk.READ) Manifest.permission.READ_EXTERNAL_STORAGE else Manifest.permission.WRITE_EXTERNAL_STORAGE
        if (context.checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
            return ToolResult("Clavent has no storage permission; ask the user to allow Files/Storage for Clavent.", Effect.NEEDS_USER)
        }
        return files(args)
    }

    abstract suspend fun files(args: Args): ToolResult

    protected fun path(
        args: Args,
        name: String = "path",
    ): File? = rules.resolve(args.str(name) ?: "/")

    protected fun refused(p: String?) = ToolResult("REFUSED: $p is outside shared storage or inside another app's private folder (Android/data, Android/obb).", Effect.FAILED)

    protected fun shown(f: File) = "/sdcard/" + f.relativeTo(rules.root).invariantSeparatorsPath
}

private class FileList(context: Context, rules: Lazy<FileRules>) : FileTool(
    context,
    rules,
    "file_list",
    Risk.READ,
    "List a folder in shared storage (default the top, e.g. Download, DCIM/Camera): name, folder or size, modified time, " +
        "newest first.\nPolicy: read runs directly.",
    {
        string("path", "Folder, e.g. /sdcard/Download or Download")
        integer("limit", "Default 100, max 500")
    },
) {
    override suspend fun files(args: Args): ToolResult {
        val dir = path(args) ?: return refused(args.str("path"))
        if (!dir.isDirectory) return ToolResult("NOT_FOUND: ${args.str("path")} is not a folder", Effect.FAILED)
        val limit = (args.int("limit") ?: 100).coerceIn(1, 500)
        val all = dir.listFiles().orEmpty().filter { it.name != FileRules.TRASH }.sortedByDescending { it.lastModified() }
        val payload =
            buildJsonObject {
                put("path", shown(dir))
                putJsonArray("entries") {
                    all.take(limit).forEach { f ->
                        add(
                            buildJsonObject {
                                put("name", f.name)
                                if (f.isDirectory) put("folder", true) else put("bytes", f.length())
                                put("modified", Instant.ofEpochMilli(f.lastModified()).toString())
                            },
                        )
                    }
                }
                put("count", minOf(limit, all.size))
                put("total", all.size)
            }
        return ToolResult(untrusted("files", payload.toString()), Effect.NO_CHANGE)
    }
}

private class FileRead(context: Context, rules: Lazy<FileRules>) : FileTool(
    context,
    rules,
    "file_read",
    Risk.READ,
    "Read a text file from shared storage (txt, csv, json, md, log...), up to 60 000 characters from an offset. Binary " +
        "files are refused; use image_ocr for pictures.\nPolicy: read runs directly.",
    {
        string("path", "File path", required = true)
        integer("offset", "Character offset, default 0")
    },
) {
    override suspend fun files(args: Args): ToolResult {
        val f = path(args) ?: return refused(args.str("path"))
        if (!f.isFile) return ToolResult("NOT_FOUND: ${args.str("path")}", Effect.FAILED)
        val head = f.inputStream().use { s -> ByteArray(minOf(4_096L, f.length()).toInt()).also { s.read(it) } }
        if (head.any { it == 0.toByte() }) return ToolResult("${shown(f)} is a binary file; file_read only reads text.", Effect.FAILED)
        val text = f.readText()
        val offset = (args.int("offset") ?: 0).coerceIn(0, text.length)
        val part = text.substring(offset, minOf(text.length, offset + MAX_READ))
        val more = if (offset + part.length < text.length) "\n[… ${text.length - offset - part.length} more characters; read again with offset=${offset + part.length}]" else ""
        return ToolResult(untrusted("file", part) + more, Effect.NO_CHANGE)
    }
}

private class FileSearch(context: Context, rules: Lazy<FileRules>) : FileTool(
    context,
    rules,
    "file_search",
    Risk.READ,
    "Find files and folders by name (case-insensitive substring) under a folder of shared storage.\nPolicy: read runs directly.",
    {
        string("query", "Part of the name, e.g. fatura or .pdf", required = true)
        string("path", "Folder to search, default all shared storage")
        integer("limit", "Default 50, max 300")
    },
) {
    override suspend fun files(args: Args): ToolResult {
        val dir = path(args) ?: return refused(args.str("path"))
        val hits = rules.search(dir, args.reqStr("query"), (args.int("limit") ?: 50).coerceIn(1, 300))
        val payload =
            buildJsonObject {
                putJsonArray("matches") {
                    hits.forEach { f ->
                        add(
                            buildJsonObject {
                                put("path", shown(f))
                                if (f.isDirectory) put("folder", true) else put("bytes", f.length())
                                put("modified", Instant.ofEpochMilli(f.lastModified()).toString())
                            },
                        )
                    }
                }
                put("count", hits.size)
            }
        return ToolResult(untrusted("files", payload.toString()), Effect.NO_CHANGE)
    }
}

private class FileStats(context: Context, rules: Lazy<FileRules>) : FileTool(
    context,
    rules,
    "file_stats",
    Risk.READ,
    "Size of a file or a whole folder (files, bytes, biggest items) and free space, e.g. to find what fills the phone.\n" +
        "Policy: read runs directly.",
    { string("path", "File or folder, default all shared storage") },
) {
    override suspend fun files(args: Args): ToolResult {
        val target = path(args) ?: return refused(args.str("path"))
        if (!target.exists()) return ToolResult("NOT_FOUND: ${args.str("path")}", Effect.FAILED)
        val files = target.walkTopDown().filter { it.isFile }.toList()
        val payload =
            buildJsonObject {
                put("path", shown(target))
                put("exists", true)
                put("folder", target.isDirectory)
                put("modified", Instant.ofEpochMilli(target.lastModified()).toString())
                put("files", files.size)
                put("bytes", files.sumOf { it.length() })
                put("freeBytes", rules.root.usableSpace)
                putJsonArray("biggest") {
                    files.sortedByDescending { it.length() }.take(10).forEach { add(JsonPrimitive("${shown(it)} (${it.length()} B)")) }
                }
            }
        return ToolResult(untrusted("files", payload.toString()), Effect.NO_CHANGE)
    }
}

private class FileMove(context: Context, rules: Lazy<FileRules>) :
    FileTool(
        context,
        rules,
        "file_move",
        Risk.WRITE,
        "Move or rename a file or folder inside shared storage. Never overwrites.\nPolicy: may ask.",
        {
            string("from", "Source path", required = true)
            string("to", "Target path (a folder keeps the name)", required = true)
        },
    ),
    DryRunnable {
    /** Source and target, or the refusal text. */
    private fun target(
        fromArg: String?,
        toArg: String?,
    ): Pair<Pair<File, File>?, String?> {
        val from = fromArg?.let(rules::resolve) ?: return null to refused(fromArg).text
        var to = toArg?.let(rules::resolve) ?: return null to refused(toArg).text
        if (!from.exists()) return null to "NOT_FOUND: $fromArg"
        rules.deleteRefusal(from)?.let { return null to "REFUSED: will not move $it" }
        if (to.isDirectory) to = File(to, from.name)
        if (to.exists()) return null to "ALREADY_EXISTS: ${shown(to)}; choose another name"
        return (from to to) to null
    }

    override suspend fun preview(args: JsonObject): String {
        val (pair, refusal) = target(args.s("from"), args.s("to"))
        return refusal ?: pair!!.let { (from, to) -> "would move ${shown(from)} → ${shown(to)}" }
    }

    override suspend fun files(args: Args): ToolResult {
        val (pair, refusal) = target(args.str("from"), args.str("to"))
        if (refusal != null) return ToolResult(refusal, Effect.FAILED)
        val (from, to) = pair!!
        to.parentFile?.mkdirs()
        val ok = from.renameTo(to) || runCatching { from.copyRecursively(to) && from.deleteRecursively() }.getOrDefault(false)
        if (!ok) return ToolResult("Could not move ${shown(from)}", Effect.FAILED)
        val token =
            UndoLedger.shared.issue(
                "file_move",
                buildJsonObject {
                    put("from", shown(to))
                    put("to", shown(from))
                },
            )
        return ToolResult(
            "Moved ${shown(from)} → ${shown(to)}${UndoLedger.line(token)}",
            Effect.CHANGED,
            verification = if (to.exists() && !from.exists()) Verification.VERIFIED else Verification.CONTRADICTED,
        )
    }
}

private class FileDelete(context: Context, rules: Lazy<FileRules>) :
    FileTool(
        context,
        rules,
        "file_delete",
        Risk.SENSITIVE,
        "Delete a file or folder from shared storage: it goes to the trash (/sdcard/.clavent-trash) and file_restore brings it " +
            "back. The storage root and standard top folders (DCIM, Download, ...) are refused.\nPolicy: always asks.",
        { string("path", "File or folder", required = true) },
    ),
    DryRunnable {
    override fun summarize(args: JsonObject) = "Delete (to trash): " + ((args["path"] as? JsonPrimitive)?.content ?: "?")

    override suspend fun preview(args: JsonObject): String {
        val p = args.s("path")
        val f = p?.let(rules::resolve) ?: return refused(p).text
        if (!f.exists()) return "NOT_FOUND: $p"
        rules.deleteRefusal(f)?.let { return "REFUSED: will not delete $it" }
        val files = f.walkTopDown().filter { it.isFile }.toList()
        return "would move ${shown(f)} to the trash (${files.size} file(s), ${files.sumOf { it.length() }} B); file_restore or undo brings it back"
    }

    override suspend fun files(args: Args): ToolResult {
        val f = path(args) ?: return refused(args.str("path"))
        if (!f.exists()) return ToolResult("NOT_FOUND: ${args.str("path")}", Effect.FAILED)
        rules.deleteRefusal(f)?.let { return ToolResult("REFUSED: will not delete $it", Effect.FAILED) }
        val trashed = rules.trash(f)
        val token = UndoLedger.shared.issue("file_restore", buildJsonObject { put("path", shown(trashed)) })
        return ToolResult(
            "Moved ${shown(f)} to the trash. Undo: file_restore path=${shown(trashed)}${UndoLedger.line(token)}",
            Effect.CHANGED,
            verification = if (!f.exists() && trashed.exists()) Verification.VERIFIED else Verification.CONTRADICTED,
        )
    }
}

private class FileRestore(context: Context, rules: Lazy<FileRules>) : FileTool(
    context,
    rules,
    "file_restore",
    Risk.WRITE,
    "Bring a file back from the trash to where it was (the path file_delete returned, under /sdcard/.clavent-trash).\n" +
        "Policy: may ask.",
    { string("path", "Trash path from file_delete", required = true) },
) {
    override suspend fun files(args: Args): ToolResult {
        val f = path(args) ?: return refused(args.str("path"))
        if (!f.exists() || !f.path.startsWith(rules.trashDir.path)) return ToolResult("NOT_FOUND: ${args.str("path")} is not in the trash", Effect.FAILED)
        return runCatching { rules.restore(f) }.fold(
            { ToolResult("Restored ${shown(it)}", Effect.CHANGED, verification = Verification.VERIFIED) },
            { ToolResult("Could not restore: ${it.message}", Effect.FAILED) },
        )
    }
}

private fun JsonObject.s(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull

private class FileWrite(context: Context, rules: Lazy<FileRules>) :
    FileTool(
        context,
        rules,
        "file_write",
        Risk.WRITE,
        "Write a text file in shared storage. mode=replace (default; an existing file needs overwrite=true), append (adds a " +
            "line at the end) or insert_at (before 1-based line). Folders are created. Binary files are refused. The result " +
            "gives an undo token.\nPolicy: may ask.",
        {
            string("path", "File path", required = true)
            string("text", "Text to write", required = true)
            string("mode", "replace, append or insert_at", enum = FileEdit.MODES)
            integer("line", "For insert_at: 1-based line to insert before")
            boolean("overwrite", "Replace an existing file")
        },
    ),
    DryRunnable {
    override suspend fun preview(args: JsonObject): String =
        FileWriteOps.preview(rules, args.s("path").orEmpty(), args.s("text").orEmpty(), args.s("mode") ?: "replace", args.s("line")?.toIntOrNull(), args.s("overwrite") == "true")

    override suspend fun files(args: Args): ToolResult {
        val path = args.str("path").orEmpty()
        return when (val o = FileWriteOps.write(rules, path, args.str("text").orEmpty(), args.str("mode") ?: "replace", args.int("line"), args.bool("overwrite") == true)) {
            is FileWriteOps.Outcome.Refused -> ToolResult("${o.code}: ${o.message}", Effect.FAILED)
            is FileWriteOps.Outcome.Written -> {
                val shown = shown(o.file)
                val undo = FileWriteOps.inverse(o, shown)?.let { (t, a) -> UndoLedger.line(UndoLedger.shared.issue(t, a)) }.orEmpty()
                ToolResult(
                    "${if (o.previous == null) "Created" else "Wrote"} $shown (${o.content.length} characters)$undo",
                    Effect.CHANGED,
                    verification = if (runCatching { o.file.readText() }.getOrNull() == o.content) Verification.VERIFIED else Verification.CONTRADICTED,
                )
            }
        }
    }
}
