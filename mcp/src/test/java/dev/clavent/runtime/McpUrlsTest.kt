package dev.clavent.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

class McpUrlsTest {
    private class FakeResolver : McpUrls.HostResolver {
        private val public = InetAddress.getByName("93.184.215.14")

        override fun resolve(host: String): List<InetAddress> =
            when (host) {
                "mcp.example.com", "x" -> listOf(public)
                "evil.example" -> listOf(InetAddress.getByName("127.0.0.1"))
                "mixed.example" -> listOf(public, InetAddress.getByName("10.0.0.5"))
                "lan.example" -> listOf(InetAddress.getByName("10.0.0.5"))
                "meta.example" -> listOf(InetAddress.getByName("169.254.169.254"))
                "v6loop.example" -> listOf(InetAddress.getByName("::1"))
                else -> throw UnknownHostException(host)
            }
    }

    private val fake = FakeResolver()

    @Test
    fun `accepts http and https on non-loopback hosts`() {
        assertNull(McpUrls.validate("https://mcp.example.com/mcp", fake))
        assertNull(McpUrls.validate("http://x/y", fake))
        assertNull(McpUrls.validate("http://93.184.215.14/mcp", fake))
    }

    @Test
    fun `rejects non-http schemes and unparseable input`() {
        assertNotNull(McpUrls.validate("file:///etc/passwd", fake))
        assertNotNull(McpUrls.validate("ftp://x", fake))
        assertNotNull(McpUrls.validate("not a url", fake))
    }

    @Test
    fun `rejects userinfo and IPv6 loopback or link local`() {
        assertNotNull(McpUrls.validate("https://user:pass@example.com/mcp", fake))
        assertNotNull(McpUrls.validate("http://[::1]/mcp", fake))
        assertNotNull(McpUrls.validate("http://[fe80::1]/mcp", fake))
        assertNotNull(McpUrls.validate("http://0.0.0.0/mcp", fake))
    }

    @Test
    fun `rejects loopback addresses`() {
        assertNotNull(McpUrls.validate("http://127.0.0.1:8765/mcp", fake))
        assertNotNull(McpUrls.validate("http://localhost/mcp", fake))
    }

    @Test
    fun `rejects link-local metadata addresses`() {
        assertNotNull(McpUrls.validate("http://169.254.169.254/latest/meta-data", fake))
    }

    @Test
    fun `rejects numeric loopback spellings (G0 S5)`() {
        assertNotNull(McpUrls.validate("http://2130706433/mcp", fake)) // 127.0.0.1 as one decimal int
        assertNotNull(McpUrls.validate("http://0x7f000001/mcp", fake)) // hex
        assertNotNull(McpUrls.validate("http://0177.0.0.1/mcp", fake)) // octal first octet
        assertNotNull(McpUrls.validate("http://127.1/mcp", fake)) // short dotted form
    }

    @Test
    fun `rejects IPv6 spelled loopback and mapped addresses (G0 S5)`() {
        assertNotNull(McpUrls.validate("http://[0:0:0:0:0:0:1]/mcp", fake))
        assertNotNull(McpUrls.validate("http://[::ffff:127.0.0.1]/mcp", fake))
        assertNotNull(McpUrls.validate("http://[::ffff:169.254.169.254]/mcp", fake))
        assertNotNull(McpUrls.validate("http://[fd00::1]/mcp", fake)) // unique-local (site-local)
    }

    @Test
    fun `rejects hostnames resolving to non-public addresses (G0 S5)`() {
        assertNotNull(McpUrls.validate("http://evil.example/mcp", fake))
        assertNotNull(McpUrls.validate("http://mixed.example/mcp", fake))
        assertNotNull(McpUrls.validate("http://lan.example/mcp", fake))
        assertNotNull(McpUrls.validate("http://meta.example/mcp", fake))
        assertNotNull(McpUrls.validate("http://v6loop.example/mcp", fake))
    }

    @Test
    fun `literal private addresses are refused without the flag`() {
        assertNotNull(McpUrls.validate("http://10.0.0.119:8790/mcp", fake))
        assertNotNull(McpUrls.validate("http://10.0.0.5/mcp", fake))
        assertNotNull(McpUrls.validate("http://172.16.0.1/mcp", fake))
        assertNotNull(McpUrls.validate("http://[fd00::1]/mcp", fake))
    }

