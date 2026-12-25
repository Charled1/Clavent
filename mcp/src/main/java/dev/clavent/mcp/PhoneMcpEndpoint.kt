package dev.clavent.mcp

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * F2: the engine is handed the phone-mcp URL and token only for a port this app actually bound.
 * KeepAliveService records the bound port in [FILE_NAME] (app-private files dir); at engine launch the
 * port is probed with an HMAC proof keyed by the credential the engine will present, so a squatter
 * listening on the recorded (or fixed) port learns nothing and cannot pass. Pure decision,[decide],
 * is unit tested; the probe itself never sends the token.
 */
object PhoneMcpEndpoint {
    const val FILE_NAME = "phone-mcp.port"
    const val PROBE_PATH = "/phone-mcp/probe"
    const val PROBE_HEADER = "X-Phone-Mcp-Probe"
    const val MAX_PORT = 65535
    const val NONCE_BYTES = 16
    const val PROBE_TIMEOUT_MS = 2000

    private val random = SecureRandom()

    /** The port to hand the engine, or null when the engine must get neither URL nor token. */
    fun decide(
        recordedPort: Int?,
        probeVerified: Boolean,
    ): Int? = if (probeVerified && recordedPort != null && recordedPort in 1..MAX_PORT) recordedPort else null

    fun urlFor(port: Int): String = "http://127.0.0.1:$port/mcp"

    /**
     * The client's probe proof (P-2): an HMAC over the nonce bound to the probed [port], so a
     * proof minted for one port never verifies at another — a relay squatting the recorded port
     * cannot replay the real listener's proof (which lives on a different port) past [probe].
     */
    fun proofHex(
        token: String,
        port: Int,
        nonce: String,
    ): String = hmacHex(token, "client:$port:$nonce")

    fun matches(
        token: String,
        port: Int,
        nonce: String,
        presented: String?,
    ): Boolean {
        if (token.isEmpty() || presented.isNullOrEmpty()) return false
        val expected = proofHex(token, port, nonce).toByteArray(Charsets.UTF_8)
        return MessageDigest.isEqual(expected, presented.toByteArray(Charsets.UTF_8))
    }

    /**
     * The server's half of the probe: an HMAC over a domain-separated, port-bound nonce only
     * the token holder can make.
     */
    fun serverProofHex(
        token: String,
        port: Int,
        nonce: String,
    ): String = hmacHex(token, "server:$port:$nonce")

    fun serverMatches(
        token: String,
        port: Int,
        nonce: String,
        presented: String?,
    ): Boolean {
        if (token.isEmpty() || presented.isNullOrEmpty()) return false
        val expected = serverProofHex(token, port, nonce).toByteArray(Charsets.UTF_8)
        return MessageDigest.isEqual(expected, presented.toByteArray(Charsets.UTF_8))
    }

    /** True only when the listener at [port] answers the probe for [token]; the token itself is never sent. */
    fun probe(
        port: Int,
        token: String,
        logError: (Throwable) -> Unit = {},
    ): Boolean {
        if (token.isEmpty() || port !in 1..MAX_PORT) return false
        val nonce = ByteArray(NONCE_BYTES).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }
        var conn: HttpURLConnection? = null
        return try {
            conn =
                (
                    URL("http://127.0.0.1:$port$PROBE_PATH?nonce=$nonce").openConnection() as HttpURLConnection
                ).apply {
                    requestMethod = "GET"
                    connectTimeout = PROBE_TIMEOUT_MS
                    readTimeout = PROBE_TIMEOUT_MS
                    setRequestProperty(PROBE_HEADER, proofHex(token, port, nonce))
                }
            // A blind 200 from a squatter is not enough: the reply must carry the server-side proof.
            val code = conn.responseCode
            val ok =
                code == HttpURLConnection.HTTP_OK &&
                    serverMatches(token, port, nonce, conn.getHeaderField(PROBE_HEADER))
            // Names why (status or proof), never the token: the engine log shows it when phone tools stay off.
            if (!ok) {
                val why = if (code == HttpURLConnection.HTTP_OK) "server proof mismatch" else "HTTP $code"
                logError(IllegalStateException(why))
            }
            ok
        } catch (e: IOException) {
            logError(e)
            false
        } catch (e: IllegalArgumentException) {
            logError(e)
            false
        } finally {
            conn?.disconnect()
        }
    }

    fun readPort(file: File): Int? {
        val text = runCatching { file.readText() }.getOrNull() ?: return null
        return text.trim().toIntOrNull()?.takeIf { it in 1..MAX_PORT }
    }

    /**
     * Records the bound port (unique tmp file + atomic rename, so a reader never sees a half-written
     * port and the target is never missing). The tmp name must be unique per call: a fixed name made
     * concurrent writers share one tmp file, and on Android's NIO a REPLACE_EXISTING move deletes the
     * target first and then renames, so the second writer could delete the first writer's port file
     * and fail its own rename (tmp already moved), leaving no port file at all.
     */
    fun writePort(
        file: File,
        port: Int,
        logError: (Throwable) -> Unit = {},
    ) {
        val dir = file.absoluteFile.parentFile ?: return
        dir.mkdirs()
        val tmp = runCatching { File.createTempFile("$FILE_NAME.", ".tmp", dir) }.getOrNull() ?: return
        try {
            tmp.writeText("$port\n")
            val unsupported = replaceAtomically(tmp, file)
            if (unsupported != null) {
                // The tmp is unique to this call and still exists, so this move's rename cannot fail
                // for a consumed source; only the brief reader-visibility window differs from atomic.
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: IOException) {
            tmp.delete()
            logError(e)
        }
    }

    fun clear(file: File) {
        runCatching { file.delete() }
    }
}

/**
 * rename(2) where the platform offers it (atomic replace, target never missing): the ATOMIC_MOVE
 * attempt behind [PhoneMcpEndpoint.writePort]. The exception is returned (not swallowed) on the
 * platforms that refuse it, so the caller falls back to a plain replace of its unique tmp file.
 */
private fun replaceAtomically(
    tmp: File,
    file: File,
): AtomicMoveNotSupportedException? {
    try {
        Files.move(
            tmp.toPath(),
            file.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING,
        )
        return null
    } catch (e: AtomicMoveNotSupportedException) {
        return e
    }
}

/** HMAC-SHA256 hex over [material] under [token]: the probe proofs' shared core (P-2). */
private fun hmacHex(
    token: String,
    material: String,
): String {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(token.toByteArray(Charsets.UTF_8), "HmacSHA256"))
    return mac.doFinal(material.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
