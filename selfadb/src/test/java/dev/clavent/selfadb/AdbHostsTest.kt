package dev.clavent.selfadb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class AdbHostsTest {
    @Test fun `only the loopback literals are accepted for the socket`() {
        assertEquals("127.0.0.1", AdbHosts.loopbackSocketAddress("127.0.0.1", 37123)?.address?.hostAddress)
        assertEquals(37123, AdbHosts.loopbackSocketAddress("127.0.0.1", 37123)?.port)
        assertEquals("127.0.0.1", AdbHosts.loopbackSocketAddress("localhost", 37123)?.address?.hostAddress)
        assertEquals("127.0.0.1", AdbHosts.loopbackSocketAddress("::1", 37123)?.address?.hostAddress)
        assertEquals("127.0.0.1", AdbHosts.loopbackSocketAddress("[::1]", 37123)?.address?.hostAddress)
    }

    @Test fun `anything else is refused before any socket or DNS lookup`() {
        assertNull(AdbHosts.loopbackSocketAddress("10.0.0.42", 37123))
        assertNull(AdbHosts.loopbackSocketAddress("8.8.8.8", 37123))
        assertNull(AdbHosts.loopbackSocketAddress("127.0.0.2", 37123))
        assertNull(AdbHosts.loopbackSocketAddress("example.com", 37123))
        assertNull(AdbHosts.loopbackSocketAddress("localhost.evil.example", 37123))
        assertNull(AdbHosts.loopbackSocketAddress("", 37123))
        assertNull(AdbHosts.loopbackSocketAddress("2130706433", 37123))
        assertNull(AdbHosts.loopbackSocketAddress("0x7f000001", 37123))
    }

    @Test fun `mDNS results must name this device own interfaces`() {
        val locals =
            listOf(
                InetAddress.getByAddress(byteArrayOf(10, 0, 0, 42)),
                InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)),
            )
        assertTrue(AdbHosts.isOwnAddress("10.0.0.42", locals))
        assertTrue(AdbHosts.isOwnAddress("127.0.0.1", locals))
        assertTrue(AdbHosts.isOwnAddress("::1", locals))
        assertFalse(AdbHosts.isOwnAddress("10.0.0.43", locals))
        assertFalse(AdbHosts.isOwnAddress("10.0.0.9", locals))
        assertFalse(AdbHosts.isOwnAddress("adb-XYZ._adb-tls-connect._tcp.local", locals))
    }

    @Test fun `IPv6 own addresses parse ULA scoped link-local and IPv4-mapped`() {
        val ula =
            ByteArray(16).also {
                it[0] = 0xfd.toByte()
                it[15] = 7
            }
        val linkLocal =
            ByteArray(16).also {
                it[0] = 0xfe.toByte()
                it[1] = 0x80.toByte()
                it[15] = 9
            }
        val mapped =
            ByteArray(16).also {
                it[10] = 0xff.toByte()
                it[11] = 0xff.toByte()
                it[12] = 10
                it[13] = 0
                it[14] = 0
                it[15] = 42
            }
        val locals =
            listOf(
                InetAddress.getByAddress(ula),
                InetAddress.getByAddress(linkLocal),
                InetAddress.getByAddress(mapped),
                InetAddress.getByAddress(byteArrayOf(10, 0, 0, 42)),
            )
        assertTrue(AdbHosts.isOwnAddress("fd00::7", locals))
        assertTrue(AdbHosts.isOwnAddress("fd00:0:0:0:0:0:0:7", locals))
        assertTrue(AdbHosts.isOwnAddress("[fd00::7]", locals))
        assertTrue(AdbHosts.isOwnAddress("fe80::9%wlan0", locals))
        assertTrue(AdbHosts.isOwnAddress("fe80::9%3", locals))
        assertTrue(AdbHosts.isOwnAddress("[fe80::9%wlan0]", locals))
        assertTrue(AdbHosts.isOwnAddress("::ffff:10.0.0.42", locals))
        assertTrue(AdbHosts.isOwnAddress("::ffff:a00:2a", locals))
        assertFalse(AdbHosts.isOwnAddress("fd00::8", locals))
        assertFalse(AdbHosts.isOwnAddress("fe80::8%wlan0", locals))
        assertFalse(AdbHosts.isOwnAddress("2001:db8::1", locals))
        assertFalse(AdbHosts.isOwnAddress("::ffff:10.0.0.43", locals))
        assertFalse(AdbHosts.isOwnAddress("fd00:::7", locals))
        assertFalse(AdbHosts.isOwnAddress("fd00::7%wlan0%eth0", locals))
        assertFalse(AdbHosts.isOwnAddress("gggg::1", locals))
    }

    @Test fun `the expanded IPv6 loopback spelling is loopback for the socket`() {
        assertEquals(
            "127.0.0.1",
            AdbHosts.loopbackSocketAddress("0:0:0:0:0:0:0:1", 37123)?.address?.hostAddress,
        )
        assertEquals(
            "127.0.0.1",
            AdbHosts.loopbackSocketAddress("::ffff:127.0.0.1", 37123)?.address?.hostAddress,
        )
    }
}
