package dev.clavent.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64

class EngineEnvTest {
    @get:Rule val tmp = TemporaryFolder()
    private val files = File("/data/files")
    private val cache = File("/data/cache")
    private val lib = File("/data/lib")

    private fun env(keys: Map<String, String> = emptyMap()) = EngineEnv.env(files, cache, lib, "Europe/Istanbul", "tr-TR", "tok123", keys)

    @Test fun envHasNoBridgeFd() {
        assertFalse(env().containsKey("DSH_BRIDGE_FD"))
        assertEquals("1", env()["DSH_TELEMETRY_DISABLED"])
    }

    @Test fun keyNamesAreMangled() {
        val e = env(mapOf("open-router" to "k1", "kimi" to "k2"))
        assertEquals("k1", e["DSH_ANDROID_KEY_OPEN_ROUTER"])
        assertEquals("k2", e["DSH_ANDROID_KEY_KIMI"])
    }

    /** ADR-0084: the record of the agent's work says which version did it. */
    @Test fun appVersionIsHandedOver() {
        val e = EngineEnv.env(files, cache, lib, "Europe/Istanbul", "tr-TR", "tok123", emptyMap(), appVersion = "1.1.0-abc")
        assertEquals("1.1.0-abc", e["DSH_ANDROID_APP_VERSION"])
        assertFalse(env().containsKey("DSH_ANDROID_APP_VERSION"))
    }

    @Test fun phoneAuthorizationAndPaths() {
        val e = env()
        assertEquals("Bearer tok123", e["DSH_MCP_PHONE_AUTHORIZATION"])
        assertEquals(File(files, "bin").path + ":/system/bin:/system/xbin", e["PATH"])
        assertEquals("--max-old-space-size=768", e["NODE_OPTIONS"])
        assertEquals(File(lib, "libdshnode.so").path, e["DSH_NODE_BIN"])
        assertEquals("Europe/Istanbul", e["DSH_ANDROID_TZ"])
        assertEquals(File(files, "home").path, e["HOME"])
    }

    /** F2 (ADR-0065): when phone-mcp is not verified (blank token), the engine gets no phone credential at all. */
    @Test fun noPhoneTokenMeansNoPhoneAuthorization() {
        val e = EngineEnv.env(files, cache, lib, "Europe/Istanbul", "tr-TR", "", emptyMap())
        assertFalse(e.containsKey("DSH_MCP_PHONE_AUTHORIZATION"))
    }

    @Test fun argvRepeatsNodeOptionsAndPreloads() {
        val engine = File("/e/abc")
        val a = EngineEnv.argv(engine)
        assertEquals("--expose-internals", a.first())
        assertTrue(a.contains("--max-old-space-size=768"))
        assertEquals("--require", a[a.indexOf(File(engine, EngineEnv.PRELOAD).path) - 1])
        assertEquals(File(engine, EngineEnv.ENTRY).path, a.last())
    }

    @Test fun argvHasNoProgramNameBecauseTheJniPrependsNode() {
        // libdshengine.so nativeStart pushes "node" as argv[0] itself (DSH native/engine-jni/dshengine.cc).
        val a = EngineEnv.argv(File("/e"))
        assertFalse(a.contains("node"))
        assertFalse(a.contains("--use-env-proxy"))
        assertTrue(EngineEnv.argv(File("/e"), proxy = true).contains("--use-env-proxy"))
    }

    @Test fun proxyEnvOnlyWithAProxyAndAlwaysBypassesLoopback() {
        assertTrue(EngineEnv.proxyEnv(null, 0, emptyList()).isEmpty())
        assertTrue(EngineEnv.proxyEnv("", 8080, emptyList()).isEmpty())
        val p = EngineEnv.proxyEnv("10.0.0.2", 3128, listOf("*.lan", "10.0.*"))
        assertEquals("http://10.0.0.2:3128", p["HTTPS_PROXY"])
        assertEquals("http://10.0.0.2:3128", p["http_proxy"])
        assertEquals("1", p["NODE_USE_ENV_PROXY"])
        val noProxy = p["NO_PROXY"]!!.split(",")
        assertTrue(noProxy.containsAll(listOf("*.lan", "10.0.*", "127.0.0.1", "localhost", "::1")))
        assertEquals(p["NO_PROXY"], p["no_proxy"])
    }

    @Test fun pemWrapsEachCertificate() {
        val pem = EngineEnv.pem(listOf(ByteArray(100) { it.toByte() }, byteArrayOf(1, 2, 3)))
        assertEquals(2, Regex("-----BEGIN CERTIFICATE-----").findAll(pem).count())
        assertEquals(2, Regex("-----END CERTIFICATE-----").findAll(pem).count())
        assertTrue(pem.lines().all { it.length <= 64 })
        val body = pem.lines().takeWhile { !it.startsWith("-----END") }.drop(1).joinToString("")
        assertTrue(Base64.getDecoder().decode(body).contentEquals(ByteArray(100) { it.toByte() }))
    }

    @Test fun binLinksPointAtNativeLibs() {
        val links = EngineEnv.binLinks(files, lib)
        assertEquals(File(lib, "librg.so"), links[File(files, "bin/rg")])
        assertEquals(File(lib, "libdshnode.so"), links[File(files, "bin/node")])
    }

    @Test fun ensureBinLinksReplacesStaleLinks() {
        val f = tmp.newFolder("files")
        val made = mutableListOf<Pair<String, String>>()
        File(f, "bin").mkdirs()
        File(f, "bin/rg").writeText("stale")
        EngineEnv.ensureBinLinks(f, lib) { t, l -> made += t to l }
        assertEquals(2, made.size)
        assertFalse(File(f, "bin/rg").exists())
        assertEquals(File(f, "bin/rg").path, made.first { it.first.endsWith("librg.so") }.second)
    }

    @Test fun personalityReachesTheEngine() {
        assertEquals("short", env()["DSH_ANDROID_PERSONALITY"])
        val warm = EngineEnv.env(files, cache, lib, "Europe/Istanbul", "tr-TR", "tok123", emptyMap(), personality = "warm")
        assertEquals("warm", warm["DSH_ANDROID_PERSONALITY"])
    }
}
