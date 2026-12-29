package dev.clavent.mcp

import dev.clavent.runtime.LocalMcpUrls
import dev.clavent.runtime.McpUrls
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.URI
import java.util.UUID

@Serializable
data class RemoteMcpServer(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val kind: RemoteMcpKind = RemoteMcpKind.REMOTE,
    /** The name of the sign-in this server is reached with ([VaultRef]), never its token; null: its own key, or none. */
    val auth: String? = null,
) {
    /**
     * Why this server's URL is not acceptable any more, as last checked when the store loaded it.
     * Not serialized: the serialized form keeps the entry (and its on-disk `enabled` flag) so a
     * saved server is never dropped from disk just because validation tightened. Entries with a
     * reason are exposed by [RemoteMcpStore] with `enabled = false` and are never connected to.
     */
    var invalidReason: String? = null
}

class RemoteMcpStore(dir: File) {
    private val file = File(dir, "remote-mcp.json")
    private val backup = File(dir, "remote-mcp.json.bak")
    private val json = Json { ignoreUnknownKeys = true }
    private val loaded = runCatching { read() }

    /** Servers exactly as stored on disk; invalid entries stay here so saves preserve them. */
    private var stored: List<RemoteMcpServer> = loaded.getOrDefault(emptyList())

    /** The exposed view: invalid saved servers are present but disabled, so never connected to. */
    private val _servers =
        MutableStateFlow(
            stored.map { server ->
                if (server.invalidReason == null) {
                    server
                } else {
                    server.copy(enabled = false).also { it.invalidReason = server.invalidReason }
                }
            },
        )
    val servers: StateFlow<List<RemoteMcpServer>> = _servers

    @Synchronized
    fun upsert(server: RemoteMcpServer): RemoteMcpServer? {
        ensureReadable()
        val clean =
            server.copy(
                id =
                    server.id.filter {
                        it.isLetterOrDigit() || it == '-' || it == '_'
                    }.lowercase().take(48).ifBlank { UUID.randomUUID().toString().take(8) },
                name = server.name.trim().take(80).ifBlank { server.id },
                url = server.url.trim(),
            )
        if (invalidReason(clean) != null) return null
        val next = (stored.filterNot { it.id == clean.id } + clean).sortedBy { it.name.lowercase() }
        save(next)
        return clean
    }

    @Synchronized
    fun delete(id: String): Boolean {
        ensureReadable()
        val next = stored.filterNot { it.id == id }
        if (next.size == stored.size) return false
        save(next)
        return true
    }

    @Synchronized
    fun setEnabled(
        id: String,
        enabled: Boolean,
    ) {
        ensureReadable()
        save(
            stored.map { server ->
                if (server.id == id) {
                    server.copy(enabled = enabled).also { it.invalidReason = server.invalidReason }
                } else {
                    server
                }
            },
        )
    }

    fun all(): List<RemoteMcpServer> = _servers.value

    private fun read(): List<RemoteMcpServer> {
        if (!file.exists()) return emptyList()
        return try {
            decode(file)
        } catch (primary: Exception) {
            if (!backup.exists()) throw IllegalStateException("remote MCP store is unreadable", primary)
            try {
                decode(backup).also { writeAtomic(file, json.encodeToString(it)) }
            } catch (secondary: Exception) {
                throw IllegalStateException("remote MCP store and backup are unreadable", secondary)
            }
        }
    }

    private fun decode(file: File): List<RemoteMcpServer> =
        json.decodeFromString<List<RemoteMcpServer>>(file.readText())
            .filter { it.id.isNotBlank() }
            .map { it.also { entry -> entry.invalidReason = invalidReason(entry) } }
            .sortedBy { it.name.lowercase() }

    /**
     * The user-configured entry rule, by kind: REMOTE is [McpUrls.validate] with literal private IPs
     * allowed (a LAN bridge the user typed), never loopback. LOCAL (Termux) is
     * [LocalMcpUrls.validateLocal]: canonical loopback only, explicit port and path — plain http is
     * allowed there because the traffic cannot leave this phone. No query/fragment either way.
     * Hostnames still resolve strictly for REMOTE, so an entry whose hostname now resolves private
     * is marked invalid here (kept on disk, but not usable).
     */
    private fun invalidReason(server: RemoteMcpServer): String? {
        val uri = runCatching { URI(server.url) }.getOrNull()
        return when {
            uri == null -> "invalid MCP URL: cannot parse"
            uri.rawQuery != null -> "invalid MCP URL: query parameters are not allowed"
            uri.rawFragment != null -> "invalid MCP URL: fragments are not allowed"
            server.kind == RemoteMcpKind.LOCAL -> LocalMcpUrls.validateLocal(server.url)
            else -> McpUrls.validate(server.url, allowLiteralPrivate = true)
        }
    }

    private fun save(servers: List<RemoteMcpServer>) {
        val bounded = servers.take(50)
        val encoded = json.encodeToString(bounded)
        writeAtomic(file, encoded)
        runCatching { writeAtomic(backup, encoded) }
        stored = bounded
        _servers.value =
            bounded.map { server ->
                if (server.invalidReason == null) {
                    server
                } else {
                    server.copy(enabled = false).also { it.invalidReason = server.invalidReason }
                }
            }
    }

    private fun writeAtomic(
        target: File,
        text: String,
    ) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, ".${target.name}.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    private fun ensureReadable() {
        loaded.exceptionOrNull()?.let { throw it }
    }
}

/** REMOTE: a server the user reached over the network. LOCAL: loopback only (Termux on this phone). */
enum class RemoteMcpKind { REMOTE, LOCAL }
