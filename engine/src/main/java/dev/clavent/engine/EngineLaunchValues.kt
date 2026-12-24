package dev.clavent.engine

import dev.clavent.mcp.RemoteMcpServer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Everything an engine start needs from the user's settings, supplied by the main process at the
 * moment of the start (P0-5). The `:engine` process must never read SharedPreferences itself:
 * each process caches them separately, so values changed (or merely still unflushed) in the UI
 * would read back stale there. The main process builds these from its own settings state and
 * hands them over the binder; secrets travel only in this object and the engine environment.
 */
@Serializable
data class EngineLaunchValues(
    val phoneMcpToken: String,
    val personality: String,
    val providers: List<Provider>,
    val keys: Map<String, String>,
    val mcpTokens: Map<String, String>,
    val remoteMcpServers: List<RemoteMcpServer>,
    /** The Hafif role route encoded with SessionRouteCodec (ROADMAP 3b-2), or null when unset. */
    val lightRoute: String? = null,
) {
    /** JSON form carried in the start binder call's Bundle. */
    fun toJson(): String = json.encodeToString(this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun fromJson(text: String): EngineLaunchValues = json.decodeFromString(serializer(), text)
    }
}

/** Source of launch values, consulted when values are read — never cached by callers. */
fun interface EngineLaunchValuesSource {
    fun values(): EngineLaunchValues
}

/**
 * Engine-side reader for launch values: every [read] asks the [source] again, so a value changed
 * in the main process after this reader was created is seen, not a copy cached at creation.
 */
class EngineLaunchReader(
    private val source: EngineLaunchValuesSource,
) {
    fun read(): EngineLaunchValues = source.values()
}
