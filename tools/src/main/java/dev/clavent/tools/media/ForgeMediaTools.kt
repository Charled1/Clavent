package dev.clavent.tools.media

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ImageContent
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.Verification
import dev.clavent.media.ForgeException
import dev.clavent.media.ForgeOps
import dev.clavent.tools.files.AgentFolder
import dev.clavent.tools.files.FileRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.UUID

/**
 * Media forge tools (ADR-0056, P1): image transforms and bar charts rendered
 * by the Rust forge behind [ForgeOps]. Inputs and outputs stay inside shared
 * storage ([FileRules]); the result reports the written path and dimensions.
 */
// Forge limits and the storageNeeded/shownPath/inlineImage helpers live in :tools (MediaLogic.kt, G2/A1).

class ImageTransformTool(
    private val rulesLazy: Lazy<FileRules>,
    private val ops: ForgeOps,
    private val hasStoragePermission: () -> Boolean,
) : SimpleTool(
        "image_transform",
        "files",
        Risk.WRITE,
        "Transform a picture in shared storage with the on-device forge: resize to a max dimension, crop, rotate, or " +
            "convert (png/jpeg). path: from gallery_list or file tools. op: resize needs max_dim; crop needs x, y, " +
            "width, height; rotate needs quarter_turns (1 = 90 degrees clockwise); convert needs format and optional " +
            "quality (jpeg, 1-100, default 85). output: where to write (default: next to the input with an -op- name); " +
            "it must differ from the input.\nPolicy: may ask.",
        {
            string("path", "Picture path, e.g. /sdcard/DCIM/photo.jpg or a path from gallery_list", required = true)
            string("op", "resize | crop | rotate | convert", required = true, enum = listOf("resize", "crop", "rotate", "convert"))
            integer("max_dim", "Resize: maximum width and height in pixels (never upscales)")
            integer("x", "Crop: left edge in pixels")
            integer("y", "Crop: top edge in pixels")
            integer("width", "Crop: width in pixels")
            integer("height", "Crop: height in pixels")
            integer("quarter_turns", "Rotate: 90-degree steps clockwise (may be negative)")
            string("format", "Convert: png or jpeg", enum = listOf("png", "jpeg"))
            integer("quality", "Convert to jpeg: 1-100, default 85")
            string("output", "Where to write, e.g. /sdcard/Download/photo-small.jpg (default: next to the input)")
        },
    ) {
    private val rules get() = rulesLazy.value

    override suspend fun run(args: Args): ToolResult {
        if (!hasStoragePermission()) return storageNeeded()
        val rawPath = args.reqStr("path")
        val input = rules.resolve(rawPath) ?: return refused(rawPath)
        if (!input.isFile) return ToolResult("NOT_FOUND: $rawPath", Effect.FAILED)
        if (input.length() > FORGE_MAX_INPUT_BYTES) {
            return ToolResult("FAILED: the picture is larger than 32 MB", Effect.FAILED)
        }
        val op = args.reqOneOf("op", listOf("resize", "crop", "rotate", "convert"))
        val bytes = withContext(Dispatchers.IO) { input.readBytes() }
        val produced =
            try {
                withContext(Dispatchers.IO) { transform(args, op, bytes) }
            } catch (e: ForgeException) {
                return ToolResult("FAILED: ${e.message}", Effect.FAILED)
            }
        val explicit = args.str("output")
        val output =
            if (explicit != null) {
                val target = rules.resolve(explicit) ?: return refused(explicit)
                if (target.canonicalFile == input.canonicalFile) {
                    return ToolResult("FAILED: output must differ from the input; give a new name", Effect.FAILED)
                }
                target
            } else {
                File(input.parentFile, "${input.nameWithoutExtension}-$op-${UUID.randomUUID().toString().take(8)}.${produced.extension}")
            }
        withContext(Dispatchers.IO) {
            output.parentFile?.mkdirs()
            output.writeBytes(produced.bytes)
        }
        val dims =
            try {
                withContext(Dispatchers.IO) { ops.dimensions(produced.bytes) }
            } catch (e: ForgeException) {
                null
            }
        val sizeText = dims?.let { "${it.first}x${it.second}, " }.orEmpty()
        return ToolResult(
            "Wrote ${shownPath(rules, output)} ($sizeText${produced.bytes.size} bytes, $op) from ${shownPath(rules, input)}.",
            Effect.CHANGED,
            image = inlineImage(produced.bytes, produced.mime),
            verification = if (dims != null) Verification.VERIFIED else null,
        )
    }

    private data class Produced(
        val bytes: ByteArray,
        val extension: String,
        val mime: String,
    )

    private fun transform(
        args: Args,
        op: String,
        bytes: ByteArray,
    ): Produced =
        when (op) {
            "resize" -> {
                val maxDim = args.reqInt("max_dim")
                if (maxDim <= 0) throw ToolArgumentException("max_dim must be positive")
                Produced(ops.resizeToMaxDim(bytes, maxDim), "png", "image/png")
            }
            "crop" -> {
                val x = args.reqInt("x")
                val y = args.reqInt("y")
                val width = args.reqInt("width")
                val height = args.reqInt("height")
                if (x < 0 || y < 0) throw ToolArgumentException("x and y must be at least 0")
                if (width <= 0 || height <= 0) throw ToolArgumentException("width and height must be positive")
                Produced(ops.crop(bytes, x, y, width, height), "png", "image/png")
            }
            "rotate" -> {
                val turns = args.reqInt("quarter_turns")
                Produced(ops.rotate(bytes, turns), "png", "image/png")
            }
            else -> {
                val format = args.reqOneOf("format", listOf("png", "jpeg"))
                val quality = args.int("quality") ?: 85
                if (quality !in 1..100) throw ToolArgumentException("quality must be within 1..100")
                Produced(
                    ops.convert(bytes, format, quality),
                    if (format == "jpeg") "jpg" else "png",
                    if (format == "jpeg") "image/jpeg" else "image/png",
                )
            }
        }

    private fun refused(path: String) =
        ToolResult("REFUSED: $path is outside shared storage or inside another app's private folder.", Effect.FAILED)
}

