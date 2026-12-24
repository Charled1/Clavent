package dev.clavent.selfadb

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket

class AdbPairingException(
    val reason: Reason,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause) {
    enum class Reason { NOT_LOCAL, CONNECT_FAILED, TLS_FAILED, WRONG_CODE, PROTOCOL }
}

data class AdbPeerInfo(
    val type: Int,
    val data: String,
)

/** adbd's mDNS service types while the pairing dialog / wireless debugging is open. */
object AdbServiceTypes {
    const val PAIRING = "_adb-tls-pairing._tcp"
    const val CONNECT = "_adb-tls-connect._tcp"
}

/**
 * Pairing packets: a 6-byte header (version 1, type, big-endian uint32 length) then the payload.
 * Type 0 carries the SPAKE2 message, type 1 the encrypted 8192-byte PeerInfo block.
 */
object AdbPairingPackets {
    const val VERSION: Byte = 1
    const val TYPE_SPAKE2: Byte = 0
    const val TYPE_PEER_INFO: Byte = 1
    const val PEER_RSA_PUB_KEY: Byte = 0
    const val PEER_DEVICE_GUID: Byte = 1
    const val PEER_INFO_SIZE = 8192
    const val MAX_PAYLOAD = PEER_INFO_SIZE * 2
    private const val HEADER_SIZE = 6
    const val BYTE_MASK = 0xff

    private fun protocolError(message: String): Nothing {
        throw AdbPairingException(AdbPairingException.Reason.PROTOCOL, message)
    }

    fun writePacket(
        out: OutputStream,
        type: Byte,
        payload: ByteArray,
    ) {
        val header = ByteBuffer.allocate(HEADER_SIZE).put(VERSION).put(type).putInt(payload.size).array()
        out.write(header + payload)
        out.flush()
    }

    /** Reads a packet of the expected type; null when the peer closed before the header arrived. */
    fun readPacket(
        input: DataInputStream,
        expectedType: Byte,
    ): ByteArray? {
        val header = ByteArray(HEADER_SIZE)
        val firstByte = input.read()
        if (firstByte < 0) return null
        header[0] = firstByte.toByte()
        try {
            input.readFully(header, 1, HEADER_SIZE - 1)
        } catch (end: EOFException) {
            protocolError("connection closed inside a pairing header: ${end.message}")
        }
        val buffer = ByteBuffer.wrap(header)
        val version = buffer.get()
        val type = buffer.get()
        val length = buffer.getInt()
        if (version != VERSION) protocolError("unsupported pairing version $version")
        if (type != expectedType) protocolError("unexpected pairing packet type $type")
        if (length <= 0 || length > MAX_PAYLOAD) protocolError("bad pairing payload size $length")
        return ByteArray(length).also { input.readFully(it) }
    }
}

/**
 * Wireless-debugging pairing as the client: TLS 1.3 to loopback, export 64 bytes under "adb-label\0",
 * SPAKE2 password = code + exporter, then swap PeerInfo blocks (our adb public key out, device GUID back).
 */
class AdbPairing(private val tls: AdbTls) {
    private fun pairingError(
        reason: AdbPairingException.Reason,
        message: String,
        cause: Throwable? = null,
    ): Nothing = throw AdbPairingException(reason, message, cause)

    private fun cryptoError(
        message: String,
        failure: Throwable,
    ): Nothing = pairingError(AdbPairingException.Reason.PROTOCOL, message, failure)

    private fun tlsError(failure: Throwable): Nothing =
        pairingError(
            AdbPairingException.Reason.TLS_FAILED,
            "TLS keying material export failed",
            failure,
        )

    fun pair(
        host: String,
        port: Int,
        code: String,
        timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    ): AdbPeerInfo {
        val target =
            AdbHosts.loopbackSocketAddress(host, port)
                ?: pairingError(
                    AdbPairingException.Reason.NOT_LOCAL,
                    "refusing to pair with $host: adb pairing is only reachable on this device",
                )
        val socket =
            try {
                tls.connect(target, timeoutMs)
            } catch (failure: SSLException) {
                pairingError(
                    AdbPairingException.Reason.TLS_FAILED,
                    "TLS handshake failed",
                    failure,
                )
            } catch (failure: IllegalArgumentException) {
                pairingError(
                    AdbPairingException.Reason.NOT_LOCAL,
                    "bad adb TLS target: ${failure.message}",
                    failure,
                )
            } catch (failure: IOException) {
                pairingError(
                    AdbPairingException.Reason.CONNECT_FAILED,
                    "cannot connect to $host:$port",
                    failure,
                )
            }
        socket.use { return exchange(it, code) }
    }

