package dev.clavent.tools.miniapp

import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.runtime.McpUrls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

/** Manifest validation (ADR-0061 Karar 2+4): id/version/tool-gate and the network host allow-list. */
class MiniAppManifestTest {
    private fun fakeTool(
        name: String,
        risk: Risk,
        group: String = "fake",
    ): PhoneTool = object : SimpleTool(name = name, group = group, risk = risk, description = "fake") {}

    private val tools =
        mapOf(
            "notif_read" to fakeTool("notif_read", Risk.READ, "notify"),
            "notify" to fakeTool("notify", Risk.WRITE, "notify"),
            "send_sms" to fakeTool("send_sms", Risk.SENSITIVE, "comms"),
            "dangerous_tool" to fakeTool("dangerous_tool", Risk.DANGEROUS),
            "shell_hidden" to fakeTool("shell_hidden", Risk.WRITE, "internal"),
            "miniapp_list" to fakeTool("miniapp_list", Risk.READ, "miniapp"),
        )
    private val lookup: (String) -> PhoneTool? = { tools[it] }

    /** Every host resolves to a public address unless a test says otherwise. */
    private val publicResolver = McpUrls.HostResolver { listOf(InetAddress.getByName(PUBLIC_IP)) }
    private val privateResolver = McpUrls.HostResolver { listOf(InetAddress.getByName(PRIVATE_IP)) }
    private val throwingResolver = McpUrls.HostResolver { throw UnknownHostException(it) }

    private fun manifest(
        id: String = "fatura-takip",
        name: String = "Fatura Takip",
        version: String = "1.0.0",
        tools: List<String> = listOf("notif_read"),
        hosts: List<String> = emptyList(),
    ): MiniAppManifest =
        MiniAppManifest(
            id = id,
            name = name,
            version = version,
            tools = tools,
            network = if (hosts.isEmpty()) null else MiniAppNetwork(hosts),
        )

    private fun validate(
        m: MiniAppManifest,
        resolver: McpUrls.HostResolver = publicResolver,
    ): String? = MiniAppManifests.validate(m, lookup, resolver)

    @Test fun `a plain manifest validates`() {
        assertNull(validate(manifest()))
    }

    @Test fun `valid ids are kebab-case labels of two to thirty-two chars`() {
        listOf("ab", "a1", "fatura-takip", "app2", "a-very-long-mini-app-name-0123").forEach {
            assertNull(it, validate(manifest(id = it)))
        }
    }

    @Test fun `invalid ids are rejected`() {
        listOf(
            // uppercase
            "Fatura",
            // underscore
            "fatura_takip",
            // leading hyphen
            "-fatura",
            // trailing hyphen
            "fatura-",
            // double hyphen
            "fatura--takip",
            // too short
            "a",
            // space
            "fatura takip",
            // traversal
            "../escape",
            // separator
            "fatura/takip",
            // dot
            "fatura.takip",
            // too long
            "a".repeat(33),
        ).forEach { assertNotNull(it, validate(manifest(id = it))) }
    }

    @Test fun `blank or overlong names are rejected`() {
        assertNotNull(validate(manifest(name = " ")))
        assertNotNull(validate(manifest(name = "x".repeat(MAX_NAME + 1))))
        assertNull(validate(manifest(name = "x".repeat(MAX_NAME))))
    }

    @Test fun `versions must be numeric triplets with an optional suffix`() {
        listOf("1.0.0", "0.0.1", "12.340.5", "1.2.3-beta.1").forEach {
            assertNull(it, validate(manifest(version = it)))
        }
        listOf("1.0", "v1.0.0", "1.0.x", "1..0", "../1.0.0", "1.0.0 ", "", "latest").forEach {
            assertNotNull(it, validate(manifest(version = it)))
        }
    }

    @Test fun `every declared tool must exist, stay non-DANGEROUS and out of the internal group`() {
        assertNull(validate(manifest(tools = listOf("notif_read", "notify", "send_sms"))))
        assertNotNull(validate(manifest(tools = listOf("no_such_tool"))))
        assertNotNull(validate(manifest(tools = listOf("dangerous_tool"))))
        assertNotNull(validate(manifest(tools = listOf("shell_hidden"))))
    }

    @Test fun `rejection reasons name the offending tool`() {
        val unknown = validate(manifest(tools = listOf("no_such_tool")))
        assertTrue(unknown.orEmpty().contains("no_such_tool"))
        val dangerous = validate(manifest(tools = listOf("dangerous_tool")))
        assertTrue(dangerous.orEmpty().contains("dangerous_tool"))
    }

    @Test fun `public exact hostnames validate`() {
        assertNull(validate(manifest(hosts = listOf("api.example.com"))))
        assertNull(validate(manifest(hosts = listOf("api.example.com", "cdn.example.net"))))
        assertNull(validate(manifest(hosts = listOf("API.Example.COM"))))
    }

