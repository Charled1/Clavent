package dev.clavent.selfadb

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLException
import kotlin.concurrent.thread

class AdbConnectionException(
    val reason: Reason,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause) {
    enum class Reason { NOT_LOCAL, CONNECT_FAILED, TLS_FAILED, UNAUTHORIZED, PROTOCOL }
}

/**
 * One adb connection to adbd on loopback. Handshake: CNXN, then STLS -> reply STLS -> TLS 1.3 with the
 * paired certificate -> CNXN banner over TLS. Streams are multiplexed over it: OPEN -> OKAY, WRTE data
 * acknowledged with OKAY, CLSE ends a stream. A plain CNXN reply (no STLS) is also accepted, which is
 * the shape the fake-device tests speak.
 */
class AdbConnection private constructor(
    private val wire: Wire,
    private val peer: Peer,
    private val timeoutMs: Int,
) : Closeable {
    /** The live socket streams after the handshake. */
    private class Wire(
        val socket: Socket,
        val input: DataInputStream,
        val output: OutputStream,
    )

    /** What the device announced in its CNXN banner. */
    private class Peer(
        val banner: String,
        val version: Int,
        val maxData: Int,
    )

    private val streams = ConcurrentHashMap<Int, AdbStream>()
    private val nextId = AtomicInteger(FIRST_STREAM_ID)

    @Volatile private var closed = false

    /** Why the reader thread ended, when it ended on an I/O error rather than a clean close. */
    @Volatile var readerFailure: IOException? = null
        private set

    init {
        thread(isDaemon = true, name = READER_NAME) { readLoop() }
    }

    val isClosed: Boolean get() = closed

    val banner: String get() = peer.banner

    val peerMaxData: Int get() = peer.maxData

    /** Opens a stream to [destination] (for example "shell:echo hi") and waits for the device OKAY. */
    @Throws(IOException::class)
    fun openStream(destination: String): AdbStream {
        // Defense in depth (the Hardline NUL fix lives on master): an embedded NUL would truncate the
        // destination at adbd's C string boundary, so a command the policy saw could run differently.
        if ('\u0000' in destination) openError("adb stream destination contains NUL")
        if (closed) openError("adb connection closed")
        val stream = AdbStream(nextId.getAndIncrement())
        streams[stream.localId] = stream
        val payload = (destination + "\u0000").toByteArray(Charsets.UTF_8)
        send(AdbMessage(AdbMessage.OPEN, stream.localId, 0, payload))
        val accepted = awaitOpen(stream, destination)
        if (!accepted) {
            streams.remove(stream.localId)
            openError("device refused '$destination'")
        }
        return stream
    }

    private fun awaitOpen(
        stream: AdbStream,
        destination: String,
    ): Boolean =
        try {
            stream.opened.get(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
        } catch (failure: InterruptedException) {
            Thread.currentThread().interrupt()
            streams.remove(stream.localId)
            openError("open '$destination' interrupted", failure)
        } catch (failure: ExecutionException) {
            streams.remove(stream.localId)
            openError("open '$destination' failed", failure)
        } catch (failure: TimeoutException) {
            streams.remove(stream.localId)
            openError("open '$destination' timed out", failure)
        }

    private fun openError(
        message: String,
        cause: Throwable? = null,
    ): Nothing = throw IOException(message, cause)

    override fun close() {
        closed = true
        runCatching { wire.socket.close() }
        streams.values.forEach { it.remoteClosed() }
        streams.clear()
    }

    private fun send(message: AdbMessage) {
        val bytes = message.encode()
        synchronized(wire.output) {
            wire.output.write(bytes)
            wire.output.flush()
        }
    }

    private fun readLoop() {
        try {
            while (!closed) {
                val verify = peer.version < AdbMessage.VERSION_SKIP_CHECKSUM
                val message = AdbMessage.read(wire.input, AdbMessage.MAX_PAYLOAD, verify) ?: break
                route(message)
            }
        } catch (failure: IOException) {
            // The socket is gone: closing below wakes every stream reader with EOF.
            readerFailure = failure
        } finally {
            close()
        }
    }

    private fun route(message: AdbMessage) {
        val stream = streams[message.arg1] ?: return
        when (message.command) {
            AdbMessage.OKAY -> onOkay(stream, message)
            AdbMessage.WRTE -> {
                stream.incoming.put(message.data)
                send(AdbMessage(AdbMessage.OKAY, stream.localId, stream.remoteId))
            }
            AdbMessage.CLSE -> {
                streams.remove(stream.localId)
                stream.opened.complete(false)
                stream.remoteClosed()
            }
            else -> Unit
        }
    }

    private fun onOkay(
        stream: AdbStream,
        message: AdbMessage,
    ) {
        if (stream.remoteId == 0) {
            stream.remoteId = message.arg0
            stream.opened.complete(true)
        } else {
            stream.acks.release()
        }
    }

    /** One multiplexed stream; [readAll] blocks until the peer closes it, the deadline passes, or output stops. */
    inner class AdbStream internal constructor(
        val localId: Int,
    ) : Closeable {
        @Volatile internal var remoteId = 0
        internal val opened = CompletableFuture<Boolean>()
        internal val acks = Semaphore(0)
        internal val incoming = LinkedBlockingQueue<ByteArray>(INCOMING_QUEUE_CAPACITY)
        private val eofEnqueued = AtomicBoolean(false)

        @Volatile private var remoteGone = false

        @Volatile private var localClosed = false

        /** True when [readAll] stopped because the deadline passed rather than the peer closing. */
        @Volatile var timedOut = false
            private set

        /**
         * Reads until the peer closes the stream or the deadline passes. At most [maxBytes] are kept;
         * anything beyond that is drained and dropped so a flooding device cannot grow memory without bound.
         */
        fun readAll(
            timeoutMs: Long,
            maxBytes: Int = Int.MAX_VALUE,
        ): ByteArray {
            val out = ByteArrayOutputStream()
            val deadlineNanos = System.nanoTime() + timeoutMs * NANOS_PER_MS
            var finished = false
            while (!finished) {
                val remainingMs = (deadlineNanos - System.nanoTime()) / NANOS_PER_MS
                if (remainingMs <= 0) {
                    timedOut = true
                    finished = true
                } else {
                    finished = pollChunk(out, remainingMs, maxBytes)
                }
            }
            return out.toByteArray()
        }

        /**
         * Returns true when reading is done (peer EOF or interrupt); on timeout returns false with
         * [timedOut] set by the caller loop.
         */
        private fun pollChunk(
            out: ByteArrayOutputStream,
            remainingMs: Long,
            maxBytes: Int,
        ): Boolean {
            var done = false
            try {
                val chunk = incoming.poll(remainingMs, TimeUnit.MILLISECONDS)
                when {
                    chunk == null -> {
                        timedOut = true
                        done = true
                    }
                    chunk === EOF -> done = true
                    else -> appendBounded(out, chunk, maxBytes)
                }
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                timedOut = true
                done = true
                throw interrupted
            }
            return done
        }

        private fun appendBounded(
            out: ByteArrayOutputStream,
            chunk: ByteArray,
            maxBytes: Int,
        ) {
            val room = maxBytes - out.size()
            if (room > 0) out.write(chunk, 0, minOf(room, chunk.size))
        }

        internal fun remoteClosed() {
            remoteGone = true
            opened.complete(false)
            // Exactly one EOF marker, however many paths (peer CLSE, local close, connection close) end it.
            if (eofEnqueued.compareAndSet(false, true)) enqueueEof()
        }

        private fun enqueueEof() {
            // The queue is bounded, so a plain put could block forever on a full queue whose consumer is
            // gone. Drop the oldest chunks until EOF fits; EOF stays after every chunk that remains.
            while (!incoming.offer(EOF)) {
                incoming.poll()
            }
        }

        override fun close() {
            if (localClosed) return
            localClosed = true
            if (!remoteGone && !closed) runCatching { send(AdbMessage(AdbMessage.CLSE, localId, remoteId)) }
            streams.remove(localId)
            remoteClosed()
        }
    }

    companion object {
        /** Per-stream queue bound: the reader thread blocks (backpressure) rather than growing memory. */
        internal const val INCOMING_QUEUE_CAPACITY = 32

        private const val FIRST_STREAM_ID = 1
        private const val READER_NAME = "selfadb-reader"
        private const val NANOS_PER_MS = 1_000_000L
        private const val DEFAULT_PEER_MAX_DATA = 4096
        private val EOF = ByteArray(0)
        private val HOST_BANNER = "host::\u0000".toByteArray(Charsets.US_ASCII)

        private fun connectionError(
            reason: AdbConnectionException.Reason,
            message: String,
            cause: Throwable? = null,
        ): Nothing = throw AdbConnectionException(reason, message, cause)

        /** Connects to this device's adbd at [host]:[port]; only loopback literals pass the guard in ADR-0063. */
        @Throws(IOException::class)
        fun open(
            host: String,
            port: Int,
            tls: AdbTls,
            timeoutMs: Int = DEFAULT_TIMEOUT_MS,
        ): AdbConnection {
            val target =
                AdbHosts.loopbackSocketAddress(host, port)
                    ?: connectionError(
                        AdbConnectionException.Reason.NOT_LOCAL,
                        "refusing to connect to $host: adb is only reachable on this device",
                    )
            val plain = Socket()
            try {
                plain.tcpNoDelay = true
                plain.connect(target, timeoutMs)
                plain.soTimeout = timeoutMs
            } catch (failure: IOException) {
                plain.close()
                connectionError(
                    AdbConnectionException.Reason.CONNECT_FAILED,
                    "cannot connect to $host:$port",
                    failure,
                )
            }
            try {
                return handshake(plain, target, tls, timeoutMs)
            } catch (failure: IOException) {
                runCatching { plain.close() }
                throw failure
            }
        }

        private const val DEFAULT_TIMEOUT_MS = 10_000

        private fun handshake(
            plain: Socket,
            target: InetSocketAddress,
            tls: AdbTls,
            timeoutMs: Int,
        ): AdbConnection {
            val input = DataInputStream(plain.getInputStream())
            val output = plain.getOutputStream()
            output.write(AdbMessage(AdbMessage.CNXN, AdbMessage.VERSION, AdbMessage.MAX_PAYLOAD, HOST_BANNER).encode())
            output.flush()
            val first =
                AdbMessage.read(input)
                    ?: connectionError(
                        AdbConnectionException.Reason.PROTOCOL,
                        "device closed the connection",
                    )
            return when (first.command) {
                AdbMessage.CNXN -> finish(plain, input, output, first, timeoutMs)
                AdbMessage.STLS -> overTls(plain, target, tls, output, timeoutMs)
                else ->
                    connectionError(
                        AdbConnectionException.Reason.PROTOCOL,
                        "unexpected $first",
                    )
            }
        }

        private fun overTls(
            plain: Socket,
            target: InetSocketAddress,
            tls: AdbTls,
            output: OutputStream,
            timeoutMs: Int,
        ): AdbConnection {
            output.write(AdbMessage(AdbMessage.STLS, AdbMessage.STLS_VERSION, 0).encode())
            output.flush()
            val ssl =
                try {
                    tls.wrap(plain, target, client = true)
                } catch (failure: IOException) {
                    connectionError(
                        AdbConnectionException.Reason.TLS_FAILED,
                        "TLS handshake failed",
                        failure,
                    )
                }
            val input = DataInputStream(ssl.inputStream)
            // In TLS 1.3 a rejected client certificate surfaces on the first read after the handshake.
            val cnxn = readCnxnAfterTls(input)
            if (cnxn.command != AdbMessage.CNXN) {
                connectionError(
                    AdbConnectionException.Reason.PROTOCOL,
                    "expected CNXN, got $cnxn",
                )
            }
            return finish(ssl, input, ssl.outputStream, cnxn, timeoutMs)
        }

        private fun readCnxnAfterTls(input: DataInputStream): AdbMessage {
            val cnxn =
                try {
                    AdbMessage.read(input)
                } catch (failure: SSLException) {
                    connectionError(
                        AdbConnectionException.Reason.UNAUTHORIZED,
                        "TLS rejected our certificate (key not paired?)",
                        failure,
                    )
                } catch (failure: SocketTimeoutException) {
                    connectionError(
                        AdbConnectionException.Reason.PROTOCOL,
                        "no CNXN from device",
                        failure,
                    )
                } catch (failure: IOException) {
                    connectionError(
                        AdbConnectionException.Reason.UNAUTHORIZED,
                        "device closed the connection after TLS (key not paired?)",
                        failure,
                    )
                }
            return cnxn
                ?: connectionError(
                    AdbConnectionException.Reason.UNAUTHORIZED,
                    "device closed the connection after TLS (key not paired?)",
                )
        }

        private fun finish(
            socket: Socket,
            input: DataInputStream,
            output: OutputStream,
            cnxn: AdbMessage,
            timeoutMs: Int,
        ): AdbConnection {
            socket.soTimeout = 0
            val banner = cnxn.data.toString(Charsets.UTF_8).trimEnd('\u0000')
            val maxData = if (cnxn.arg1 in 1..AdbMessage.MAX_PAYLOAD) cnxn.arg1 else DEFAULT_PEER_MAX_DATA
            val wire = Wire(socket, input, output)
            val peer = Peer(banner, cnxn.arg0, maxData)
            return AdbConnection(wire, peer, timeoutMs)
        }
    }
}