    private fun exchange(
        socket: SSLSocket,
        code: String,
    ): AdbPeerInfo {
        val exported =
            try {
                tls.exportKeyingMaterial(socket, EXPORT_LABEL, EXPORT_LENGTH)
            } catch (failure: SSLException) {
                tlsError(failure)
            } catch (failure: IllegalStateException) {
                tlsError(failure)
            } catch (failure: IllegalArgumentException) {
                tlsError(failure)
            }
        val auth =
            try {
                PairingAuth.client(code.toByteArray(Charsets.UTF_8) + exported)
            } catch (failure: GeneralSecurityException) {
                cryptoError("pairing crypto initialisation failed", failure)
            } catch (failure: IllegalArgumentException) {
                cryptoError("pairing crypto initialisation failed", failure)
            } catch (failure: IllegalStateException) {
                cryptoError("pairing crypto initialisation failed", failure)
            } catch (failure: ArithmeticException) {
                cryptoError("pairing crypto initialisation failed", failure)
            }
        val input = DataInputStream(socket.inputStream)
        val output = socket.outputStream
        return try {
            exchangePeerInfo(auth, input, output)
        } catch (failure: AdbPairingException) {
            throw failure
        } catch (failure: IOException) {
            pairingError(
                AdbPairingException.Reason.PROTOCOL,
                "pairing connection lost during key exchange",
                failure,
            )
        } catch (failure: GeneralSecurityException) {
            // Crypto/provider failures reach the caller as AdbPairingException, never raw.
            cryptoError("pairing crypto failed", failure)
        } catch (failure: IllegalArgumentException) {
            cryptoError("pairing crypto failed", failure)
        } catch (failure: IllegalStateException) {
            cryptoError("pairing crypto failed", failure)
        } catch (failure: ArithmeticException) {
            cryptoError("pairing crypto failed", failure)
        }
    }

    private fun exchangePeerInfo(
        auth: PairingAuth,
        input: DataInputStream,
        output: OutputStream,
    ): AdbPeerInfo {
        AdbPairingPackets.writePacket(output, AdbPairingPackets.TYPE_SPAKE2, auth.message)
        val theirMessage =
            AdbPairingPackets.readPacket(input, AdbPairingPackets.TYPE_SPAKE2)
                ?: pairingError(
                    AdbPairingException.Reason.PROTOCOL,
                    "connection closed before key exchange",
                )
        try {
            auth.initCipher(theirMessage)
        } catch (failure: IllegalArgumentException) {
            cryptoError("bad key exchange message: ${failure.message}", failure)
        } catch (failure: IllegalStateException) {
            cryptoError("bad key exchange message: ${failure.message}", failure)
        } catch (failure: ArithmeticException) {
            cryptoError("bad key exchange message: ${failure.message}", failure)
        } catch (failure: GeneralSecurityException) {
            cryptoError("bad key exchange message: ${failure.message}", failure)
        }

        val info = ByteArray(AdbPairingPackets.PEER_INFO_SIZE)
        info[0] = AdbPairingPackets.PEER_RSA_PUB_KEY
        val key = tls.identity.adbPublicKey.toByteArray(Charsets.UTF_8)
        require(key.size < AdbPairingPackets.PEER_INFO_SIZE - 1) { "adb public key too large for PeerInfo" }
        System.arraycopy(key, 0, info, 1, key.size)
        AdbPairingPackets.writePacket(output, AdbPairingPackets.TYPE_PEER_INFO, auth.encrypt(info))
        return readPeerInfo(auth, input)
    }

    private fun readPeerInfo(
        auth: PairingAuth,
        input: DataInputStream,
    ): AdbPeerInfo {
        // With a wrong code the device cannot decrypt our PeerInfo and simply disconnects.
        var readFailure: IOException? = null
        val sealed =
            try {
                AdbPairingPackets.readPacket(input, AdbPairingPackets.TYPE_PEER_INFO)
            } catch (failure: AdbPairingException) {
                throw failure
            } catch (failure: IOException) {
                readFailure = failure
                null
            } ?: pairingError(
                AdbPairingException.Reason.WRONG_CODE,
                "device closed the connection (wrong pairing code?)",
                readFailure,
            )
        val plain =
            try {
                auth.decrypt(sealed)
            } catch (failure: GeneralSecurityException) {
                pairingError(
                    AdbPairingException.Reason.WRONG_CODE,
                    "cannot decrypt device info (wrong pairing code?)",
                    failure,
                )
            }
        if (plain.size != AdbPairingPackets.PEER_INFO_SIZE) {
            pairingError(
                AdbPairingException.Reason.PROTOCOL,
                "peer info has ${plain.size} bytes",
            )
        }
        var end = 1
        while (end < plain.size && plain[end] != 0.toByte()) end++
        val type = plain[0].toInt() and AdbPairingPackets.BYTE_MASK
        return AdbPeerInfo(type, String(plain, 1, end - 1, Charsets.UTF_8))
    }

    companion object {
        const val EXPORT_LABEL = "adb-label\u0000"
        const val EXPORT_LENGTH = 64
        private const val DEFAULT_TIMEOUT_MS = 15_000
    }
}
