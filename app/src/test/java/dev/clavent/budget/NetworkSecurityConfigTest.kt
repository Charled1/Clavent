package dev.clavent.budget

import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * HTTPS everywhere, with exceptions only on this device: the engine's phone-mcp probe (PhoneMcpEndpoint.probe) speaks
 * token-gated plain HTTP to the server bound on the literal 127.0.0.1. Without it Android refuses the probe and the
 * engine starts with no phone tools (device 2026-12-13: "Cleartext HTTP traffic to 127.0.0.1 not permitted"). The
 * local (Termux) MCP status probe uses the same two loopback names. No subdomains, no other host (the tablet
 * tailnet left with ADR-0036).
 */
class NetworkSecurityConfigTest {
    private val doc =
        DocumentBuilderFactory
            .newInstance()
            .newDocumentBuilder()
            .parse(File("src/main/res/xml/network_security_config.xml"))

    @Test fun baseConfigStaysHttpsOnly() {
        val base = doc.getElementsByTagName("base-config").item(0) as Element
        assertEquals("false", base.getAttribute("cleartextTrafficPermitted"))
    }

    @Test fun loopbackNamesAreTheOnlyCleartextHosts() {
        val cleartext = mutableMapOf<String, String>()
        val configs = doc.getElementsByTagName("domain-config")
        for (i in 0 until configs.length) {
            val config = configs.item(i) as Element
            if (config.getAttribute("cleartextTrafficPermitted") != "true") continue
            val domains = config.getElementsByTagName("domain")
            for (j in 0 until domains.length) {
                val domain = domains.item(j) as Element
                cleartext[domain.textContent.trim()] = domain.getAttribute("includeSubdomains")
            }
        }
        assertEquals(mapOf("127.0.0.1" to "false", "localhost" to "false"), cleartext)
    }
}
