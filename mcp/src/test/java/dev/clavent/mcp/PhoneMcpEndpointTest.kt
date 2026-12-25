package dev.clavent.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.ServerSocket
import java.util.Collections
import java.util.concurrent.CyclicBarrier

/** F2: the engine may only be handed a phone-mcp URL and token for a server this app bound and verified. */
class PhoneMcpEndpointTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `only a recorded port with a passed probe is handed out`() {
        assertEquals(8766, PhoneMcpEndpoint.decide(8766, probeVerified = true))
        assertNull(PhoneMcpEndpoint.decide(8766, probeVerified = false))
        assertNull(PhoneMcpEndpoint.decide(null, probeVerified = true))
        assertNull(PhoneMcpEndpoint.decide(null, probeVerified = false))
        assertNull(PhoneMcpEndpoint.decide(0, probeVerified = true))
        assertNull(PhoneMcpEndpoint.decide(-1, probeVerified = true))
        assertNull(PhoneMcpEndpoint.decide(70_000, probeVerified = true))
    }

    @Test fun `a server still starting is waited for, re-reading the recorded port each try`() {
        val ports = listOf(null, 8765, 8770)
        var read = 0
        val probed = mutableListOf<Int>()
        val slept = mutableListOf<Long>()
        val port =
            PhoneMcpWait.awaitVerified(
                readPort = { ports[minOf(read++, ports.lastIndex)] },
                probe = { p ->
                    probed += p
                    p == 8770
                },
                sleep = { slept += it },
            )
        assertEquals(8770, port)
        assertEquals(listOf(8765, 8770), probed)
        assertEquals(2, slept.size)
    }

    @Test fun `a server that never answers gives up after the attempts`() {
        var tries = 0
        val port =
            PhoneMcpWait.awaitVerified(
                readPort = { 8765 },
                probe = {
                    tries++
                    false
                },
                sleep = {},
            )
        assertNull(port)
        assertEquals(PhoneMcpWait.PROBE_ATTEMPTS, tries)
    }

    @Test fun `url is loopback only`() {
        assertEquals("http://127.0.0.1:8766/mcp", PhoneMcpEndpoint.urlFor(8766))
    }

    @Test fun `proof matches only with the right token port and nonce`() {
        val proof = PhoneMcpEndpoint.proofHex("tok-secret", 8765, "nonce-1")
        assertTrue(PhoneMcpEndpoint.matches("tok-secret", 8765, "nonce-1", proof))
        assertFalse(PhoneMcpEndpoint.matches("tok-other", 8765, "nonce-1", proof))
        assertFalse(PhoneMcpEndpoint.matches("tok-secret", 8765, "nonce-2", proof))
        assertFalse(PhoneMcpEndpoint.matches("tok-secret", 8765, "nonce-1", proof.dropLast(1) + "0"))
        assertFalse(PhoneMcpEndpoint.matches("", 8765, "nonce-1", proof))
        // P-2: a proof minted for one port must not verify at another, so a local relay on the
        // recorded port cannot reuse the real listener's proof from its own port.
        assertFalse(PhoneMcpEndpoint.matches("tok-secret", 8766, "nonce-1", proof))
        val serverProof = PhoneMcpEndpoint.serverProofHex("tok-secret", 8765, "nonce-1")
        assertTrue(PhoneMcpEndpoint.serverMatches("tok-secret", 8765, "nonce-1", serverProof))
        assertFalse(PhoneMcpEndpoint.serverMatches("tok-secret", 8766, "nonce-1", serverProof))
        assertFalse(PhoneMcpEndpoint.serverMatches("tok-secret", 8765, "nonce-1", proof))
    }

    @Test fun `a squatter that does not know the token fails the probe`() {
        // A plain socket listener that accepts and answers garbage stands in for an attacker squatting the port.
        val socket = ServerSocket(0)
        val port = socket.localPort
        val thread =
            Thread {
                runCatching {
                    socket.accept().use {
                        it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n".toByteArray())
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }
        try {
            assertFalse(PhoneMcpEndpoint.probe(port, "tok-secret"))
        } finally {
            thread.interrupt()
            socket.close()
        }
    }

    @Test fun `nothing listening fails the probe`() {
        val socket = ServerSocket(0).also { it.close() }
        assertFalse(PhoneMcpEndpoint.probe(socket.localPort, "tok-secret"))
    }

    @Test fun `port file round-trips and rejects garbage`() {
        val file = File(tmp.newFolder("files"), PhoneMcpEndpoint.FILE_NAME)
        assertNull(PhoneMcpEndpoint.readPort(file))
        PhoneMcpEndpoint.writePort(file, 19001)
        assertEquals(19001, PhoneMcpEndpoint.readPort(file))
        file.writeText("not-a-port\n")
        assertNull(PhoneMcpEndpoint.readPort(file))
        file.writeText("70000\n")
        assertNull(PhoneMcpEndpoint.readPort(file))
        PhoneMcpEndpoint.writePort(file, 8765)
        PhoneMcpEndpoint.clear(file)
        assertNull(PhoneMcpEndpoint.readPort(file))
        assertFalse(file.exists())
    }

    @Test fun `concurrent writers always leave an existing readable port file`() {
        val dir = tmp.newFolder("files")
        val file = File(dir, PhoneMcpEndpoint.FILE_NAME)
        val ports = listOf(8765, 19001)
        val rounds = 40
        val writesPerThread = 20
        repeat(rounds) {
            val barrier = CyclicBarrier(ports.size + 1)
            val failures = Collections.synchronizedList(mutableListOf<Throwable>())
            val threads =
                ports.map { port ->
                    Thread {
                        try {
                            barrier.await()
                            repeat(writesPerThread) { PhoneMcpEndpoint.writePort(file, port) }
                        } catch (t: Throwable) {
                            failures += t
                        }
                    }.apply { isDaemon = true }
                }
            threads.forEach { it.start() }
            barrier.await()
            threads.forEach { it.join() }
            assertTrue("concurrent writePort must not throw: $failures", failures.isEmpty())
            assertTrue("port file must exist after concurrent writes", file.isFile)
            assertTrue("port file must parse to a written port", PhoneMcpEndpoint.readPort(file) in ports)
        }
        assertEquals(listOf(PhoneMcpEndpoint.FILE_NAME), dir.listFiles()?.map { it.name }?.sorted())
    }

    /** ADR-0065/0071: the probe must never put the token itself on the wire — only its HMAC proof. */
    @Test fun `probe sends a proof for the token, never the token itself`() {
        val socket = ServerSocket(0)
        val port = socket.localPort
        val captured = Collections.synchronizedList(mutableListOf<String>())
        val thread =
            Thread {
                runCatching {
                    socket.accept().use { conn ->
                        conn.soTimeout = 2_000
                        val buf = ByteArray(8192)
                        val n = conn.getInputStream().read(buf)
                        if (n > 0) captured += String(buf, 0, n, Charsets.ISO_8859_1)
                        val refusal = "HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n"
                        conn.getOutputStream().write(refusal.toByteArray())
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }
        try {
            assertFalse(PhoneMcpEndpoint.probe(port, "tok-secret"))
            thread.join(5_000)
        } finally {
            thread.interrupt()
            socket.close()
        }
        val request = captured.singleOrNull().orEmpty()
        assertTrue("probe request was: $request", request.contains(PhoneMcpEndpoint.PROBE_PATH))
        assertTrue("probe proof header was: $request", request.contains("${PhoneMcpEndpoint.PROBE_HEADER}:"))
        assertFalse("the token itself must never be sent: $request", request.contains("tok-secret"))
    }
}
