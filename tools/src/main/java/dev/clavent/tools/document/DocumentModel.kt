package dev.clavent.tools.document

import dev.clavent.mcp.ToolArgumentException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.floor

/** One document cell: text stays text and numbers stay numbers (xlsx numeric cells). */
sealed interface DocCell {
    data class Text(val value: String) : DocCell

    data class Number(val value: Double) : DocCell
}

/** One content block of a document; PDF, DOCX and XLSX share this model. */
sealed interface DocBlock {
    data class Heading(
        val text: String,
        val level: Int = 1,
    ) : DocBlock

    data class Paragraph(val text: String) : DocBlock

    data class Bullet(val text: String) : DocBlock

    data class Table(
        val headers: List<DocCell>,
        val rows: List<List<DocCell>>,
    ) : DocBlock

    data object PageBreak : DocBlock
}

/** A validated document; format is pdf, docx or xlsx (the tool schema enforces the set). */
data class DocumentSpec(
    val format: String,
    val title: String?,
    val blocks: List<DocBlock>,
)

/** Size limits of the document model; every rejection names the field to fix. */
object DocumentLimits {
    const val MAX_TITLE_LENGTH = 120
    const val MAX_BLOCKS = 200
    const val MAX_TEXT_LENGTH = 5000
    const val MAX_CELL_LENGTH = 1000
    const val MAX_COLUMNS = 20
    const val MAX_ROWS = 500
    const val MIN_HEADING_LEVEL = 1
    const val MAX_HEADING_LEVEL = 3
}

private const val MAX_EXACT_INTEGER = 1e15

