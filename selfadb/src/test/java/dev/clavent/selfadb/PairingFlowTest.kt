package dev.clavent.selfadb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLSocket

/** Client pairing against a fake adbd pairing endpoint over a real TLS 1.3 socket on loopback. */
class PairingFlowTest {
    private val fixedExporter = KeyingMaterialExporter { _, _, length -> ByteArray(length) { 0x5a } }

    private val serverError = AtomicReference<Throwable?>()

    private fun runFakeDevice(
        deviceCode: String,
        onPeerInfo: (ByteArray) -> Unit,
    ): Pair<Int, Thread> {
        serverError.set(null)
        val serverSocket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val port = serverSocket.localPort
        val deviceTls = AdbTls(AdbIdentity.generate("fake-device"), fixedExporter)
        val thread =
            Thread {
                try {
                    serverSocket.use { server ->
                        val plain = server.accept()
                        val ssl = deviceTls.wrap(plain, InetSocketAddress("127.0.0.1", port), client = false)
                        ssl.use { servePairing(it, deviceCode, onPeerInfo) }
                    }
                } catch (failure: Throwable) {
                    // A wrong-code attempt ends here with a closed socket; that is the point of that test.
                    serverError.set(failure)
                }
            }
        thread.isDaemon = true
        thread.start()
        return port to thread
    }

    private fun servePairing(
        ssl: SSLSocket,
        deviceCode: String,
        onPeerInfo: (ByteArray) -> Unit,
    ) {
        val exported = fixedExporter.export(ssl, AdbPairing.EXPORT_LABEL, AdbPairing.EXPORT_LENGTH)
        val auth = PairingAuth.server(deviceCode.toByteArray(Charsets.UTF_8) + exported)
        val input = DataInputStream(ssl.inputStream)
        val output = ssl.outputStream
        AdbPairingPackets.writePacket(output, AdbPairingPackets.TYPE_SPAKE2, auth.message)
        val theirMessage = AdbPairingPackets.readPacket(input, AdbPairingPackets.TYPE_SPAKE2) ?: return
        auth.initCipher(theirMessage)
        val sealed = AdbPairingPackets.readPacket(input, AdbPairingPackets.TYPE_PEER_INFO) ?: return
        val info = auth.decrypt(sealed)
        onPeerInfo(info)
        val reply = ByteArray(AdbPairingPackets.PEER_INFO_SIZE)
        reply[0] = AdbPairingPackets.PEER_DEVICE_GUID
        "device-guid-1".toByteArray(Charsets.UTF_8).copyInto(reply, 1)
        AdbPairingPackets.writePacket(output, AdbPairingPackets.TYPE_PEER_INFO, auth.encrypt(reply))
    }

    @Test fun `pairing exchanges the adb public key and returns the device guid`() {
        var receivedType = -1
        var receivedKey = ""
        val (port, _) =
            runFakeDevice("123456") { info ->
                receivedType = info[0].toInt()
                val end = (1 until info.size).first { info[it] == 0.toByte() }
                receivedKey = info.copyOfRange(1, end).toString(Charsets.UTF_8)
            }
        val clientTls = AdbTls(AdbIdentity.generate("clavent-test"), fixedExporter)
        val peer =
            try {
                AdbPairing(clientTls).pair("127.0.0.1", port, "123456", timeoutMs = 10_000)
            } catch (failure: AdbPairingException) {
                throw AssertionError(
                    "client failed (${failure.reason}); fake device error:\n${serverError.get()?.stackTraceToString()}",
                    failure,
                )
            }
        org.junit.Assert.assertNull("fake device failed: ${serverError.get()}", serverError.get())
        assertEquals(AdbPairingPackets.PEER_DEVICE_GUID.toInt(), peer.type)
        assertEquals("device-guid-1", peer.data)
        assertEquals(0, receivedType)
        assertTrue(receivedKey.contains("clavent-test"))
    }

    @Test fun `a wrong pairing code fails instead of pairing`() {
        val (port, _) = runFakeDevice("123456") { }
        val clientTls = AdbTls(AdbIdentity.generate("clavent-test"), fixedExporter)
        val error =
            assertThrows(AdbPairingException::class.java) {
                AdbPairing(clientTls).pair("127.0.0.1", port, "000000", timeoutMs = 10_000)
            }
        assertEquals(AdbPairingException.Reason.WRONG_CODE, error.reason)
    }

    @Test fun `pairing refuses a non-local target before connecting`() {
        val clientTls = AdbTls(AdbIdentity.generate("clavent-test"), fixedExporter)
        val error =
            assertThrows(AdbPairingException::class.java) {
                AdbPairing(clientTls).pair("10.0.0.42", 37123, "123456", timeoutMs = 1_000)
            }
        assertEquals(AdbPairingException.Reason.NOT_LOCAL, error.reason)
    }
}
