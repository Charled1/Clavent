package dev.clavent.mail

import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import java.nio.charset.Charset
import java.util.Base64

/** One readable or savable part of a mail. */
data class Part(
    val number: String,
    val type: String,
    val charset: String,
    val encoding: String,
    /** Encoded, as the server counts it. */
    val size: Long,
    val name: String,
) {
    /** Roughly what it is once decoded. */
    val bytes: Long get() = if (encoding == "base64") size * 3 / 4 else size
}

internal object Mime {
    /** `=?UTF-8?B?…?=` in a header. Neighbours are joined first: a letter may be cut between two of them. */
    fun words(text: String): String {
        val out = StringBuilder()
        var at = 0
        var bytes = ByteArrayOutputStream()
        var charset = ""

        fun flush() {
            if (bytes.size() > 0) out.append(String(bytes.toByteArray(), charset(charset)))
            bytes = ByteArrayOutputStream()
        }
        for (m in WORD.findAll(text)) {
            val between = text.substring(at, m.range.first)
            val (cs, how, body) = m.destructured
            if (between.isNotBlank() || !cs.equals(charset, ignoreCase = true)) flush()
            if (between.isNotBlank() || at == 0) out.append(between)
            charset = cs.substringBefore('*')
            bytes.write(if (how.equals("b", ignoreCase = true)) base64(body.toByteArray()) else quoted(body.replace('_', ' ').toByteArray()))
            at = m.range.last + 1
        }
        flush()
        return out.append(text.substring(at)).toString().replace(Regex("[\\r\\n\\t]+"), " ").trim()
    }

    fun decode(
        bytes: ByteArray,
        encoding: String,
    ): ByteArray =
        when (encoding) {
            "base64" -> base64(bytes)
            "quoted-printable" -> quoted(bytes)
            else -> bytes
        }

    fun charset(name: String): Charset = runCatching { Charset.forName(name.ifBlank { "UTF-8" }) }.getOrDefault(Charsets.UTF_8)

    /** A part that was cut off in the middle ends with what came whole. */
    private fun base64(bytes: ByteArray): ByteArray {
        val clean = ByteArrayOutputStream(bytes.size)
        for (b in bytes) if (b.toInt().toChar().let { it.isLetterOrDigit() || it == '+' || it == '/' }) clean.write(b.toInt())
        val whole = clean.toByteArray()
        return Base64.getDecoder().decode(if (whole.size % 4 == 1) whole.copyOf(whole.size - 1) else whole)
    }

    private fun quoted(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(bytes.size)
        var i = 0
        while (i < bytes.size) {
            val hex = if (bytes[i] == '='.code.toByte() && i + 2 < bytes.size) String(bytes, i + 1, 2, Charsets.ISO_8859_1) else null
            when {
                bytes[i] != '='.code.toByte() -> out.write(bytes[i++].toInt())
                hex == "\r\n" -> i += 3
                bytes.getOrNull(i + 1) == '\n'.code.toByte() -> i += 2
                hex?.toIntOrNull(16) != null -> {
                    out.write(hex.toInt(16))
                    i += 3
                }
                else -> out.write(bytes[i++].toInt())
            }
        }
        return out.toByteArray()
    }

    /** The parts of a BODYSTRUCTURE with the numbers they are fetched by. */
    fun parts(structure: Item?): List<Part> = walk(structure.group(), "")