class ImageChartTool(
    private val rulesLazy: Lazy<FileRules>,
    private val ops: ForgeOps,
    private val hasStoragePermission: () -> Boolean,
) : SimpleTool(
        "image_chart",
        "files",
        Risk.WRITE,
        "Draw a bar chart PNG on the phone from numbers: values (1 to 1000 finite numbers, one bar each), optional " +
            "title, width and height in pixels (default 960x600, each 16 to 4096), output path (default " +
            "Clavent's download folder). Bars grow from the smallest value; the result text repeats the " +
            "title and the value count.\nPolicy: may ask.",
        {
            numberArray("values", "The numbers to chart, one bar per number", required = true)
            string("title", "Chart title, repeated in the result text")
            integer("width", "Image width in pixels (default 960)")
            integer("height", "Image height in pixels (default 600)")
            string("output", "Where to write, e.g. /sdcard/Download/Clavent/sales.png")
        },
    ) {
    private val rules get() = rulesLazy.value

    override suspend fun run(args: Args): ToolResult {
        if (!hasStoragePermission()) return storageNeeded()
        val values = args.doubleList("values") ?: throw ToolArgumentException("values is required")
        if (values.isEmpty() || values.size > FORGE_CHART_MAX_VALUES) {
            throw ToolArgumentException("values must hold 1 to $FORGE_CHART_MAX_VALUES numbers")
        }
        val width = args.int("width") ?: 960
        val height = args.int("height") ?: 600
        if (width !in 16..FORGE_CHART_MAX_DIM || height !in 16..FORGE_CHART_MAX_DIM) {
            throw ToolArgumentException("width and height must be within 16 to $FORGE_CHART_MAX_DIM")
        }
        val png =
            try {
                withContext(Dispatchers.IO) { ops.chart(values, width, height) }
            } catch (e: ForgeException) {
                return ToolResult("FAILED: ${e.message}", Effect.FAILED)
            }
        val explicit = args.str("output")
        val output =
            if (explicit != null) {
                rules.resolve(explicit)
                    ?: return ToolResult(
                        "REFUSED: $explicit is outside shared storage or inside another app's private folder.",
                        Effect.FAILED,
                    )
            } else {
                File(rules.root, "${AgentFolder.PATH}/chart-${UUID.randomUUID().toString().take(8)}.png")
            }
        withContext(Dispatchers.IO) {
            output.parentFile?.mkdirs()
            output.writeBytes(png)
        }
        val title = args.str("title")
        val titleText = title?.let { " \"$it\"" }.orEmpty()
        return ToolResult(
            "Wrote ${shownPath(rules, output)} (${width}x$height PNG$titleText, ${values.size} bars).",
            Effect.CHANGED,
            image = inlineImage(png, "image/png"),
            verification = Verification.VERIFIED,
        )
    }
}

