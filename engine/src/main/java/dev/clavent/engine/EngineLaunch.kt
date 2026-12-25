// Adapted from dsh-android: app/src/main/java/io/github/jackwener/dsh/core/engine/EngineService.kt
// and docs/ENGINE-CONTRACT.md section 1.
// DSH_REF 283a6eafeba171f744951c0d4f3182e47f8f197f
// Licensed under the Apache License, Version 2.0 (http://www.apache.org/licenses/LICENSE-2.0).
// Modified: shared by the chat engine (EngineService, `:engine`) and the task engine (TaskEngineLauncher).
package dev.clavent.engine

import android.content.Context
import android.net.ConnectivityManager
import android.system.Os
import android.util.Log
import dev.clavent.diag.DiagLog
import dev.clavent.mcp.PhoneMcpEndpoint
import dev.clavent.mcp.PhoneMcpWait
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.Locale
import java.util.TimeZone

/**
 * Provider definitions and keys for an engine start (G2/A1 seam): the app supplies its
 * DshProviders (:settings cannot be a dependency of :engine — settings depends on engine).
 */
interface EngineProviders {
    fun engineProviders(): List<Provider>

    fun keys(): Map<String, String>
}

/** What every dsh engine start does before Node runs, whichever process hosts it. */
object EngineLaunch {
    private const val TAG = "EngineLaunch"

    /**
     * The unpacked engine, its environment (holds secrets: never log it), whether a proxy is set and
     * whether the engine was handed the verified phone-mcp endpoint (F2 probe passed in [prepare]).
     */
    class Prepared(val engineDir: File, val env: Map<String, String>, val proxy: Boolean, val phoneMcpVerified: Boolean)

    /**
     * Serialized install (EngineInstaller's file + JVM lock) and — still under the lock — `files/bin` links, every
     * non-app DSH_HOME config layer removed and the app layer rewritten, so nothing on disk can loosen the gate.
     */
    fun prepare(
        context: Context,
        reader: EngineLaunchReader,
    ): Prepared {
        // P0-5: values come from the hosting process through the reader (consulted now, at launch);
        // this process never reads SharedPreferences itself.
        val values = reader.read()
        val filesDir = context.filesDir
        val nativeLibDir = File(context.applicationInfo.nativeLibraryDir)
        val dshHome = File(filesDir, "dsh-home")
        val phoneMcpToken = values.phoneMcpToken
        // F2 (ADR-0065): hand the engine a phone endpoint only when this app bound the recorded port and the
        // listener proves knowledge of the credential (probe) — never to a squatter on a fixed port.
        // The app process binds the server while this one starts: wait for it rather than lose phone tools.
        val portFile = File(filesDir, PhoneMcpEndpoint.FILE_NAME)
        var lastError: String? = null
        val verifiedPort =
            PhoneMcpWait.awaitVerified(
                readPort = { PhoneMcpEndpoint.readPort(portFile) },
                probe = { port ->
                    PhoneMcpEndpoint.probe(port, phoneMcpToken) { lastError = it.message ?: it.javaClass.simpleName }
                },
            )
        if (verifiedPort == null) {
            val recordedPort = PhoneMcpEndpoint.readPort(portFile)
            val msg =
                "phone-mcp endpoint not verified (recorded port=${recordedPort ?: "none"}, " +
                    "last error=${lastError ?: "none"}); engine starts without phone tools and no token is handed out"
            Log.e(TAG, msg)
            DiagLog.error("engine", msg)
        }
        val engineDir =
            EngineInstaller({ context.assets.open(it) }, filesDir, EngineFiles.ESSENTIALS).installExclusive {
                // Stitch 42: the template store lives beside the layer it feeds; reading it here (main
                // process writes, engine process reads at start, like the port file) makes edited
                // templates apply from the next engine launch.
                val templates = SubagentTemplateStore.allIn(filesDir)
                EngineHome.prepare(
                    dshHome,
                    AppLayerPatch.render(
                        values.providers,
                        verifiedPort?.let { PhoneMcpEndpoint.urlFor(it) },
                        values.remoteMcpServers,
                        keyed = values.mcpTokens.keys, lightRoute = SessionRouteCodec.decode(values.lightRoute),
                    ) + AppLayerPatch.subagentTemplatesPatch(templates),
                )
                // Both engines relink files/bin at start; under the lock so the delete + symlink pairs never interleave.
                EngineEnv.ensureBinLinks(filesDir, nativeLibDir) { target, link -> Os.symlink(target, link) }
            }
        val proxy = systemProxy(context)
        EngineKnowledge.install(
            File(filesDir, "home"),
            context.assets.list("knowledge").orEmpty().toList(),
        ) { context.assets.open("knowledge/$it") }
        val env =
            EngineEnv.env(
                filesDir = filesDir,
                cacheDir = context.cacheDir,
                nativeLibDir = nativeLibDir,
                tz = TimeZone.getDefault().id,
                locale = Locale.getDefault().toLanguageTag(),
                phoneMcpToken = if (verifiedPort != null) phoneMcpToken else "",
                keys = values.keys,
                mcpTokens = values.mcpTokens,
                personality = values.personality,
                appVersion = versionName(context),
            ) + proxy + mapOf("DSH_ANDROID_PACKAGE" to context.packageName) + caCerts(filesDir)
        check(env.getValue("DSH_HOME") == dshHome.path) { "DSH_HOME moved" }
        listOfNotNull(env["TMPDIR"], env["HOME"]).forEach { File(it).mkdirs() }
        return Prepared(engineDir, env, proxy.isNotEmpty(), phoneMcpVerified = verifiedPort != null)
    }

    private fun versionName(context: Context): String = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()

    /** Android's default proxy (Wi-Fi / VPN / global), else the JVM properties; PAC proxies are not applied. */
    private fun systemProxy(context: Context): Map<String, String> {
        val info = runCatching { context.getSystemService(ConnectivityManager::class.java).defaultProxy }.getOrNull()
        if (info != null && info.host != null && info.port > 0) {
            return EngineEnv.proxyEnv(info.host, info.port, info.exclusionList?.toList().orEmpty())
        }
        val host = System.getProperty("https.proxyHost") ?: System.getProperty("http.proxyHost")
        val port = (System.getProperty("https.proxyPort") ?: System.getProperty("http.proxyPort"))?.toIntOrNull() ?: 0
        val exclusions = System.getProperty("http.nonProxyHosts")?.split('|').orEmpty()
        return EngineEnv.proxyEnv(host, port, exclusions)
    }

    /** `AndroidCAStore` (system CAs the user did not disable, plus user-installed ones) as PEM; rewritten only on change. */
    private fun caCerts(filesDir: File): Map<String, String> {
        val pem =
            runCatching {
                val store = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
                EngineEnv.pem(store.aliases().toList().mapNotNull { (store.getCertificate(it) as? X509Certificate)?.encoded })
            }.onFailure { Log.w(TAG, "CA export failed", it) }.getOrNull() ?: return emptyMap()
        val file = File(filesDir, "certs/android-ca.pem")
        synchronized(this) {
            if (!file.exists() || file.readText() != pem) {
                file.parentFile!!.mkdirs()
                val tmp = File.createTempFile(".android-ca", ".tmp", file.parentFile)
                tmp.writeText(pem)
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
        return mapOf("NODE_EXTRA_CA_CERTS" to file.path)
    }
}