/** Strict parser for the JSON document model: unknown fields and ragged tables are rejected. */
object DocumentSpecParser {
    fun parse(
        format: String,
        title: String?,
        blocks: JsonArray,
    ): DocumentSpec {
        val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanTitle != null) {
            if (cleanTitle.length > DocumentLimits.MAX_TITLE_LENGTH) {
                fail("title must be at most ${DocumentLimits.MAX_TITLE_LENGTH} characters")
            }
            if (cleanTitle.any { it.isISOControl() }) fail("title must not contain control characters")
        }
        if (blocks.isEmpty() || blocks.size > DocumentLimits.MAX_BLOCKS) {
            fail("blocks must hold 1 to ${DocumentLimits.MAX_BLOCKS} entries")
        }
        return DocumentSpec(format, cleanTitle, blocks.mapIndexed { index, element -> parseBlock(index, element) })
    }

    private fun parseBlock(
        index: Int,
        element: JsonElement,
    ): DocBlock {
        val obj = element as? JsonObject ?: fail("blocks[$index] must be an object")
        val type =
            (obj["type"] as? JsonPrimitive)?.contentOrNull
                ?: fail("blocks[$index].type is required")
        return when (type) {
            "heading" -> {
                rejectUnknown(obj, index, setOf("type", "text", "level"))
                DocBlock.Heading(textOf(obj, index), levelOf(obj, index))
            }
            "paragraph" -> {
                rejectUnknown(obj, index, setOf("type", "text"))
                DocBlock.Paragraph(textOf(obj, index))
            }
            "bullet" -> {
                rejectUnknown(obj, index, setOf("type", "text"))
                DocBlock.Bullet(textOf(obj, index))
            }
            "table" -> {
                rejectUnknown(obj, index, setOf("type", "headers", "rows"))
                tableOf(obj, index)
            }
            "page_break" -> {
                rejectUnknown(obj, index, setOf("type"))
                DocBlock.PageBreak
            }
            else ->
                fail(
                    "blocks[$index].type must be one of heading, paragraph, bullet, table, page_break",
                )
        }
    }

    private fun rejectUnknown(
        obj: JsonObject,
        index: Int,
        allowed: Set<String>,
    ) {
        val unknown = obj.keys - allowed
        if (unknown.isNotEmpty()) fail("blocks[$index] has unknown field(s): ${unknown.joinToString()}")
    }

    private fun textOf(
        obj: JsonObject,
        index: Int,
    ): String {
        val raw =
            (obj["text"] as? JsonPrimitive)?.contentOrNull
                ?: fail("blocks[$index].text is required")
        val text = raw.trim()
        if (text.isEmpty()) fail("blocks[$index].text must not be blank")
        if (text.length > DocumentLimits.MAX_TEXT_LENGTH) {
            fail("blocks[$index].text must be at most ${DocumentLimits.MAX_TEXT_LENGTH} characters")
        }
        if (text.any { it.isISOControl() && it != '\n' && it != '\t' }) {
            fail("blocks[$index].text must not contain control characters")
        }
        return text
    }

    private fun levelOf(
        obj: JsonObject,
        index: Int,
    ): Int {
        val element = obj["level"] ?: return DocumentLimits.MIN_HEADING_LEVEL
        val level =
            (element as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
                ?.takeIf { it == floor(it) }?.toInt()
                ?: fail("blocks[$index].level must be an integer")
        if (level !in DocumentLimits.MIN_HEADING_LEVEL..DocumentLimits.MAX_HEADING_LEVEL) {
            fail("blocks[$index].level must be 1, 2 or 3")
        }
        return level
    }

    private fun tableOf(
        obj: JsonObject,
        index: Int,
    ): DocBlock.Table {
        val headersElement =
            obj["headers"] as? JsonArray
                ?: fail(headersMessage(index))
        if (headersElement.isEmpty() || headersElement.size > DocumentLimits.MAX_COLUMNS) fail(headersMessage(index))
        val headers = headersElement.mapIndexed { col, cell -> cellOf(cell, "blocks[$index].headers[$col]") }
        val rowsElement = obj["rows"] ?: fail("blocks[$index].rows is required")
        val rowsArray = rowsElement as? JsonArray ?: fail("blocks[$index].rows must be an array")
        if (rowsArray.isEmpty() || rowsArray.size > DocumentLimits.MAX_ROWS) {
            fail("blocks[$index].rows must hold 1 to ${DocumentLimits.MAX_ROWS} rows")
        }
        val rows =
            rowsArray.mapIndexed { rowIndex, rowElement ->
                val row =
                    rowElement as? JsonArray
                        ?: fail("blocks[$index].rows[$rowIndex] must be an array")
                if (row.size != headers.size) {
                    fail(
                        "blocks[$index].rows[$rowIndex] must have ${headers.size} cells" +
                            " like the headers (was ${row.size})",
                    )
                }
                row.mapIndexed { col, cell -> cellOf(cell, "blocks[$index].rows[$rowIndex][$col]") }
            }
        return DocBlock.Table(headers, rows)
    }

    private fun headersMessage(index: Int): String {
        val max = DocumentLimits.MAX_COLUMNS
        return "blocks[$index].headers must be an array of 1 to $max cells"
    }

    private fun cellOf(
        element: JsonElement,
        where: String,
    ): DocCell {
        val primitive = element as? JsonPrimitive ?: fail("$where must be a string or a number")
        if (primitive.isString) {
            val value = primitive.content
            if (value.length > DocumentLimits.MAX_CELL_LENGTH) {
                fail("$where must be at most ${DocumentLimits.MAX_CELL_LENGTH} characters")
            }
            return DocCell.Text(value)
        }
        val number =
            primitive.doubleOrNull?.takeIf { it.isFinite() }
                ?: fail("$where must be a finite number")
        return DocCell.Number(number)
    }

    private fun fail(message: String): Nothing = throw ToolArgumentException(message)
}

/** Excel-style number text: integral values without a decimal point. */
internal fun formatDocNumber(value: Double): String =
    if (value == floor(value) && abs(value) < MAX_EXACT_INTEGER) {
        value.toLong().toString()
    } else {
        value.toString()
    }

/** Escapes XML text content; other control characters are dropped defensively. */
internal fun xmlEscape(text: String): String =
    buildString {
        for (c in text) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> if (!c.isISOControl()) append(c)
            }
        }
    }

/** Packs named UTF-8 parts into a zip (the Office Open XML container). */
internal fun zipParts(parts: List<Pair<String, String>>): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        for ((name, content) in parts) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(content.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
    }
    return out.toByteArray()
}