    @Test fun `host rejections are named`() {
        val reason = validate(manifest(hosts = listOf("*.example.com")))
        assertTrue(reason.orEmpty().contains("*.example.com"))
    }

    @Test fun `wildcards, schemes, ports, paths and userinfo in a host are rejected`() {
        listOf(
            "*.example.com",
            "https://api.example.com",
            "http://api.example.com",
            "api.example.com:8443",
            "api.example.com/path",
            "user@api.example.com",
            "api.example.com ",
            " api.example.com",
            "api_exa_mple.com",
            "-api.example.com",
            "api.example.com.",
            "example",
            "example.123",
        ).forEach { assertNotNull(it, validate(manifest(hosts = listOf(it)))) }
    }

    @Test fun `IP literals are rejected, public ones included`() {
        listOf(
            "93.184.215.14",
            "10.0.0.5",
            "10.0.0.5",
            "127.0.0.1",
            "2130706433",
            "0x7f000001",
            "0177.0.0.1",
            "127.1",
            "[::1]",
            "::1",
            "fd00::1",
        ).forEach { assertNotNull(it, validate(manifest(hosts = listOf(it)))) }
    }

    @Test fun `localhost, private-suffix and orion hosts are rejected`() {
        listOf(
            "localhost",
            "api.localhost",
            "printer.local",
            "fatura.miniapp.orion.local",
            "orion.local",
        ).forEach { assertNotNull(it, validate(manifest(hosts = listOf(it)))) }
    }

    @Test fun `a hostname resolving to a non-public address is rejected`() {
        val reason = validate(manifest(hosts = listOf("api.example.com")), privateResolver)
        assertNotNull(reason)
        assertTrue(reason.orEmpty().contains("api.example.com"))
    }

    @Test fun `an unresolvable hostname is not rejected for resolution alone`() {
        assertNull(validate(manifest(hosts = listOf("api.example.com")), throwingResolver))
    }

    @Test fun `more than ten hosts are rejected`() {
        val eleven = (1..11).map { "h$it.example.com" }
        assertNotNull(validate(manifest(hosts = eleven)))
        assertNull(validate(manifest(hosts = eleven.take(10))))
    }

    @Test fun `normalization lowercases hosts and dedupes tools and hosts`() {
        val m = manifest(tools = listOf("notify", "notify"), hosts = listOf("API.Example.com", "api.example.COM"))
        val n = MiniAppManifests.normalized(m)
        assertEquals(listOf("notify"), n.tools)
        assertEquals(listOf("api.example.com"), n.network?.hosts)
    }

    @Test fun `unknown manifest keys are a parse rejection`() {
        val failure =
            runCatching {
                MiniAppManifests.parse(
                    """{"id":"fatura","name":"Fatura","version":"1.0.0","toolz":[]}""",
                )
            }
        assertTrue(failure.isFailure)
    }

    @Test fun `description and icon are optional, trimmed and length-checked`() {
        assertNull(validate(manifest().copy(description = "Faturaları tek listede", icon = "receipt")))
        assertNull(validate(manifest().copy(description = "", icon = "")))
        assertNotNull(validate(manifest().copy(description = "x".repeat(121))))
        assertNotNull(validate(manifest().copy(icon = "no-such-icon")))
        assertNotNull(validate(manifest().copy(icon = "../escape")))
        val reason = validate(manifest().copy(icon = "no-such-icon"))
        assertTrue(reason.orEmpty().contains("no-such-icon"))
        val n = MiniAppManifests.normalized(manifest().copy(description = "  Su hedefi  ", icon = " Droplet "))
        assertEquals("Su hedefi", n.description)
        assertEquals("droplet", n.icon)
    }

    @Test fun `legacy manifests without description or icon still parse`() {
        val parsed =
            MiniAppManifests.parse("""{"id":"fatura","name":"Fatura","version":"1.0.0","tools":[]}""")
        assertEquals("", parsed.description)
        assertEquals("", parsed.icon)
        val with =
            MiniAppManifests.parse(
                """{"id":"su","name":"Su Sayacı","version":"1.0.0",""" +
                    """"description":"Günlük su hedefi","icon":"droplet"}""",
            )
        assertEquals("Günlük su hedefi", with.description)
        assertEquals("droplet", with.icon)
    }

    @Test fun `parse reads a full manifest`() {
        val parsed =
            MiniAppManifests.parse(
                """{"id":"fatura","name":"Fatura","version":"1.0.0","tools":["notify"],""" +
                    """"network":{"hosts":["api.example.com"]}}""",
            )
        assertEquals("fatura", parsed.id)
        assertEquals(listOf("api.example.com"), parsed.network?.hosts)
    }

    private companion object {
        const val PUBLIC_IP = "93.184.215.14"
        const val PRIVATE_IP = "10.0.0.5"
        const val MAX_NAME = 100
    }
}
