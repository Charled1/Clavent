// Adapted from dsh-android: app/src/main/java/io/github/jackwener/dsh/core/engine/EngineRuntimeEnv.kt
// and docs/ENGINE-CONTRACT.md section 1.
// DSH_REF 283a6eafeba171f744951c0d4f3182e47f8f197f
// Licensed under the Apache License, Version 2.0 (http://www.apache.org/licenses/LICENSE-2.0).
package dev.clavent.engine

import dev.clavent.mcp.mcpTokenEnvName
import dev.clavent.policy.DshApprovals
import java.io.File
import java.nio.file.Files
import java.util.Base64

/** Process environment and argv of the dsh engine (`node::Start`). Pure: no Android types. */
object EngineEnv {
    const val NODE_OPTIONS_VALUE = "--max-old-space-size=768"
    const val ENTRY = "node_modules/@dsh-android/bundle-android/main.mjs"
    const val PRELOAD = "node_modules/@dsh-android/bundle-android/android-env.cjs"

    /** `DSH_ANDROID_KEY_<ID>`: id upper-cased, non-alphanumerics become `_`. */
    fun keyEnvName(providerId: String): String = "DSH_ANDROID_KEY_" + providerId.uppercase().replace(Regex("[^A-Z0-9]"), "_")

    /** Secrets (provider keys, phone token) live only in these values; never log the map. */
    fun env(
        filesDir: File,
        cacheDir: File,
        nativeLibDir: File,
        tz: String,
        locale: String,
        phoneMcpToken: String,
        keys: Map<String, String>,
        /** Remote MCP server id → key (İş 5). */
        mcpTokens: Map<String, String> = emptyMap(),
        /** Tasarım 5 · Kişilik: short (default) / warm / detailed; plugin-guard turns it into one tone line. */
        personality: String = "short",
        /** The record of the agent's work names the version that did it (ADR-0084). */
        appVersion: String = "",
    ): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        out["DSH_HOME"] = File(filesDir, "dsh-home").path
        out["HOME"] = File(filesDir, "home").path
        out["TMPDIR"] = File(cacheDir, "tmp").path
        out["SHELL"] = "/system/bin/sh"
        out["PATH"] = File(filesDir, "bin").path + ":/system/bin:/system/xbin"
        out["DSH_NODE_BIN"] = File(nativeLibDir, "libdshnode.so").path
        out["DSH_NATIVE_DIR"] = nativeLibDir.path
        out["DSH_ANDROID_LOCALE"] = locale
        out["DSH_ANDROID_PERSONALITY"] = personality
        if (appVersion.isNotBlank()) out["DSH_ANDROID_APP_VERSION"] = appVersion
        out["TZ"] = tz
        out["DSH_ANDROID_TZ"] = tz
        out["NODE_COMPILE_CACHE"] = File(cacheDir, "node-compile-cache").path
        out["NODE_OPTIONS"] = NODE_OPTIONS_VALUE
        out["DSH_TELEMETRY_DISABLED"] = "1"
        // F2 (ADR-0065): no verified phone-mcp endpoint (blank token), no credential handed to the engine at all.
        if (phoneMcpToken.isNotBlank()) out["DSH_MCP_PHONE_AUTHORIZATION"] = "Bearer $phoneMcpToken"
        // Token holders plugin-guard refuses to read or write inside the engine (reads never reach the app).
        out["DSH_ANDROID_PROTECTED_PATHS"] = DshApprovals.protectedPaths(filesDir.path).joinToString(":")
        keys.forEach { (id, value) -> out[keyEnvName(id)] = value }
        mcpTokens.forEach { (id, token) -> out[mcpTokenEnvName(id)] = "Bearer $token" }
        return out
    }

    /**
     * Node args before the script, without a program name: libdshengine.so's nativeStart pushes "node" as argv[0]
     * itself (DSH native/engine-jni/dshengine.cc), so a name here would become the script path. Zygote-forked
     * processes run with AT_SECURE=1, so Node ignores NODE_OPTIONS (and NODE_USE_ENV_PROXY); the flags are repeated here.
     */
    fun argv(
        engineDir: File,
        proxy: Boolean = false,
    ): List<String> =
        buildList {
            add("--expose-internals")
            add(NODE_OPTIONS_VALUE)
            if (proxy) add("--use-env-proxy")
            addAll(listOf("--require", File(engineDir, PRELOAD).path, File(engineDir, ENTRY).path))
        }

    /**
     * Proxy variables (ENGINE-CONTRACT section 1) for Android's default proxy; empty without one. Loopback always
     * bypasses it: the phone MCP server listens on 127.0.0.1.
     */
    fun proxyEnv(
        host: String?,
        port: Int,
        exclusions: List<String>,
    ): Map<String, String> {
        if (host.isNullOrBlank() || port <= 0) return emptyMap()
        val url = "http://$host:$port"
        val noProxy = (exclusions.map { it.trim() }.filter { it.isNotEmpty() } + LOOPBACK).distinct().joinToString(",")
        return linkedMapOf(
            "HTTP_PROXY" to url,
            "HTTPS_PROXY" to url,
            "http_proxy" to url,
            "https_proxy" to url,
            "NO_PROXY" to noProxy,
            "no_proxy" to noProxy,
            "NODE_USE_ENV_PROXY" to "1",
        )
    }

    private val LOOPBACK = listOf("localhost", "127.0.0.1", "::1")

    /** DER certificates as one PEM bundle (NODE_EXTRA_CA_CERTS). */
    fun pem(certs: List<ByteArray>): String {
        val enc = Base64.getMimeEncoder(64, "\n".toByteArray())
        return certs.joinToString("") { "-----BEGIN CERTIFICATE-----\n${enc.encodeToString(it)}\n-----END CERTIFICATE-----\n" }
    }

    /** link to target: the PATH entries the engine's children resolve `rg` and `node` through. */
    fun binLinks(
        filesDir: File,
        nativeLibDir: File,
    ): Map<File, File> =
        mapOf(
            File(filesDir, "bin/rg") to File(nativeLibDir, "librg.so"),
            File(filesDir, "bin/node") to File(nativeLibDir, "libdshnode.so"),
        )

    /** Creates or refreshes [binLinks]; [symlink] is `Os.symlink` at runtime. */
    fun ensureBinLinks(
        filesDir: File,
        nativeLibDir: File,
        symlink: (target: String, link: String) -> Unit,
    ) {
        File(filesDir, "bin").mkdirs()
        binLinks(filesDir, nativeLibDir).forEach { (link, target) ->
            if (link.exists() || Files.isSymbolicLink(link.toPath())) link.delete()
            symlink(target.path, link.path)
        }
    }
}
