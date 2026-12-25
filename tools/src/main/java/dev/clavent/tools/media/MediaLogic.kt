package dev.clavent.tools.media

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ImageContent
import dev.clavent.mcp.ToolResult
import dev.clavent.tools.files.FileRules
import java.io.File
import java.util.Base64

private const val MAX_PAGES = 5

// G2/A1: forge-tool shared limits/helpers, extracted from ForgeMediaTools.kt so the
// generation/video tools in this module can use them too. Public across the module split.
const val FORGE_MAX_INPUT_BYTES = 32L * 1024 * 1024
const val FORGE_INLINE_IMAGE_MAX = 512_000
const val FORGE_CHART_MAX_DIM = 4096
const val FORGE_CHART_MAX_VALUES = 1000
const val FORGE_DOC_MAX_BLOCKS = 200
const val FORGE_DOC_MAX_SPEC_CHARS = 256_000

fun storageNeeded() = ToolResult("Clavent has no storage permission; ask the user to allow Files/Storage for Clavent.", Effect.NEEDS_USER)

fun shownPath(
    rules: FileRules,
    file: File,
): String = "/sdcard/" + file.canonicalFile.relativeTo(rules.root).invariantSeparatorsPath

fun inlineImage(
    bytes: ByteArray,
    mime: String,
): ImageContent? =
    if (bytes.size <= FORGE_INLINE_IMAGE_MAX) {
        ImageContent(mime, Base64.getEncoder().encodeToString(bytes))
    } else {
        null
    }

/** 0-based pages for a 1-based "3" or "2-4" (default the first three), at most five, inside [count]; null if outside. */
fun pageRange(
    spec: String?,
    count: Int,
): IntRange? {
    if (count <= 0) return null
    if (spec.isNullOrBlank()) return 0 until minOf(3, count)
    val parts = spec.trim().split('-').map { it.trim().toIntOrNull() ?: return null }
    val from = parts[0] - 1
    val to = (parts.getOrNull(1) ?: parts[0]) - 1
    if (from < 0 || from >= count || to < from) return null
    return from..minOf(to, count - 1, from + MAX_PAGES - 1)
}