class DocCreateTool(
    private val rulesLazy: Lazy<FileRules>,
    private val ops: ForgeOps,
    private val hasStoragePermission: () -> Boolean,
) : SimpleTool(
        "doc_create",
        "files",
        Risk.WRITE,
        "Create PDF, Word (docx), Excel (xlsx) or PowerPoint (pptx) files. Build one from structured " +
            "blocks: format (pdf | docx | xlsx | pptx), optional title, and blocks: an array of objects, each " +
            "with type heading | paragraph | bullet | table | chart. heading/paragraph/bullet carry text; " +
            "table carries headers (array of strings) and rows (array of arrays of strings); chart carries " +
            "values (array of numbers) and is drawn as a bar chart image (in xlsx the values are written as " +
            "cells instead). output: where to write (default Clavent's download folder).\nPolicy: may ask.",
        {
            string("format", "pdf | docx | xlsx | pptx", required = true, enum = listOf("pdf", "docx", "xlsx", "pptx"))
            string("title", "Document title")
            jsonArray(
                "blocks",
                "Content blocks: {type, text} for heading/paragraph/bullet; {type:\"table\", headers, rows}; " +
                    "{type:\"chart\", values}",
                required = true,
            )
            string("output", "Where to write, e.g. /sdcard/Download/Clavent/rapor.pdf")
        },
    ) {
    private val rules get() = rulesLazy.value

    override suspend fun run(args: Args): ToolResult {
        if (!hasStoragePermission()) return storageNeeded()
        val format = args.reqOneOf("format", listOf("pdf", "docx", "xlsx", "pptx"))
        val blocks = args.jsonArray("blocks") ?: throw ToolArgumentException("blocks is required")
        if (blocks.isEmpty() || blocks.size > FORGE_DOC_MAX_BLOCKS) {
            throw ToolArgumentException("blocks must hold 1 to $FORGE_DOC_MAX_BLOCKS entries")
        }
        val title = args.str("title")
        val spec =
            buildJsonObject {
                if (title != null) put("title", title)
                put("blocks", blocks)
            }
        val specJson = spec.toString()
        if (specJson.length > FORGE_DOC_MAX_SPEC_CHARS) {
            throw ToolArgumentException("document spec is longer than $FORGE_DOC_MAX_SPEC_CHARS characters")
        }
        val bytes =
            try {
                withContext(Dispatchers.IO) { ops.docRender(specJson, format) }
            } catch (e: ForgeException) {
                return ToolResult("FAILED: ${e.message}", Effect.FAILED)
            }
        if (bytes.isEmpty()) {
            return ToolResult("FAILED: the forge produced an empty document", Effect.FAILED)
        }
        val explicit = args.str("output")
        val output =
            if (explicit != null) {
                rules.resolve(explicit)
                    ?: return ToolResult(
                        "REFUSED: $explicit is outside shared storage or inside another app's private folder.",
                        Effect.FAILED,
                    )
            } else {
                val slug =
                    title
                        ?.lowercase()
                        ?.replace(Regex("[^a-z0-9]+"), "-")
                        ?.trim('-')
                        ?.take(30)
                        ?.ifBlank { "document" } ?: "document"
                File(rules.root, "${AgentFolder.PATH}/$slug-${UUID.randomUUID().toString().take(8)}.$format")
            }
        withContext(Dispatchers.IO) {
            output.parentFile?.mkdirs()
            output.writeBytes(bytes)
        }
        return ToolResult(
            "Wrote ${shownPath(rules, output)} (${bytes.size} bytes, ${format.uppercase()}, ${blocks.size} blocks).",
            Effect.CHANGED,
            verification = Verification.VERIFIED,
        )
    }
}
