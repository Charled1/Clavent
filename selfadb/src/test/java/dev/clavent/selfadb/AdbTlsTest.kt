package dev.clavent.selfadb

import org.junit.Assert.assertThrows
import org.junit.Test
import java.net.InetSocketAddress
import java.net.Socket

class AdbTlsTest {
    private fun tls(): AdbTls =
        AdbTls(
            AdbIdentity.generate("clavent-test"),
            KeyingMaterialExporter { _, _, length -> ByteArray(length) },
        )

    @Test fun `connect refuses a non-loopback target itself`() {
        assertThrows(IllegalArgumentException::class.java) {
            tls().connect(InetSocketAddress("10.0.0.42", 37123), timeoutMs = 200)
        }
        assertThrows(IllegalArgumentException::class.java) {
            tls().connect(InetSocketAddress("8.8.8.8", 37123), timeoutMs = 200)
        }
    }

    @Test fun `wrap refuses a non-loopback target itself`() {
        assertThrows(IllegalArgumentException::class.java) {
            tls().wrap(Socket(), InetSocketAddress("10.0.0.42", 37123), client = true)
        }
    }

    @Test fun `connect refuses an unresolved target itself`() {
        assertThrows(IllegalArgumentException::class.java) {
            tls().connect(InetSocketAddress("adb.invalid", 37123), timeoutMs = 200)
        }
    }
}
