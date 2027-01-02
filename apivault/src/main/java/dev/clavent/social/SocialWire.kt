package dev.clavent.social

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URL

/** [SocialHttp] over the JDK's own client: https only, no redirects, short waits, a small answer. */
object SocialWire : SocialHttp {
    private const val WAIT_MS = 15_000
    private const val MOST = 256 * 1024
    private const val BIG = 1024 * 1024

    override fun send(
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
    ): WebReply {
        require(url.startsWith("https://")) { "https only" }
        val link = URL(url).openConnection() as HttpURLConnection
        try {
            link.instanceFollowRedirects = false
            link.useCaches = false
            link.connectTimeout = WAIT_MS
            // A film is looked at by the network before it answers.
            link.readTimeout = if ((body?.size ?: 0) > BIG) 8 * WAIT_MS else WAIT_MS
            link.setRequestProperty("Accept", "application/json")
            link.setRequestProperty("User-Agent", "Clavent-Android")
            headers.forEach(link::setRequestProperty)
            if (body != null) {
                link.requestMethod = "POST"
                link.doOutput = true
                link.setFixedLengthStreamingMode(body.size)
                link.outputStream.use { it.write(body) }
            }
            val status = link.responseCode
            val stream = if (status >= HttpURLConnection.HTTP_BAD_REQUEST) link.errorStream else link.inputStream
            val said = stream?.use { s -> read { s.read(it) } }.orEmpty()
            return WebReply(status, said, link.headerFields.filterKeys { it != null }.mapValues { it.value.joinToString(",") })
        } finally {
            link.disconnect()
        }
    }

    private fun read(next: (ByteArray) -> Int): String {
        val all = ByteArrayOutputStream()
        val room = ByteArray(8 * 1024)
        while (true) {
            val n = next(room)
            if (n < 0) return all.toString("UTF-8")
            all.write(room, 0, n)
            if (all.size() > MOST) throw IOException("social: answer too long")
        }
    }
}

/**
 * The door on the phone itself that LinkedIn answers to. Open for one sign-in, only to this phone, and it takes nothing
 * but the one address; everything else gets a plain no.
 */
class LoopbackDoor(
    private val waitMs: Int = 5 * 60_000,
    private val path: String = "/oauth",
) : AutoCloseable {
    private val door = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
    val redirect = "http://127.0.0.1:${door.localPort}$path"

    /** The address the browser came back with, or null when nobody came in time. [page] is what the browser then shows. */
    fun await(page: String): String? {
        val end = System.nanoTime() + waitMs * 1_000_000L
        while (true) {
            val left = ((end - System.nanoTime()) / 1_000_000).toInt()
            if (left <= 0) return null
            door.soTimeout = left
            val caller =
                try {
                    door.accept()
                } catch (_: SocketTimeoutException) {
                    return null
                } catch (_: IOException) {
                    return null
                }
            caller.use { c ->
                c.soTimeout = CALL_MS
                val asked = runCatching { c.getInputStream().bufferedReader().readLine() }.getOrNull()?.split(' ')?.takeIf { it.size == 3 && it[0] == "GET" }?.get(1)
                val ours = asked != null && asked.startsWith("$path?")
                val body = (if (ours) page else "").toByteArray()
                val head = "HTTP/1.1 ${if (ours) "200 OK" else "404 Not Found"}\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                runCatching {
                    c.getOutputStream().run {
                        write(head.toByteArray() + body)
                        flush()
                    }
                }
                if (ours) return "http://127.0.0.1:${door.localPort}$asked"
            }
        }
    }

    override fun close() = door.close()

    private companion object {
        const val CALL_MS = 5_000
    }
}
