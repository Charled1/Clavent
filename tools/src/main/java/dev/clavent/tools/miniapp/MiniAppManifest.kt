package dev.clavent.tools.miniapp

import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.runtime.McpUrls
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * manifest.json of a mini app (ADR-0061): the agent writes it in the workspace source folder and
 * [MiniAppInstaller.prepareInstall] validates it before anything is copied under files/apps/<id>/.
 */
@Serializable
data class MiniAppManifest(
    val id: String,
    val name: String,
    val version: String,
    /** One-line description shown under the app's name on the apps screen; blank on legacy manifests. */
    val description: String = "",
    /** Glyph key ([MiniAppManifests.ICON_KEYS]) of the app's tile; blank on legacy manifests. */
    val icon: String = "",
    val tools: List<String> = emptyList(),
    val network: MiniAppNetwork? = null,
)

@Serializable
data class MiniAppNetwork(val hosts: List<String> = emptyList())

/** A user-fixable rejection (bad manifest, quota, missing file); message is shown to the agent. */
class MiniAppRejection(message: String, cause: Throwable? = null) : Exception(message, cause)

object MiniAppManifests {
    const val MAX_HOSTS = 10
    const val MAX_NAME_CHARS = 100
    const val MAX_DESCRIPTION_CHARS = 120

    /** Glyph keys a manifest may declare for its tile (the app maps each key to its own icon set). */
    val ICON_KEYS: Set<String> =
        setOf(
            "wallet", "candles", "chart", "heart", "ball", "database", "droplet", "exchange",
            "list", "notebook", "receipt", "clock", "calendar", "bolt", "grid", "globe",
            "shield", "bulb", "camera", "image", "document", "chat", "check", "sparkles",
            "layers", "pin", "bell", "moon", "person", "folder",
        )

    private const val MIN_ID_CHARS = 2
    private const val MAX_ID_CHARS = 32
    private const val INTERNAL_GROUP = "internal"

    private val ID_REGEX = Regex("^[a-z][a-z0-9]*(-[a-z0-9]+)*$")
    private val VERSION_REGEX = Regex("^\\d+\\.\\d+\\.\\d+(-[0-9A-Za-z.-]+)?$")

    private val json = Json { ignoreUnknownKeys = false }
    private val prettyJson = Json { prettyPrint = true }

    fun parse(text: String): MiniAppManifest =
        try {
            json.decodeFromString(text)
        } catch (e: SerializationException) {
            throw MiniAppRejection("invalid manifest.json: ${e.message}", e)
        }

    fun encode(manifest: MiniAppManifest): String = prettyJson.encodeToString(manifest)

    fun validId(id: String): Boolean = id.length in MIN_ID_CHARS..MAX_ID_CHARS && ID_REGEX.matches(id)

    fun validVersion(version: String): Boolean = VERSION_REGEX.matches(version)

    /** Description trimmed, icon key lowercased, hosts lowercased, tools and hosts deduped. */
    fun normalized(manifest: MiniAppManifest): MiniAppManifest =
        manifest.copy(
            description = manifest.description.trim(),
            icon = manifest.icon.trim().lowercase(),
            tools = manifest.tools.distinct(),
            network =
                manifest.network?.let { network ->
                    network.copy(hosts = network.hosts.map { it.lowercase() }.distinct())
                },
        )

