package dev.clavent.selfadb

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

/** A fake adbd over plain loopback (CNXN branch): OPEN -> OKAY -> WRTE (with exit marker) -> CLSE. */
class AdbConnectionTest {
    private fun fakeAdbd(
        mode: Mode,
        seenDestination: (String) -> Unit = {},
    ): Int {
        val serverSocket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val thread =
            Thread {
                try {
                    serverSocket.use { server ->
                        val socket = server.accept()
                        socket.use { serve(it, mode, seenDestination) }
                    }
                } catch (ignored: Exception) {
                    // The timeout test closes its side first; nothing to assert on this thread.
                }
            }
        thread.isDaemon = true
        thread.start()
        return serverSocket.localPort
    }

    private enum class Mode { ANSWERS, STALLS, BIG_OUTPUT }

    private fun serve(
        socket: Socket,
        mode: Mode,
        seenDestination: (String) -> Unit,
    ) {
        val input = DataInputStream(socket.getInputStream())
        val output = socket.getOutputStream()
        val cnxn = checkNotNull(AdbMessage.read(input)) { "expected CNXN, got EOF" }
        check(cnxn.command == AdbMessage.CNXN) { "expected CNXN" }
        val banner =
            AdbMessage(
                AdbMessage.CNXN,
                AdbMessage.VERSION,
                4096,
                "device::fake\u0000".toByteArray(Charsets.UTF_8),
            )
        output.write(banner.encode())
        output.flush()
        val open = checkNotNull(AdbMessage.read(input)) { "expected OPEN, got EOF" }
        check(open.command == AdbMessage.OPEN) { "expected OPEN but was ${AdbMessage.commandName(open.command)}" }
        seenDestination(open.data.toString(Charsets.UTF_8).trimEnd('\u0000'))
        if (mode == Mode.STALLS) {
            Thread.sleep(30_000)
        } else {
            val payload =
                if (mode == Mode.BIG_OUTPUT) {
                    "x".repeat(66_000) + "\n${AdbWirelessShell.EXIT_MARKER}0\n"
                } else {
                    "hello\n${AdbWirelessShell.EXIT_MARKER}0\n"
                }
            output.write(AdbMessage(AdbMessage.OKAY, 77, open.arg0).encode())
            output.write(
                AdbMessage(
                    AdbMessage.WRTE,
                    77,
                    open.arg0,
                    payload.toByteArray(Charsets.UTF_8),
                ).encode(),
            )
            output.write(AdbMessage(AdbMessage.CLSE, 77, open.arg0).encode())
            output.flush()
            Thread.sleep(200)
        }
    }

    private fun tls(): AdbTls =
        AdbTls(
            AdbIdentity.generate("clavent-test"),
            KeyingMaterialExporter { _, _, length -> ByteArray(length) },
        )

    @Test fun `exec runs over a shell stream and reads back the exit code`() =
        runBlocking {
            var destination = ""
            val port = fakeAdbd(Mode.ANSWERS) { destination = it }
            val connection = AdbConnection.open("127.0.0.1", port, tls(), timeoutMs = 5_000)
            val shell = AdbWirelessShell { connection }
            val result = shell.exec("echo hello", 5_000)
            assertEquals(0, result.code)
            assertEquals("hello\n", result.output)
            assertTrue(destination.startsWith("shell:"))
            assertTrue(destination.contains("echo hello"))
            connection.close()
        }

    @Test fun `exec times out instead of hanging when the device stalls`() =
        runBlocking {
            val port = fakeAdbd(Mode.STALLS)
            val connection = AdbConnection.open("127.0.0.1", port, tls(), timeoutMs = 5_000)
            val shell = AdbWirelessShell { connection }
            val started = System.nanoTime()
            val result = shell.exec("echo hello", 600)
            connection.close()
            assertEquals(-1, result.code)
            assertTrue((System.nanoTime() - started) / 1_000_000 < 10_000)
        }

    @Test fun `output over the limit is truncated but keeps its exit code`() =
        runBlocking {
            val port = fakeAdbd(Mode.BIG_OUTPUT)
            val connection = AdbConnection.open("127.0.0.1", port, tls(), timeoutMs = 5_000)
            val shell = AdbWirelessShell { connection }
            val result = shell.exec("echo big", 10_000)
            connection.close()
            assertEquals(0, result.code)
            assertEquals(64 * 1024, result.output.toByteArray(Charsets.UTF_8).size)
        }

    @Test fun `openStream refuses a destination containing NUL before sending anything`() =
        runBlocking {
            var destination = ""
            val port = fakeAdbd(Mode.ANSWERS) { destination = it }
            val connection = AdbConnection.open("127.0.0.1", port, tls(), timeoutMs = 5_000)
            assertThrows(IOException::class.java) {
                connection.openStream("shell:echo hi\u0000reboot")
            }
            connection.close()
            assertEquals("", destination)
        }

    @Test fun `the per-stream incoming queue is bounded and closing enqueues EOF only once`() =
        runBlocking {
            val port = fakeAdbd(Mode.ANSWERS)
            val connection = AdbConnection.open("127.0.0.1", port, tls(), timeoutMs = 5_000)
            val stream = connection.openStream("shell:echo hi")
            stream.readAll(5_000)
            stream.close()
            stream.close()
            val leftover = mutableListOf<ByteArray>()
            while (true) {
                leftover += stream.incoming.poll() ?: break
            }
            connection.close()
            assertEquals("no chunk may be left after readAll consumed the EOF: $leftover", 0, leftover.size)
            assertEquals(32, stream.incoming.remainingCapacity())
        }

    @Test fun `connecting refuses a non-local target before any socket`() =
        runBlocking {
            val error =
                assertThrows(AdbConnectionException::class.java) {
                    runBlocking { AdbConnection.open("10.0.0.42", 37123, tls(), timeoutMs = 1_000) }
                }
            assertEquals(AdbConnectionException.Reason.NOT_LOCAL, error.reason)
        }
}
