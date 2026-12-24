package dev.clavent.mail

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream

/** One value of a server's reply. */
internal sealed interface Item {
    data object Nil : Item

    data class Word(val text: String) : Item

    class Text(val bytes: ByteArray) : Item

    data class Group(val items: List<Item>) : Item
}

/** What it says as text; a header may carry raw UTF-8. */
internal fun Item?.text(): String? =
    when (this) {
        is Item.Word -> text
        is Item.Text -> String(bytes, Charsets.UTF_8)
        else -> null
    }

internal fun Item?.group(): List<Item> = (this as? Item.Group)?.items.orEmpty()

/** A reply line with what belongs to it. [rest] is free text and only there for a status. */
internal class Reply(
    val tag: String,
    val kind: String,
    val rest: String = "",
    val items: List<Item> = emptyList(),
)

/** Reads a server's replies (RFC 9051). The server is not trusted: length, depth and the whole amount are bounded. */
internal class ImapReader(
    input: InputStream,
    private var left: Long = MOST,
) {
    private val input = BufferedInputStream(input)

    fun reply(): Reply {
        val tag = atom()
        if (tag == "+") return Reply(tag, tag, rest())
        skip()
        var kind = atom()
        if (kind.isNotEmpty() && kind.all(Char::isDigit)) {
            skip()
            kind = atom()
        }
        kind = kind.uppercase()
        return if (kind in STATUS) Reply(tag, kind, rest()) else Reply(tag, kind, items = items(0))
    }

    private fun items(depth: Int): List<Item> {
        if (depth > DEPTH) throw MailException(MailTrouble.SERVER)
        val out = mutableListOf<Item>()
        while (true) {
            when (peek()) {
                ' '.code -> next()
                '\r'.code, '\n'.code -> {
                    if (depth > 0) throw MailException(MailTrouble.SERVER)
                    rest()
                    return out
                }
                ')'.code -> {
                    next()
                    if (depth > 0) return out
                }
                '('.code -> {
                    next()
                    out += Item.Group(items(depth + 1))
                }
                '"'.code -> out += Item.Text(quoted())
                '{'.code -> out += Item.Text(literal())
                else -> out += atom().let { if (it.equals("NIL", ignoreCase = true)) Item.Nil else Item.Word(it) }
            }
        }
    }

    /** `BODY[1.2]<0>` is one word, whatever stands between its brackets. */
    private fun atom(): String {
        val out = StringBuilder()
        var inside = false
        while (true) {
            val c = peek()
            if (c == '\r'.code || c == '\n'.code || (!inside && (c == ' '.code || c == '('.code || c == ')'.code))) return out.toString()
            next()
            if (c == '['.code) inside = true
            if (c == ']'.code) inside = false
            if (out.length < LINE) out.append(c.toChar())
        }
    }

    private fun quoted(): ByteArray {
        next()
        val out = ByteArrayOutputStream()
        while (true) {
            var c = next()
            if (c == '"'.code) return out.toByteArray()
            if (c == '\\'.code) c = next()
            out.write(c)
        }
    }

    private fun literal(): ByteArray {
        next()
        val size = StringBuilder()
        while (true) {
            val c = next()
            if (c == '}'.code) break
            size.append(c.toChar())
        }
        rest()
        val n = size.toString().trimEnd('+').toLongOrNull() ?: throw MailException(MailTrouble.SERVER)
        if (n < 0 || n > left) throw MailException(MailTrouble.TOO_BIG)
        left -= n
        val bytes = ByteArray(n.toInt())
        var at = 0
        while (at < bytes.size) {
            val got = input.read(bytes, at, bytes.size - at)
            if (got < 0) throw EOFException()
            at += got
        }
        return bytes
    }

    /** The rest of the line, its end consumed. */
    private fun rest(): String {
        val out = ByteArrayOutputStream()
        while (true) {
            val c = next()
            if (c == '\n'.code) return String(out.toByteArray(), Charsets.UTF_8).trim()
            if (out.size() < LINE) out.write(c)
        }
    }

    private fun skip() {
        while (peek() == ' '.code) next()
    }

    private fun next(): Int {
        if (--left < 0) throw MailException(MailTrouble.TOO_BIG)
        return input.read().also { if (it < 0) throw EOFException() }
    }

    private fun peek(): Int {
        input.mark(1)
        return input.read().also { if (it < 0) throw EOFException() }.also { input.reset() }
    }

    companion object {
        /** All a connection may send; an attachment of [MailReader.FILE] fits with its encoding. */
        const val MOST = 32_000_000L
        private const val DEPTH = 40
        private const val LINE = 8_000
        private val STATUS = setOf("OK", "NO", "BAD", "BYE", "PREAUTH")
    }
}