    /** Null when the manifest may be installed; otherwise the first rejection reason. */
    fun validate(
        manifest: MiniAppManifest,
        lookup: (String) -> PhoneTool?,
        resolver: McpUrls.HostResolver,
    ): String? {
        var error: String? =
            when {
                !validId(manifest.id) ->
                    "invalid mini app id '${manifest.id}' (lowercase letters, digits and single " +
                        "hyphens, $MIN_ID_CHARS-$MAX_ID_CHARS characters)"
                manifest.name.isBlank() -> "manifest name is blank"
                manifest.name.length > MAX_NAME_CHARS -> "manifest name exceeds $MAX_NAME_CHARS characters"
                !validVersion(manifest.version) ->
                    "invalid manifest version '${manifest.version}' (expected three numeric parts, e.g. 1.2.3)"
                manifest.description.trim().length > MAX_DESCRIPTION_CHARS ->
                    "manifest description exceeds $MAX_DESCRIPTION_CHARS characters"
                manifest.icon.trim().lowercase().let { it.isNotEmpty() && it !in ICON_KEYS } ->
                    "unknown manifest icon '${manifest.icon.trim()}'; " +
                        "use one of: ${ICON_KEYS.sorted().joinToString(", ")}"
                else -> null
            }
        if (error == null) error = toolsRejection(manifest.tools, lookup)
        if (error == null) error = MiniAppHosts.rejectionAll(manifest.network?.hosts.orEmpty(), resolver)
        return error
    }

    private fun toolsRejection(
        tools: List<String>,
        lookup: (String) -> PhoneTool?,
    ): String? =
        tools.distinct().firstNotNullOfOrNull { name ->
            val tool = lookup(name)
            when {
                tool == null ->
                    "unknown tool '$name' in manifest tools; use tool_catalog for real tool names"
                tool.risk == Risk.DANGEROUS ->
                    "tool '$name' in manifest tools is DANGEROUS and may not be called by a mini app"
                tool.group == INTERNAL_GROUP ->
                    "tool '$name' in manifest tools is in the internal group and may not be called by a mini app"
                else -> null
            }
        }
}

/**
 * The network host allow-list of ADR-0061 Karar 4: at most [MiniAppManifests.MAX_HOSTS] exact
 * public hostnames, https only (bare hosts, no scheme/port/path), no wildcard, no IP literal, no
 * localhost/private/.local names. Resolution reuses [McpUrls] with its strict default, so a
 * hostname that answers with a non-public address is refused too. IP-literal spellings are caught
 * here because [McpUrls] accepts public literals, which a manifest may never declare.
 */
object MiniAppHosts {
    private const val MAX_HOST_CHARS = 253

    private val LABEL_REGEX = Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$")

    fun rejectionAll(
        hosts: List<String>,
        resolver: McpUrls.HostResolver,
    ): String? =
        if (hosts.size > MiniAppManifests.MAX_HOSTS) {
            "manifest network declares ${hosts.size} hosts (at most ${MiniAppManifests.MAX_HOSTS})"
        } else {
            hosts.firstNotNullOfOrNull { hostRejection(it, resolver) }
        }

    /** Null when [raw] is an acceptable declared host; otherwise the reason, naming the host. */
    fun hostRejection(
        raw: String,
        resolver: McpUrls.HostResolver,
    ): String? {
        val host = raw.lowercase()
        return when {
            raw.isBlank() || raw != raw.trim() ->
                "network host '$raw' must be an exact hostname without surrounding spaces"
            '*' in raw -> "network host '$raw' uses a wildcard; exact hostnames only"
            !exactHostname(host) ->
                "network host '$raw' must be an exact hostname (no scheme, port, path or IP literal)"
            host.endsWith(".localhost") ->
                "network host '$raw' is a loopback name"
            host.endsWith(".local") ->
                "network host '$raw' ends in .local; mDNS names are not allowed"
            looksNumericHost(host) ->
                "network host '$raw' is an IP literal; hostnames only"
            else -> McpUrls.validate("https://$host", resolver)?.let { "network host '$raw': $it" }
        }
    }

    private fun exactHostname(host: String): Boolean {
        val labels = host.split('.')
        return host.length <= MAX_HOST_CHARS &&
            labels.size >= 2 &&
            labels.all { LABEL_REGEX.matches(it) } &&
            labels.last().any { it.isLetter() }
    }

    /** Same numeric-host spelling rule as McpUrls (decimal/hex/octal, dotted or single number). */
    private fun looksNumericHost(host: String): Boolean =
        host.isNotEmpty() && host[0].isDigit() && host.all { it.isDigit() || it in 'a'..'f' || it == 'x' || it == '.' }
}
