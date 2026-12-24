package dev.clavent.tools.media

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.Verification
import dev.clavent.mcp.untrusted
import dev.clavent.media.DiffTargetData
import dev.clavent.media.ForgeException
import dev.clavent.media.ForgeOps
import dev.clavent.tools.files.FileRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Self-coding diff helpers (ADR-0056 B3): create a unified diff between two
 * shared-storage files, check a patch file against the current contents, and
 * apply it. Reading and checking never write; applying goes through the
 * policy approval and only ever touches paths that resolve inside shared
 * storage. Diff computation/application runs in the Rust forge.
 */
class DiffCreateTool(
    private val rulesLazy: Lazy<FileRules>,
    private val ops: ForgeOps,
    private val hasReadPermission: () -> Boolean,
) : SimpleTool(
        "diff_create",
        "files",
        Risk.READ,
        "Create a unified diff (3 context lines) between two text files in shared storage: path_a (old) and path_b " +
            "(new), optional labels (default: their shown paths). The diff comes back as untrusted data.\n" +
            "Policy: read runs directly.",
        {
            string("path_a", "The old file, e.g. /sdcard/Download/Clavent/a.txt", required = true)
            string("path_b", "The new file, e.g. /sdcard/Download/Clavent/b.txt", required = true)
            string("label_a", "Header label for the old side (default: its shown path)")
            string("label_b", "Header label for the new side (default: its shown path)")
        },
    ) {
    private val rules get() = rulesLazy.value

    override suspend fun run(args: Args): ToolResult {
        if (!hasReadPermission()) return storageNeeded()
        val rawA = args.reqStr("path_a")
        val rawB = args.reqStr("path_b")
        val fileA = rules.resolve(rawA) ?: return refused(rawA)
        val fileB = rules.resolve(rawB) ?: return refused(rawB)
        if (!fileA.isFile) return ToolResult("NOT_FOUND: $rawA", Effect.FAILED)
        if (!fileB.isFile) return ToolResult("NOT_FOUND: $rawB", Effect.FAILED)
        if (fileA.length() > MAX_DIFF_BYTES || fileB.length() > MAX_DIFF_BYTES) {
            return ToolResult("FAILED: files over 1 MB cannot be diffed here", Effect.FAILED)
        }
        val diff =
            try {
                withContext(Dispatchers.IO) {
                    ops.diffTexts(
                        fileA.readText(),
                        fileB.readText(),
                        args.str("label_a") ?: shownPath(rules, fileA),
                        args.str("label_b") ?: shownPath(rules, fileB),
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: ForgeException) {
                return ToolResult("FAILED: ${e.message}", Effect.FAILED)
            }
        if (diff.isBlank()) return ToolResult("Files are identical.", Effect.NO_CHANGE)
        return ToolResult(untrusted("diff", diff), Effect.NO_CHANGE)
    }

    private fun refused(path: String) =
        ToolResult("REFUSED: $path is outside shared storage or inside another app's private folder.", Effect.FAILED)
}

class DiffCheckTool(
    private val rulesLazy: Lazy<FileRules>,
    private val ops: ForgeOps,
    private val hasReadPermission: () -> Boolean,
) : SimpleTool(
        "diff_check",
        "files",
        Risk.READ,
        "Dry-run a unified-diff patch file against the current shared-storage files it touches: path to the .patch " +
            "file. Returns one OK/FAIL line per file; nothing is written.\nPolicy: read runs directly.",
        {
            string("path", "Patch file path, e.g. /sdcard/Download/Clavent/fix.patch", required = true)
        },
    ) {
    private val rules get() = rulesLazy.value

    override suspend fun run(args: Args): ToolResult {
        if (!hasReadPermission()) return storageNeeded()
        val rawPatch = args.reqStr("path")
        val patchFile = rules.resolve(rawPatch) ?: return refused(rawPatch)
        if (!patchFile.isFile) return ToolResult("NOT_FOUND: $rawPatch", Effect.FAILED)
        if (patchFile.length() > MAX_PATCH_BYTES) {
            return ToolResult("FAILED: the patch is larger than 256 KB", Effect.FAILED)
        }
        val patch = withContext(Dispatchers.IO) { patchFile.readText() }
        val targets = patchTargetsOrRefusal(patch) ?: return refused(patchTargetPaths(patch).firstOrNull().orEmpty())
        val report =
            try {
                withContext(Dispatchers.IO) { ops.checkUnifiedDiff(targets, patch) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: ForgeException) {
                return ToolResult("FAILED: ${e.message}", Effect.FAILED)
            }
        return ToolResult(untrusted("diff", report), Effect.NO_CHANGE)
    }

    private fun refused(path: String) =
        ToolResult("REFUSED: $path is outside shared storage or inside another app's private folder.", Effect.FAILED)

    /** Resolves every patch target inside shared storage; null when any would escape it. */
    private fun patchTargetsOrRefusal(patch: String): List<DiffTargetData>? {
        val paths = patchTargetPaths(patch)
        if (paths.isEmpty() || paths.size > MAX_PATCH_FILES) return null
        val targets = mutableListOf<DiffTargetData>()
        for (path in paths) {
            val file = rules.resolve(path) ?: return null
            targets += DiffTargetData(path, if (file.isFile) file.readText() else "")
        }
        return targets
    }
}

class DiffApplyTool(
    private val rulesLazy: Lazy<FileRules>,
    private val ops: ForgeOps,
    private val hasWritePermission: () -> Boolean,
) : SimpleTool(
        "diff_apply",
        "files",
        Risk.WRITE,
        "Apply a unified-diff patch file to shared-storage files: path to the .patch file, optional dry_run " +
            "(check only, default false). Every context line is verified before anything is written; targets that " +
            "would escape shared storage are refused. New files are created, /dev/null targets are deleted.\n" +
            "Policy: may ask.",
        {
            string("path", "Patch file path, e.g. /sdcard/Download/Clavent/fix.patch", required = true)
            boolean("dry_run", "Only check the patch (default false)")
        },
    ) {
    private val rules get() = rulesLazy.value

    override suspend fun run(args: Args): ToolResult {
        if (!hasWritePermission()) return storageNeeded()
        val rawPatch = args.reqStr("path")
        val patchFile = rules.resolve(rawPatch) ?: return refused(rawPatch)
        if (!patchFile.isFile) return ToolResult("NOT_FOUND: $rawPatch", Effect.FAILED)
        if (patchFile.length() > MAX_PATCH_BYTES) {
            return ToolResult("FAILED: the patch is larger than 256 KB", Effect.FAILED)
        }
        val patch = withContext(Dispatchers.IO) { patchFile.readText() }
        val pathNames = patchTargetPaths(patch)
        if (pathNames.isEmpty()) {
            return ToolResult("FAILED: the patch contains no file headers", Effect.FAILED)
        }
        if (pathNames.size > MAX_PATCH_FILES) {
            return ToolResult("FAILED: the patch touches more than $MAX_PATCH_FILES files", Effect.FAILED)
        }
        // Resolve every target before the forge runs, so a refused path can
        // never leave a half-applied patch behind.
        val targets = mutableListOf<DiffTargetData>()
        val resolved = linkedMapOf<String, File>()
        for (path in pathNames) {
            val file = rules.resolve(path) ?: return refused(path)
            resolved[path] = file
            targets += DiffTargetData(path, if (file.isFile) withContext(Dispatchers.IO) { file.readText() } else "")
        }
        if (args.bool("dry_run") == true) {
            val report =
                try {
                    ops.checkUnifiedDiff(targets, patch)
                } catch (e: ForgeException) {
                    return ToolResult("FAILED: ${e.message}", Effect.FAILED)
                }
            return ToolResult(untrusted("diff", report), Effect.NO_CHANGE)
        }
        val applied =
            try {
                withContext(Dispatchers.IO) { ops.applyUnifiedDiff(targets, patch) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: ForgeException) {
                return ToolResult("FAILED: ${e.message}", Effect.FAILED)
            }
        return withContext(Dispatchers.IO) {
            var firstTouched: File? = null
            for (file in applied.files) {
                val target = resolved[file.path] ?: continue
                target.parentFile?.mkdirs()
                target.writeText(file.content)
                if (firstTouched == null) firstTouched = target
            }
            var deletedCount = 0
            for (path in applied.deleted) {
                val target = resolved[path] ?: continue
                if (target.exists() && !target.delete()) {
                    return@withContext ToolResult(
                        "FAILED: applied the patch but could not delete $path",
                        Effect.FAILED,
                    )
                }
                if (firstTouched == null) firstTouched = target
                deletedCount++
            }
            val touched = applied.files.size + deletedCount
            val first = firstTouched
            val head =
                if (first != null) {
                    "Wrote ${shownPath(rules, first)} (applied patch to $touched files)."
                } else {
                    "Applied patch to $touched files."
                }
            val lines = applied.files.joinToString("\n") { "${it.path}: updated" }
            val deletedLines = applied.deleted.joinToString("\n") { "$it: deleted" }
            val body = listOf(head, lines, deletedLines).filter { it.isNotBlank() }.joinToString("\n")
            ToolResult(body, if (touched > 0) Effect.CHANGED else Effect.NO_CHANGE, verification = Verification.VERIFIED)
        }
    }

    private fun refused(path: String) =
        ToolResult("REFUSED: $path is outside shared storage or inside another app's private folder.", Effect.FAILED)
}

/** File paths a unified patch touches (both sides, a/ b/ stripped, /dev/null skipped), in order. */
internal fun patchTargetPaths(patch: String): List<String> {
    val out = linkedSetOf<String>()
    for (line in patch.lineSequence()) {
        val raw =
            when {
                line.startsWith("--- ") -> line.drop(4)
                line.startsWith("+++ ") -> line.drop(4)
                else -> continue
            }
        val path = raw.split('\t').first().trim()
        if (path.isEmpty() || path == "/dev/null") continue
        out +=
            when {
                path.startsWith("a/") -> path.drop(2)
                path.startsWith("b/") -> path.drop(2)
                else -> path
            }
    }
    return out.toList()
}

private const val MAX_DIFF_BYTES = 1_000_000L
private const val MAX_PATCH_BYTES = 256_000L
private const val MAX_PATCH_FILES = 50
