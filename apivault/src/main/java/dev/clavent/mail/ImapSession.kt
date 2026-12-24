package dev.clavent.mail

import java.io.Closeable
import java.io.IOException
import java.net.Socket

/** Why a mailbox could not be read. */
enum class MailTrouble {
    /** No such server, or it is not on the public internet. */
    ADDRESS,
    NETWORK,

    /** The server does not take the name or the password. */
    SIGN_IN,

    /** It answered something this app does not understand. */
    SERVER,
    TOO_BIG,

    /** The mail, the folder or the attachment is not there, or not any more. */
    GONE,
}

class MailException(
    val why: MailTrouble,
    cause: Throwable? = null,
) : IOException(why.name, cause)

internal class Folder(
    val name: String,
    val marks: Set<String>,
)

/**
 * A signed-in connection that can only read: it opens folders with EXAMINE and texts with BODY.PEEK, and there is no
 * command here that marks, moves, deletes or sends anything (ADR-0116).
 */
internal class ImapSession(private val socket: Socket) : Closeable {
    private val reader = ImapReader(socket.getInputStream())
    private val out = socket.getOutputStream()
    private var count = 0

    init {
        if (reader.reply().kind != "OK") throw MailException(MailTrouble.SERVER)
    }

    fun login(
        user: String,
        password: String,
    ) {
        if ((user + password).any { it == '\r' || it == '\n' }) throw MailException(MailTrouble.SIGN_IN)
        ask(MailTrouble.SIGN_IN, "LOGIN ", Said(user), " ", Said(password))
    }

    fun folders(): List<Folder> =
        ask(MailTrouble.SERVER, "LIST \"\" \"*\"").filter { it.kind == "LIST" }.mapNotNull { r ->
            r.items.lastOrNull().text()?.let { name -> Folder(name, r.items.first().group().mapNotNull { it.text()?.lowercase() }.toSet()) }
        }

    /** Opens a folder read-only and gives its UIDVALIDITY: a number of a mail only counts together with it. */
    fun examine(folder: String): Long =
        ask(MailTrouble.GONE, "EXAMINE ", Said(folder)).firstNotNullOfOrNull { VALIDITY.find(it.rest)?.groupValues?.get(1)?.toLongOrNull() } ?: 0

    /** Oldest first. [criteria] are words of this app and [Said] values. */
    fun search(criteria: List<Any>): List<Long> =
        ask(MailTrouble.SERVER, "UID SEARCH ", *criteria.toTypedArray()).filter { it.kind == "SEARCH" }.flatMap { r -> r.items.mapNotNull { it.text()?.toLongOrNull() } }.sorted()

    /** The heads of [uids] with the plan of their parts. */
    fun heads(uids: List<Long>): List<Map<String, Item>> = if (uids.isEmpty()) emptyList() else fetch("UID FETCH ${uids.joinToString(",")} (UID FLAGS INTERNALDATE ENVELOPE BODYSTRUCTURE)")

    /** The first [most] bytes of a part, still encoded. */
    fun part(
        uid: Long,
        number: String,
        most: Long,
    ): ByteArray {
        val body = fetch("UID FETCH $uid (UID BODY.PEEK[$number]<0.$most>)").firstNotNullOfOrNull { m -> m.entries.firstOrNull { it.key.startsWith("BODY[") }?.value }
        return (body as? Item.Text)?.bytes ?: throw MailException(MailTrouble.GONE)
    }

    private fun fetch(command: String): List<Map<String, Item>> =
        ask(MailTrouble.SERVER, command).filter { it.kind == "FETCH" }.map { r ->
            r.items.firstOrNull().group().chunked(2).filter { it.size == 2 }.mapNotNull { (k, v) -> k.text()?.uppercase()?.to(v) }.toMap()
        }

    /** A value that came from outside: quoted, or sent by its length so nothing in it can end the command. */
    class Said(val text: String)

    private fun ask(
        refused: MailTrouble,
        vararg parts: Any,
    ): List<Reply> {
        val tag = "a${++count}"
        val replies = mutableListOf<Reply>()
        send("$tag ")
        for (p in parts) {
            if (p !is Said) {
                send(p.toString())
            } else if (p.text.length < SHORT && p.text.all { it in ' '..'~' && it != '"' && it != '\\' }) {
                send("\"${p.text}\"")
            } else {
                val bytes = p.text.toByteArray()
                send("{${bytes.size}}\r\n")
                out.flush()
                do {
                    val r = reader.reply()
                    if (r.tag == tag) throw MailException(refused)
                    replies += r
                } while (r.tag != "+")
                out.write(bytes)
            }
        }
        send("\r\n")
        out.flush()
        while (true) {
            val r = reader.reply()
            replies += r
            if (r.tag != tag) continue
            if (r.kind != "OK") throw MailException(refused)
            return replies
        }
    }

    private fun send(text: String) = out.write(text.toByteArray())

    override fun close() {
        runCatching {
            send("z LOGOUT\r\n")
            out.flush()
        }
        runCatching { socket.close() }
    }

    private companion object {
        const val SHORT = 200
        val VALIDITY = Regex("UIDVALIDITY (\\d+)", RegexOption.IGNORE_CASE)
    }
}
