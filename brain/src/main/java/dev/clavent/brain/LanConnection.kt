package dev.clavent.brain

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL

/**
 * A model on the user's own network, as Ollama or LM Studio serve it: plain HTTP. Android lets an app open plain HTTP only
 * by name and never by address range, and allowing it for every host would be wrong, so this speaks it itself and only to
 * the home network ([fits]). A public address without TLS stays closed.
 */
internal class LanConnection(url: URL) : HttpURLConnection(url) {
    private val line = Socket()
    private val body = ByteArrayOutputStream()
    private val asked = linkedMapOf<String, String>()
    private val told = mutableMapOf<String, String>()
    private var answer: InputStream? = null

    override fun setRequestProperty(
        key: String,
        value: String,
    ) {
        require(key.none { it in BREAKS } && value.none { it in BREAKS }) { "a header cannot hold a line break" }
        asked[key] = value
    }

    override fun connect() {
        if (connected) return
        line.connect(InetSocketAddress(url.host.trim('[', ']'), if (url.port > 0) url.port else url.defaultPort), connectTimeout)
        line.soTimeout = readTimeout
        connected = true
    }

    override fun getOutputStream(): OutputStream = body

    override fun getResponseCode(): Int {
        if (answer != null) return responseCode
        connect()
        val path = url.file.ifEmpty { "/" }
        val head = StringBuilder("$requestMethod $path HTTP/1.1\r\nHost: ${url.authority}\r\nConnection: close\r\nContent-Length: ${body.size()}\r\n")
        asked.forEach { (k, v) -> head.append("$k: $v\r\n") }
        line.getOutputStream().run {
            write(head.append("\r\n").toString().toByteArray())
            write(body.toByteArray())
            flush()
        }
        val from = line.getInputStream().buffered()
        responseCode = from.line().split(' ').getOrNull(1)?.toIntOrNull() ?: throw IOException("not an HTTP answer")
        while (true) {
            val l = from.line()
            if (l.isEmpty()) break
            told[l.substringBefore(':').trim().lowercase()] = l.substringAfter(':', "").trim()
        }
        val size = told["content-length"]?.toLongOrNull()
        answer =
            when {
                told["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true -> Chunks(from)
                size != null -> Measured(from, size)
                else -> from
            }
        return responseCode
    }

    override fun getInputStream(): InputStream = if (getResponseCode() < HTTP_BAD_REQUEST) answer!! else throw IOException("HTTP $responseCode")

    override fun getErrorStream(): InputStream? = if (responseCode >= HTTP_BAD_REQUEST) answer else ByteArrayInputStream(ByteArray(0))

    override fun getHeaderField(name: String): String? = told[name.lowercase()]

    override fun disconnect() = line.close()

    override fun usingProxy() = false

    /** Gives out no byte past the answer's own length. */
    private class Measured(private val from: InputStream, private var left: Long) : InputStream() {
        override fun read(): Int = if (left <= 0) -1 else from.read().also { if (it < 0) throw EOFException("the answer was cut") else left-- }

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int {
            if (left <= 0) return -1
            val n = from.read(b, off, minOf(len.toLong(), left).toInt())
            if (n < 0) throw EOFException("the answer was cut")
            left -= n
            return n
        }
    }

    private class Chunks(private val from: InputStream) : InputStream() {
        private var left = 0L
        private var over = false

        private fun next(): Boolean {
            if (over) return false
            if (left > 0) return true
            var l = from.line()
            if (l.isEmpty()) l = from.line()
            left = l.substringBefore(';').trim().toLongOrNull(HEX)?.takeIf { it >= 0 } ?: throw IOException("a broken answer")
            over = left == 0L
            return !over
        }

        override fun read(): Int = if (!next()) -1 else from.read().also { if (it < 0) throw EOFException("the answer was cut") else left-- }

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int {
            if (!next()) return -1
            val n = from.read(b, off, minOf(len.toLong(), left).toInt())
            if (n < 0) throw EOFException("the answer was cut")
            left -= n
            return n
        }
    }

    companion object {
        private const val BREAKS = "\r\n"
        private const val HEX = 16
        private const val LONGEST_LINE = 16 * 1024

        /** Plain HTTP to an address of the home network. The phone itself is Android's own business. */
        fun fits(url: URL): Boolean {
            if (url.protocol != "http") return false
            val host = url.host.lowercase().trim('[', ']')
            if (host.endsWith(".local")) return true
            val p = host.split('.').map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return false }
            return p.size == 4 && (p[0] == 10 || (p[0] == 192 && p[1] == 168) || (p[0] == 172 && p[1] in 16..31))
        }

        private fun InputStream.line(): String {
            val all = ByteArrayOutputStream()
            while (true) {
                val c = read()
                if (c < 0) throw EOFException("the answer was cut")
                if (c == '\n'.code) return all.toString("UTF-8").trimEnd('\r')
                all.write(c)
                if (all.size() > LONGEST_LINE) throw IOException("a broken answer")
            }
        }
    }
}