    private fun walk(
        items: List<Item>,
        at: String,
    ): List<Part> {
        val children = items.takeWhile { it is Item.Group }
        if (children.isNotEmpty()) return children.flatMapIndexed { i, c -> walk(c.group(), if (at.isEmpty()) "${i + 1}" else "$at.${i + 1}") }
        if (items.size < 7) return emptyList()
        val type = "${items[0].text()}/${items[1].text()}".lowercase()
        val params = pairs(items[2])
        val disposition = items.drop(7).map { it.group() }.firstOrNull { it.firstOrNull().text()?.lowercase() in setOf("attachment", "inline") }.orEmpty()
        val given = pairs(disposition.getOrNull(1))
        val attached = disposition.firstOrNull().text().equals("attachment", ignoreCase = true)
        val name = named(given, "filename") ?: named(params, "name") ?: if (attached || !type.startsWith("text/")) type.replace('/', '.') else ""
        return listOf(Part(at.ifEmpty { "1" }, type, params["charset"].orEmpty(), items[5].text().orEmpty().lowercase(), items[6].text()?.toLongOrNull() ?: 0, name))
    }

    private fun pairs(item: Item?): Map<String, String> = item.group().chunked(2).filter { it.size == 2 }.associate { (k, v) -> k.text().orEmpty().lowercase() to v.text().orEmpty() }

    /** Plain, in encoded words, or by RFC 2231 with its charset and maybe in pieces. */
    private fun named(
        params: Map<String, String>,
        key: String,
    ): String? {
        params[key]?.let { return words(it) }
        val pieces = params.filterKeys { it.startsWith("$key*") }.toSortedMap(compareBy { it.removePrefix("$key*").trimEnd('*').toIntOrNull() ?: 0 })
        if (pieces.isEmpty()) return null
        val whole = pieces.values.joinToString("")
        if (whole.count { it == '\'' } < 2) return whole
        val (charset, _, text) = whole.split('\'', limit = 3)
        return runCatching { URLDecoder.decode(text.replace("+", "%2B"), charset(charset).name()) }.getOrDefault(text)
    }

    /** What a page of mail says, its links behind their words. */
    fun plain(html: String): String {
        val shown = html.replace(Regex("(?is)<!--.*?-->|<(head|style|script|title)\\b.*?</\\1\\s*>"), "")
        val linked = shown.replace(Regex("(?is)<a\\b[^>]*?href\\s*=\\s*[\"']?(https?://[^\"'\\s>]+)[^>]*>(.*?)</a\\s*>")) { "${it.groupValues[2]} (${it.groupValues[1]}) " }
        val broken = linked.replace(Regex("\\s+"), " ").replace(Regex("(?i)<br\\s*/?>|</(p|div|tr|li|h\\d|table|ul|ol)\\s*>"), "\n").replace(Regex("(?i)</t[dh]\\s*>"), " ")
        return tidy(entities(broken.replace(Regex("<[^>]*>"), "")))
    }

    fun tidy(text: String): String =
        text.replace(
            "\r",
            "",
        ).replace(Regex("[ \\t\\u00a0\\u200b-\\u200f\\u034f\\ufeff\\u00ad]+"), " ").replace(Regex(" *\\n *"), "\n").replace(Regex("\\n{3,}"), "\n\n").trim()

    private fun entities(text: String): String =
        text.replace(Regex("&(#x?[0-9a-fA-F]{1,6}|[a-zA-Z]{2,8});")) { m ->
            val e = m.groupValues[1]
            val code =
                when {
                    e.startsWith("#x", ignoreCase = true) -> e.drop(2).toIntOrNull(16)
                    e.startsWith("#") -> e.drop(1).toIntOrNull()
                    else -> null
                }
            if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else NAMED[e] ?: m.value
        }

    private val WORD = Regex("=\\?([^?\\s]+)\\?([bBqQ])\\?([^?]*)\\?=")
    private val NAMED =
        mapOf(
            "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "euro" to "€", "copy" to "©",
            "ndash" to "–", "mdash" to "—", "hellip" to "…", "rsquo" to "’", "lsquo" to "‘", "rdquo" to "”", "ldquo" to "“", "middot" to "·", "bull" to "•",
            "ccedil" to "ç", "Ccedil" to "Ç", "ouml" to "ö", "Ouml" to "Ö", "uuml" to "ü", "Uuml" to "Ü", "reg" to "®", "trade" to "™", "deg" to "°", "zwnj" to "",
        )
}