    @Test
    fun `literal private addresses are accepted with the flag`() {
        assertNull(McpUrls.validate("http://10.0.0.119:8790/mcp", fake, allowLiteralPrivate = true))
        assertNull(McpUrls.validate("http://10.0.0.5/mcp", fake, allowLiteralPrivate = true))
        assertNull(McpUrls.validate("http://172.16.0.1/mcp", fake, allowLiteralPrivate = true))
        assertNull(McpUrls.validate("http://172.31.255.255/mcp", fake, allowLiteralPrivate = true))
        assertNull(McpUrls.validate("http://[fd00::1]/mcp", fake, allowLiteralPrivate = true))
        assertNull(McpUrls.validate("http://[fc00::1]/mcp", fake, allowLiteralPrivate = true))
    }

    @Test
    fun `hostnames resolving to private addresses stay refused with the flag`() {
        assertNotNull(McpUrls.validate("http://lan.example/mcp", fake, allowLiteralPrivate = true))
        assertNotNull(McpUrls.validate("http://mixed.example/mcp", fake, allowLiteralPrivate = true))
        assertNotNull(McpUrls.validate("http://evil.example/mcp", fake, allowLiteralPrivate = true))
    }

    @Test
    fun `loopback link-local and other non-public literals stay refused with the flag`() {
        listOf(
            "http://127.0.0.1:8765/mcp",
            "http://localhost/mcp",
            "http://169.254.169.254/latest/meta-data",
            "http://[::1]/mcp",
            "http://[fe80::1]/mcp",
            "http://0.0.0.0/mcp",
            "http://224.0.0.1/mcp",
            "http://2130706433/mcp",
            "http://[::ffff:127.0.0.1]/mcp",
        ).forEach { assertNotNull(it, McpUrls.validate(it, fake, allowLiteralPrivate = true)) }
    }

    @Test
    fun `unresolvable hostnames are not rejected for resolution alone`() {
        // Admission-time check is best-effort: an offline device must still be able
        // to store a public server URL; only known-bad resolutions are refused.
        assertNull(McpUrls.validate("http://unknown-host.invalid/mcp", fake))
    }

    @Test
    fun `local validation accepts loopback http with an explicit port and path`() {
        assertNull(LocalMcpUrls.validateLocal("http://127.0.0.1:8800/mcp"))
        assertNull(LocalMcpUrls.validateLocal("http://localhost:8800/mcp"))
        assertNull(LocalMcpUrls.validateLocal("http://[::1]:8800/mcp"))
        assertNull(LocalMcpUrls.validateLocal("https://127.0.0.1:8800/mcp"))
    }

    @Test
    fun `local validation rejects anything that is not canonical loopback with port and path`() {
        listOf(
            "http://10.0.0.5:8800/mcp",
            "http://10.0.0.5:8800/mcp",
            "http://127.0.0.1/mcp",
            "http://2130706433:8800/mcp",
            "http://127.1:8800/mcp",
            "https://user:pass@127.0.0.1:8800/mcp",
            "http://127.0.0.1:8800/mcp?token=x",
            "http://127.0.0.1:8800/mcp#frag",
            "http://127.0.0.1:8800",
            "ftp://127.0.0.1:8800/mcp",
        ).forEach { assertNotNull(it, LocalMcpUrls.validateLocal(it)) }
    }

    @Test
    fun `loopback host names are exactly the canonical three`() {
        assertTrue(LocalMcpUrls.isLoopbackHost("127.0.0.1"))
        assertTrue(LocalMcpUrls.isLoopbackHost("LOCALHOST"))
        assertTrue(LocalMcpUrls.isLoopbackHost("[::1]"))
        assertTrue(LocalMcpUrls.isLoopbackHost("::1"))
        assertFalse(LocalMcpUrls.isLoopbackHost("127.1"))
        assertFalse(LocalMcpUrls.isLoopbackHost("localhost.example.com"))
        assertFalse(LocalMcpUrls.isLoopbackHost("10.0.0.5"))
    }

    @Test
    fun `local url builder makes a loopback url from port and path`() {
        assertEquals("http://127.0.0.1:8800/mcp", LocalMcpUrls.localUrl(8800, "/mcp"))
        assertEquals("http://127.0.0.1:8800/mcp", LocalMcpUrls.localUrl(8800, "mcp"))
    }

    @Test
    fun `local url builder rejects unusable ports and paths`() {
        assertNull(LocalMcpUrls.localUrl(0, "/mcp"))
        assertNull(LocalMcpUrls.localUrl(65536, "/mcp"))
        assertNull(LocalMcpUrls.localUrl(8800, ""))
        assertNull(LocalMcpUrls.localUrl(8800, "/mcp?x=1"))
        assertNull(LocalMcpUrls.localUrl(8800, "/m cp"))
    }
}
