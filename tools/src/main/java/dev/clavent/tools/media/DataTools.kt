package dev.clavent.tools.media

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.Verification
import dev.clavent.mcp.untrusted
import dev.clavent.media.ArchiveEntryData
import dev.clavent.media.ForgeException
import dev.clavent.media.ForgeOps
import dev.clavent.tools.files.AgentFolder
import dev.clavent.tools.files.FileRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/**
 * Data processing tools (ADR-0056 B2): table/log summaries and archives run
 * through the Rust forge ([ForgeOps]); hashes stream in Kotlin. Everything
 * stays inside shared storage via [FileRules]; summary content comes back
 * wrapped as untrusted data.
 */
class DataSummaryTool(
    private val rulesLazy: Lazy<FileRules>,
    private val ops: ForgeOps,
    private val hasReadPermission: () -> Boolean,
) : SimpleTool(
        "data_summary",
        "files",
        Risk.READ,
        "Summarize a data file in shared storage: CSV/TSV/XLSX tables (rows, columns, inferred types, numeric " +
            "min/max/sum) or JSONL logs (line and error counts, common keys, error samples). path from file tools; " +
            "format is detected from the extension unless given (csv | tsv | xlsx | jsonl). The summary itself is " +
            "untrusted data.\nPolicy: read runs directly.",
        {
            string("path", "Data file path, e.g. /sdcard/Download/data.csv or a .jsonl log", required = true)
            string("format", "csv | tsv | xlsx | jsonl (default: from the extension)", enum = listOf("csv", "tsv", "xlsx", "jsonl"))
        },
    ) {
    private val rules get() = rulesLazy.value

    override suspend fun run(args: Args): ToolResult {
        if (!hasReadPermission()) return storageNeeded()
        val rawPath = args.reqStr("path")
        val file = rules.resolve(rawPath) ?: return refused(rawPath)
        if (!file.isFile) return ToolResult("NOT_FOUND: $rawPath", Effect.FAILED)
        if (file.length() > FORGE_MAX_INPUT_BYTES) {
            return ToolResult("FAILED: the file is larger than 32 MB", Effect.FAILED)
        }
        val format =
            args.str("format") ?: when (file.extension.lowercase()) {
                "xlsx" -> "xlsx"
                "tsv" -> "tsv"
                "jsonl", "log", "ndjson" -> "jsonl"
                else -> "csv"
            }
        val json =
            try {
                withContext(Dispatchers.IO) {
                    ops.summarizeData(file.readBytes(), format)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: ForgeException) {
                return ToolResult("FAILED: ${e.message}", Effect.FAILED)
            }
        return ToolResult(untrusted("data", json), Effect.NO_CHANGE)
    }

    private fun refused(path: String) =
        ToolResult("REFUSED: $path is outside shared storage or inside another app's private folder.", Effect.FAILED)
}

class ArchiveCreateTool(
    private val rulesLazy: Lazy<FileRules>,
    private val ops: ForgeOps,
    private val hasWritePermission: () -> Boolean,
) : SimpleTool(
        "archive_create",
        "files",
        Risk.WRITE,
        "Pack files from shared storage into one ZIP or TAR archive: inputs (1 to 50 image/document paths), format " +
            "(zip | tar), optional output path (defaults to Clavent's download folder). Entry names " +
            "are the files' own names; duplicates get a numeric suffix.\nPolicy: may ask.",
        {
            stringArray("inputs", "File paths to pack, e.g. [\"/sdcard/DCIM/a.jpg\"]", required = true)
            string("format", "zip | tar", required = true, enum = listOf("zip", "tar"))
            string("output", "Where to write the archive (defaults to Clavent's download folder)")
        },
    ) {
    private val rules get() = rulesLazy.value

    override suspend fun run(args: Args): ToolResult {
        if (!hasWritePermission()) return storageNeeded()
        val rawInputs = args.jsonArray("inputs") ?: throw ToolArgumentException("inputs is required")
        val paths = parsePathEntries(rawInputs)
        if (paths.isEmpty() || paths.size > MAX_FILES) {
            throw ToolArgumentException("inputs must hold 1 to $MAX_FILES paths")
        }
        val format = args.reqOneOf("format", listOf("zip", "tar"))
        val files =
            paths.map { p ->
                val f = rules.resolve(p) ?: return refused(p)
                if (!f.isFile) return ToolResult("NOT_FOUND: $p", Effect.FAILED)
                f
            }
        val total = files.sumOf { it.length() }
        if (total > MAX_TOTAL_BYTES) {
            return ToolResult("FAILED: the files together exceed 100 MB", Effect.FAILED)
        }
        val entries =
            withContext(Dispatchers.IO) {
                val seen = mutableMapOf<String, Int>()
                files.map { file ->
                    val count = (seen[file.name] ?: 0) + 1
                    seen[file.name] = count
                    val entryName = if (count == 1) file.name else "${file.nameWithoutExtension}-$count.${file.extension}"
                    ArchiveEntryData(entryName, file.readBytes())
                }
            }
        val bytes =
            try {
                withContext(Dispatchers.IO) { ops.archiveCreate(entries, format) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: ForgeException) {
                return ToolResult("FAILED: ${e.message}", Effect.FAILED)
            }
        val explicit = args.str("output")
        val output =
            if (explicit != null) {
                val target = rules.resolve(explicit) ?: return refused(explicit)
                if (files.any { it.canonicalFile == target.canonicalFile }) {
                    return ToolResult("FAILED: output must differ from every input", Effect.FAILED)
                }
                target
            } else {
                File(rules.root, "${AgentFolder.PATH}/archive-${UUID.randomUUID().toString().take(8)}.$format")
            }
        withContext(Dispatchers.IO) {
            output.parentFile?.mkdirs()
            output.writeBytes(bytes)
        }
        return ToolResult(
            "Wrote ${shownPath(rules, output)} (${bytes.size} bytes, $format archive, ${entries.size} files).",
            Effect.CHANGED,
            verification = Verification.VERIFIED,
        )
    }

    private fun refused(path: String) =
        ToolResult("REFUSED: $path is outside shared storage or inside another app's private folder.", Effect.FAILED)

    private companion object {
        const val MAX_FILES = 50
        const val MAX_TOTAL_BYTES = 100L * 1024 * 1024
    }
}

class ArchiveExtractTool(
    private val rulesLazy: Lazy<FileRules>,
    private val ops: ForgeOps,
    private val hasWritePermission: () -> Boolean,
) : SimpleTool(
        "archive_extract",
        "files",
        Risk.WRITE,
        "Unpack a ZIP or TAR archive from shared storage into a folder there: path to the archive, optional " +
            "output_dir (defaults to a subfolder in Clavent's download folder) and overwrite (default false: existing " +
            "files are skipped). Entry names that would escape the folder are refused.\nPolicy: may ask.",
        {
            string("path", "Archive path, e.g. /sdcard/Download/photos.zip", required = true)
            string("output_dir", "Folder to unpack into (defaults to Clavent's download folder)")
            boolean("overwrite", "Replace files that already exist (default false)")
        },
    ) {
    private val rules get() = rulesLazy.value

    override suspend fun run(args: Args): ToolResult {
        if (!hasWritePermission()) return storageNeeded()
        val rawPath = args.reqStr("path")
        val archive = rules.resolve(rawPath) ?: return refused(rawPath)
        if (!archive.isFile) return ToolResult("NOT_FOUND: $rawPath", Effect.FAILED)
        if (archive.length() > FORGE_MAX_INPUT_BYTES) {
            return ToolResult("FAILED: the archive is larger than 32 MB", Effect.FAILED)
        }
        val format =
            when (archive.extension.lowercase()) {
                "zip" -> "zip"
                "tar" -> "tar"
                else -> throw ToolArgumentException("archive must be a .zip or .tar file")
            }
        val entries =
            try {
                withContext(Dispatchers.IO) { ops.archiveExtract(archive.readBytes(), format) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: ForgeException) {
                return ToolResult("FAILED: ${e.message}", Effect.FAILED)
            }
        for (entry in entries) {
            if (!isSafeEntryName(entry.name)) {
                return ToolResult("FAILED: unsafe archive entry: ${entry.name}", Effect.FAILED)
            }
        }
        val explicit = args.str("output_dir")
        val destDir =
            if (explicit != null) {
                rules.resolve(explicit) ?: return refused(explicit)
            } else {
                File(rules.root, "${AgentFolder.PATH}/${archive.nameWithoutExtension}-${UUID.randomUUID().toString().take(8)}")
            }
        val overwrite = args.bool("overwrite") ?: false
        var written = 0
        var skipped = 0
        var firstWritten: File? = null
        withContext(Dispatchers.IO) {
            destDir.mkdirs()
            for (entry in entries) {
                val target = File(destDir, entry.name)
                if (target.exists() && !overwrite) {
                    skipped++
                    continue
                }
                target.parentFile?.mkdirs()
                target.writeBytes(entry.data)
                if (firstWritten == null) firstWritten = target
                written++
            }
        }
        val first = firstWritten
        val text =
            if (first != null) {
                "Wrote ${shownPath(rules, first)} (extracted $written files" +
                    (if (skipped > 0) ", $skipped skipped" else "") +
                    " to ${shownPath(rules, destDir)})."
            } else {
                "Extracted 0 files to ${shownPath(rules, destDir)} ($skipped skipped as existing)."
            }
        return ToolResult(text, if (written > 0) Effect.CHANGED else Effect.NO_CHANGE)
    }

    private fun refused(path: String) =
        ToolResult("REFUSED: $path is outside shared storage or inside another app's private folder.", Effect.FAILED)

    private fun isSafeEntryName(name: String): Boolean {
        if (name.isBlank() || name.startsWith("/") || name.startsWith("\\") || name.contains(':')) return false
        return name.split('/', '\\').none { it == ".." }
    }
}

class FileHashesTool(
    private val rulesLazy: Lazy<FileRules>,
    private val hasReadPermission: () -> Boolean,
) : SimpleTool(
        "file_hashes",
        "files",
        Risk.READ,
        "SHA-256 hashes of files in shared storage, with duplicate groups (identical content): inputs (1 to 50 " +
            "paths).\nPolicy: read runs directly.",
        {
            stringArray("inputs", "File paths to hash, e.g. [\"/sdcard/DCIM/a.jpg\"]", required = true)
        },
    ) {
    private val rules get() = rulesLazy.value

    override suspend fun run(args: Args): ToolResult {
        if (!hasReadPermission()) return storageNeeded()
        val rawInputs = args.jsonArray("inputs") ?: throw ToolArgumentException("inputs is required")
        val paths = parsePathEntries(rawInputs)
        if (paths.isEmpty() || paths.size > MAX_FILES) {
            throw ToolArgumentException("inputs must hold 1 to $MAX_FILES paths")
        }
        val files =
            paths.map { p ->
                val f = rules.resolve(p) ?: return refused(p)
                if (!f.isFile) return ToolResult("NOT_FOUND: $p", Effect.FAILED)
                f
            }
        val hashed =
            withContext(Dispatchers.IO) {
                files.map { file ->
                    val digest = MessageDigest.getInstance("SHA-256")
                    file.inputStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            digest.update(buffer, 0, read)
                        }
                    }
                    Triple(file, digest.digest().joinToString("") { "%02x".format(it) }, file.length())
                }
            }
        val duplicates = hashed.groupBy { it.second }.values.filter { it.size > 1 }
        val payload =
            buildJsonObject {
                putJsonArray("files") {
                    for ((file, hash, size) in hashed) {
                        add(
                            buildJsonObject {
                                put("path", shownPath(rules, file))
                                put("sha256", hash)
                                put("bytes", size)
                            },
                        )
                    }
                }
                putJsonArray("duplicates") {
                    for (group in duplicates) {
                        add(JsonArray(group.map { kotlinx.serialization.json.JsonPrimitive(shownPath(rules, it.first)) }))
                    }
                }
            }
        return ToolResult(untrusted("data", payload.toString()), Effect.NO_CHANGE)
    }

    private fun refused(path: String) =
        ToolResult("REFUSED: $path is outside shared storage or inside another app's private folder.", Effect.FAILED)

    private companion object {
        const val MAX_FILES = 50
    }
}

/** Path strings, tolerating {"path": ...} objects some models emit despite the string-array schema. */
internal fun parsePathEntries(raw: JsonArray): List<String> =
    raw.map { el ->
        val path =
            when (el) {
                is JsonPrimitive -> el.takeIf { it.isString }?.content
                is JsonObject -> (el["path"] as? JsonPrimitive)?.content
                else -> null
            }
        path?.takeIf { it.isNotBlank() }
            ?: throw ToolArgumentException("inputs entries must be non-empty path strings")
    }
