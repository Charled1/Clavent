package dev.clavent.mail

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** A mail server on the loopback that answers as real ones do and keeps what it was asked. */
internal class FakeImap(
    private val folders: List<String> =
        listOf("""(\HasNoChildren) "/" "INBOX"""", """(\HasNoChildren \Sent) "/" "[Gmail]/G&APY-nderilmi&AV8-"""", """(\All \HasNoChildren) "/" "[Gmail]/T&APw-m Postalar""""),
    private val takes: (user: String, password: String) -> Boolean = { _, p -> p == PASSWORD },
    private val uids: String = "7 9",
    /** The answer to a FETCH, as bytes: heads and parts. */
    private val fetch: (String) -> ByteArray? = { null },
) : Closeable {
    val asked = CopyOnWriteArrayList<String>()
    private val listening = ServerSocket(0, 5, InetAddress.getLoopbackAddress())

    private val door =
        thread(isDaemon = true) {
            runCatching { while (true) listening.accept().let { s -> thread(isDaemon = true) { runCatching { s.use(::serve) } } } }
        }

    fun open(): Socket = Socket(listening.inetAddress, listening.localPort)

    private fun serve(s: Socket) {
        val input = s.getInputStream()
        val out = s.getOutputStream()

        fun say(text: String) = out.write((text + "\r\n").toByteArray())
        say("* OK ready")
        while (true) {
            var line = input.line() ?: return
            while (true) {
                val size = Regex("\\{(\\d+)}$").find(line)?.groupValues?.get(1)?.toInt() ?: break
                say("+ go on")
                line = line.substringBeforeLast('{') + "\"" + String(ByteArray(size) { input.read().toByte() }) + "\"" + input.line()
            }
            val (tag, command) = line.split(' ', limit = 2)
            asked += command
            when {
                command.startsWith("LOGIN") -> {
                    val (user, password) = Regex("\"([^\"]*)\"").findAll(command).map { it.groupValues[1] }.toList()
                    say(if (takes(user, password)) "$tag OK in" else "$tag NO [AUTHENTICATIONFAILED] no")
                }
                command.startsWith("LIST") -> {
                    folders.forEach { say("* LIST $it") }
                    say("$tag OK listed")
                }
                command.startsWith("EXAMINE") -> {
                    say("* 9 EXISTS")
                    say("* FLAGS (\\Seen \\Answered)")
                    say("* OK [UIDVALIDITY 77] ids")
                    say("$tag OK [READ-ONLY] open")
                }
                command.startsWith("UID SEARCH") -> {
                    say(if (uids.isEmpty()) "* SEARCH" else "* SEARCH $uids")
                    say("$tag OK found")
                }
                command.startsWith("UID FETCH") -> {
                    fetch(command)?.let(out::write)
                    say("$tag OK there")
                }
                else -> {
                    say("* BYE")
                    say("$tag OK bye")
                }
            }
        }
    }

    private fun InputStream.line(): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val c = read()
            if (c < 0) return null
            if (c == '\n'.code) return out.toString(Charsets.UTF_8).trimEnd('\r')
            out.write(c)
        }
    }

    /** Linux lets one more caller in while accept() is still waking up, so the door is shut only when its thread is gone. */
    override fun close() {
        listening.close()
        door.join(5_000)
    }

    companion object {
        const val PASSWORD = "abcdefghijklmnop"

        fun head(
            uid: Int,
            subject: String,
            structure: String,
            flags: String = "",
            from: String = """"=?UTF-8?B?xZ5lbWE=?=" NIL "sema" "example.org"""",
        ): String =
            "* $uid FETCH (UID $uid FLAGS ($flags) INTERNALDATE \"23-Dec-2026 09:10:11 +0300\" " +
                "ENVELOPE (\"Wed, 23 Dec 2026\" $subject (($from)) NIL NIL ((NIL NIL \"ben\" \"example.com\")) NIL NIL NIL \"<x@y>\") BODYSTRUCTURE $structure)\r\n"

        fun part(
            uid: Int,
            number: String,
            text: String,
        ): ByteArray = "* $uid FETCH (UID $uid BODY[$number]<0> {${text.toByteArray().size}}\r\n$text)\r\n".toByteArray()

        const val PLAIN = """("text" "plain" ("charset" "utf-8") NIL NIL "7bit" 90 3 NIL NIL NIL NIL)"""
    }
}
