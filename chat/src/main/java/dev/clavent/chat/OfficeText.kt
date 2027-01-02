package dev.clavent.chat

import java.io.File
import java.util.zip.ZipFile

/** The words of a Word, Excel, PowerPoint or OpenDocument file. These are zips of XML; no entity is ever looked up. */
object OfficeText {
    /** Null when there is nothing to read: a damaged or locked file. */
    fun read(file: File): String? =
        runCatching {
            ZipFile(file).use { zip ->
                when {
                    zip.getEntry("word/document.xml") != null -> words(zip.xml("word/document.xml"), "w:p", "w:tab")
                    zip.getEntry("xl/workbook.xml") != null -> sheets(zip)
                    zip.getEntry("ppt/presentation.xml") != null ->
                        zip.numbered("ppt/slides/slide").joinToString("\n\n") { (n, name) -> "Slide $n:\n" + words(zip.xml(name), "a:p", "a:tab") }
                    zip.getEntry("content.xml") != null -> words(zip.xml("content.xml"), "text:p", "text:tab", all = true)
                    else -> null
                }
            }
        }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }

    /** The names in a zip, with sizes. */
    fun listing(file: File): String? =
        runCatching {
            ZipFile(file).use { zip ->
                val all = zip.entries().asSequence().filter { !it.isDirectory }.toList()
                all.take(NAMES).joinToString("\n") { "${it.name} (${it.size} bytes)" } + if (all.size > NAMES) "\n… ${all.size - NAMES} more" else ""
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun ZipFile.xml(name: String): String {
        val entry = getEntry(name) ?: return ""
        // Read by what really comes out, never by the size the file claims for itself.
        return getInputStream(entry).use { String(it.readNBytesUpTo(MOST), Charsets.UTF_8) }
    }

    private fun ZipFile.numbered(start: String): List<Pair<Int, String>> =
        entries().asSequence().map { it.name }.mapNotNull { n ->
            n.removePrefix(start).takeIf { n.startsWith(start) }?.removeSuffix(".xml")?.toIntOrNull()?.let { it to n }
        }.sortedBy { it.first }.toList()

    private val TOKEN = Regex("""<(/?)([\w:.-]+)([^>]*?)(/?)>|([^<]+)""")

    /** Text runs of a document; [paragraph] ends a line. [all]: words stand in any element, not only in `t`. */
    private fun words(
        xml: String,
        paragraph: String,
        tab: String,
        all: Boolean = false,
    ): String {
        val out = StringBuilder()
        var inside = all
        TOKEN.findAll(xml).map(::Piece).forEach { t ->
            when {
                t.text.isNotEmpty() -> if (inside && !(all && t.text.isBlank())) out.append(plain(t.text))
                !all && t.tag.endsWith(":t") -> inside = t.close.isEmpty() && t.alone.isEmpty()
                t.tag == tab -> out.append('\t')
                t.tag.endsWith(":br") || t.tag == "text:line-break" -> out.append('\n')
                t.tag == "table:table-cell" && t.close.isNotEmpty() -> out.append('\t')
                t.close.isNotEmpty() && (t.tag == paragraph || t.tag == "text:h") -> out.append('\n')
            }
        }
        return out.toString()
    }

    private fun sheets(zip: ZipFile): String {
        val shared = mutableListOf<String>()
        val one = StringBuilder()
        var inside = false
        TOKEN.findAll(zip.xml("xl/sharedStrings.xml")).map(::Piece).forEach { t ->
            when {
                t.text.isNotEmpty() -> if (inside) one.append(plain(t.text))
                t.tag == "t" -> inside = t.close.isEmpty() && t.alone.isEmpty()
                t.tag == "si" && t.close.isNotEmpty() -> {
                    shared += one.toString()
                    one.clear()
                }
            }
        }
        val names = Regex("""<sheet [^>]*?name="([^"]*)"""").findAll(zip.xml("xl/workbook.xml")).map { plain(it.groupValues[1]) }.toList()
        return zip.numbered("xl/worksheets/sheet").mapIndexed { i, (n, name) ->
            "Sheet ${names.getOrNull(i) ?: n}:\n" + rows(zip.xml(name), shared)
        }.joinToString("\n\n")
    }

    /** One line per row, each value with its cell, so that empty cells between them cannot shift a column. */
    private fun rows(
        xml: String,
        shared: List<String>,
    ): String {
        val out = StringBuilder()
        var cell = ""
        var type = ""
        var inside = false
        val value = StringBuilder()
        TOKEN.findAll(xml).map(::Piece).forEach { t ->
            when {
                t.text.isNotEmpty() -> if (inside) value.append(plain(t.text))
                t.tag == "c" && t.close.isEmpty() -> {
                    cell = attribute(t.rest, "r")
                    type = attribute(t.rest, "t")
                    value.clear()
                }
                t.tag == "v" || t.tag == "t" -> inside = t.close.isEmpty() && t.alone.isEmpty()
                t.tag == "c" -> {
                    val shown = if (type == "s") shared.getOrNull(value.toString().trim().toIntOrNull() ?: -1).orEmpty() else value.toString()
                    if (shown.isNotEmpty()) out.append(cell).append('=').append(shown).append('\t')
                }
                t.tag == "row" && t.close.isNotEmpty() && out.isNotEmpty() && out.last() != '\n' -> out.append('\n')
            }
        }
        return out.toString()
    }

    private fun attribute(
        rest: String,
        name: String,
    ) = Regex("""(?:^|\s)$name="([^"]*)"""").find(rest)?.groupValues?.get(1).orEmpty()

    private val ENTITY = Regex("&(#x?[0-9a-fA-F]+|amp|lt|gt|quot|apos);")

    private fun plain(text: String) =
        ENTITY.replace(text) { m ->
            when (val e = m.groupValues[1]) {
                "amp" -> "&"
                "lt" -> "<"
                "gt" -> ">"
                "quot" -> "\""
                "apos" -> "'"
                else -> (if (e[1] == 'x') e.drop(2).toIntOrNull(HEX) else e.drop(1).toIntOrNull())?.takeIf(Character::isValidCodePoint)?.let { String(Character.toChars(it)) } ?: m.value
            }
        }

    private const val MOST = 20 * 1024 * 1024
    private const val NAMES = 200
    private const val HEX = 16
}

/** One tag of the file, or the words up to the next one. */
private class Piece(
    found: MatchResult,
) {
    val close = found.groupValues[1]
    val tag = found.groupValues[2]
    val rest = found.groupValues[3]
    val alone = found.groupValues[4]
    val text = found.groupValues[5]
}
