package dev.clavent.engine.web

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.Executor
import kotlin.concurrent.thread

/** A made-up web service for tests: the JDK's own is not on Android's test path. One thread and one connection for each request. */
internal class HttpServer private constructor(private val door: ServerSocket) {
    var executor: Executor? = null
    private var answer: (Exchange) -> Unit = {}
    val address: InetSocketAddress get() = door.localSocketAddress as InetSocketAddress

    class Exchange(
        private val line: Socket,
        val requestURI: URI,
        val requestHeaders: Map<String, List<String>>,
        body: ByteArray,
    ) {
        val requestBody: InputStream = ByteArrayInputStream(body)
        val responseBody: OutputStream get() = line.getOutputStream()
        val responseHeaders = Headers()

        class Headers {
            val all = mutableListOf<Pair<String, String>>()

            fun add(
                name: String,
                value: String,
            ) {
                all += name to value
            }
        }

        fun sendResponseHeaders(
            status: Int,
            length: Long,
        ) {
            val size =
                if (length > 0) {
                    "Content-Length: $length\r\n"
                } else if (length < 0) {
                    "Content-Length: 0\r\n"
                } else {
                    ""
                }
            line.getOutputStream().write("HTTP/1.1 $status X\r\n${responseHeaders.all.joinToString("") { "${it.first}: ${it.second}\r\n" }}${size}Connection: close\r\n\r\n".toByteArray())
        }

        fun close() = line.close()
    }

    fun createContext(
        @Suppress("UNUSED_PARAMETER") path: String,
        answer: (Exchange) -> Unit,
    ) {
        this.answer = answer
    }

    fun start() {
        thread(isDaemon = true) {
            while (!door.isClosed) {
                val line = runCatching { door.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { line.use(::serve) } }
            }
        }
    }

    private fun serve(line: Socket) {
        val from = line.getInputStream().buffered()
        val first = from.words().split(' ')
        val headers = generateSequence { from.words().ifEmpty { null } }.map { it.substringBefore(':').trim() to it.substringAfter(':').trim() }.toList()
        val length = headers.firstOrNull { it.first.equals("Content-Length", ignoreCase = true) }?.second?.toInt() ?: 0
        val named = java.util.TreeMap<String, List<String>>(String.CASE_INSENSITIVE_ORDER)
        headers.forEach { (k, v) -> named[k] = named[k].orEmpty() + v }
        answer(Exchange(line, URI(first[1]), named, ByteArray(length).also { java.io.DataInputStream(from).readFully(it) }))
    }

    private fun InputStream.words(): String {
        val out = java.io.ByteArrayOutputStream()
        while (true) {
            val c = read()
            if (c < 0 || c == '\n'.code) break
            if (c != '\r'.code) out.write(c)
        }
        return out.toString()
    }

    fun stop(
        @Suppress("UNUSED_PARAMETER") delay: Int,
    ) = door.close()

    companion object {
        fun create(
            at: InetSocketAddress,
            backlog: Int,
        ) = HttpServer(ServerSocket(at.port, backlog, at.address))
    }
}
