package dev.clavent.tools.document

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.Verification
import dev.clavent.tools.files.AgentFolder
import dev.clavent.tools.files.FileRules
import dev.clavent.tools.media.FORGE_DOC_MAX_SPEC_CHARS
import dev.clavent.tools.media.shownPath
import dev.clavent.tools.media.storageNeeded
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.util.UUID

private const val RANDOM_SUFFIX_LENGTH = 8
private const val MAX_SLUG_LENGTH = 30

/**
 * `document_create`: native PDF/DOCX/XLSX writer with no forge library (ROADMAP: belge oluşturucu).
 * PDF goes through android.graphics.pdf.PdfDocument ([PdfLayout] + [PdfDocumentRenderer]); DOCX and
 * XLSX are Office Open XML built with java.util.zip ([DocxBuilder], [XlsxBuilder]). Files land in the
 * same Download/Clavent folder as the forge media tools, so the chat file card opens them like doc_create.
 */
class DocumentCreateTool(
    private val rulesLazy: Lazy<FileRules>,
    private val hasStoragePermission: () -> Boolean,
) : SimpleTool(
        "document_create",
        "files",
        Risk.WRITE,
        "Create native PDF, DOCX or XLSX files on the phone (no forge library). " +
            "Follow the bundled belge-olusturucu skill for the exact JSON model and examples. " +
            "format: pdf | docx | xlsx; title optional; blocks: heading (text, level 1-3), paragraph, " +
            "bullet, table (headers, rows; cells are strings or numbers), page_break. " +
            "Turkish characters are kept. Omit output to use Clavent's default download folder.\nPolicy: may ask.",
        {
            string("format", "pdf | docx | xlsx", required = true, enum = listOf("pdf", "docx", "xlsx"))
            string("title", "Document title")
            jsonArray(
                "blocks",
                "Content blocks: {type:\"heading\",text,level?}, {type:\"paragraph\",text}, " +
                    "{type:\"bullet\",text}, {type:\"table\",headers,rows}, {type:\"page_break\"}",
                required = true,
            )
            string("output", "Where to write, e.g. /sdcard/Download/Clavent/rapor.pdf (extension must match format)")
        },
    ) {
    private val rules get() = rulesLazy.value

    override fun summarize(args: JsonObject): String {
        val format = (args["format"] as? JsonPrimitive)?.contentOrNull ?: return "document_create (invalid)"
        val title = (args["title"] as? JsonPrimitive)?.contentOrNull
        val blocks = (args["blocks"] as? JsonArray)?.size ?: 0
        val suffix = title?.takeIf { it.isNotBlank() }?.let { " \"$it\"" }.orEmpty()
        return "document_create ${format.uppercase()}$suffix ($blocks blocks)"
    }

    override suspend fun run(args: Args): ToolResult {
        if (!hasStoragePermission()) return storageNeeded()
        val format = args.reqOneOf("format", listOf("pdf", "docx", "xlsx"))
        val title = args.str("title")
        val blocks = args.jsonArray("blocks") ?: throw ToolArgumentException("blocks is required")
        val specJson =
            buildJsonObject {
                put("format", format)
                title?.let { put("title", it) }
                put("blocks", blocks)
            }.toString()
        if (specJson.length > FORGE_DOC_MAX_SPEC_CHARS) {
            throw ToolArgumentException("document spec is longer than $FORGE_DOC_MAX_SPEC_CHARS characters")
        }
        val spec = DocumentSpecParser.parse(format, title, blocks)
        return when (val choice = resolveOutput(args.str("output"), format, title)) {
            is OutputChoice.Failed -> choice.result
            is OutputChoice.Ok -> writeDocument(spec, choice.file)
        }
    }

    private sealed interface OutputChoice {
        data class Ok(val file: File) : OutputChoice

        data class Failed(val result: ToolResult) : OutputChoice
    }

    private fun resolveOutput(
        explicit: String?,
        format: String,
        title: String?,
    ): OutputChoice =
        when (explicit) {
            null -> {
                val suffix = UUID.randomUUID().toString().take(RANDOM_SUFFIX_LENGTH)
                OutputChoice.Ok(File(rules.root, "${AgentFolder.PATH}/${documentSlug(title)}-$suffix.$format"))
            }
            else -> explicitChoice(explicit, format)
        }

    private fun explicitChoice(
        explicit: String,
        format: String,
    ): OutputChoice =
        when (val resolved = rules.resolve(explicit)) {
            null ->
                OutputChoice.Failed(
                    ToolResult(
                        "REFUSED: $explicit is outside shared storage or inside another app's private folder.",
                        Effect.FAILED,
                    ),
                )
            else ->
                if (!resolved.name.endsWith(".$format", ignoreCase = true)) {
                    OutputChoice.Failed(
                        ToolResult("FAILED: output must end with .$format for format $format.", Effect.FAILED),
                    )
                } else {
                    OutputChoice.Ok(resolved)
                }
        }

    private suspend fun writeDocument(
        spec: DocumentSpec,
        output: File,
    ): ToolResult {
        val size =
            withContext(Dispatchers.IO) {
                when (spec.format) {
                    "pdf" -> {
                        PdfDocumentRenderer.render(spec, output)
                        output.length()
                    }
                    "docx" -> writeBytes(output, DocxBuilder.build(spec))
                    else -> writeBytes(output, XlsxBuilder.build(spec))
                }
            }
        if (size <= 0L) return ToolResult("FAILED: the document writer produced an empty file", Effect.FAILED)
        val verified = output.isFile && output.length() == size
        return ToolResult(
            "Wrote ${shownPath(rules, output)} ($size bytes, ${spec.format.uppercase()}, ${spec.blocks.size} blocks).",
            Effect.CHANGED,
            verification = if (verified) Verification.VERIFIED else Verification.UNVERIFIED,
        )
    }

    private fun writeBytes(
        output: File,
        bytes: ByteArray,
    ): Long {
        output.parentFile?.mkdirs()
        output.writeBytes(bytes)
        return bytes.size.toLong()
    }
}

/** Registers `document_create`; the media factory appends it to the file tools. */
fun documentTools(
    rules: Lazy<FileRules>,
    hasStoragePermission: () -> Boolean,
): List<PhoneTool> = listOf(DocumentCreateTool(rules, hasStoragePermission))

private fun documentSlug(title: String?): String =
    title
        ?.lowercase()
        ?.replace(Regex("[^\\p{L}0-9]+"), "-")
        ?.trim('-')
        ?.take(MAX_SLUG_LENGTH)
        ?.ifBlank { "document" } ?: "document"
