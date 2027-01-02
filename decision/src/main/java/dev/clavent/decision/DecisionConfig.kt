package dev.clavent.decision

import dev.clavent.engine.ProviderCatalog
import dev.clavent.engine.ProviderSpec
import dev.clavent.settings.ProviderSecrets
import kotlinx.serialization.Serializable
import java.net.InetAddress
import java.net.URI

enum class DecisionService { TYPESAFE, OPENROUTER, CUSTOM_SYSTEM_ONE, CHAT_MODEL }

/** The decisions of spec 2026-11-27-decision-model-design §5.2 plus saved-route choice (İş 4b, D5), each behind its own switch. */
enum class Decision { FILTER, SCREEN_STATE, DESCRIBED_TAP, INTENT, ROUTES, CHAIN }

/** Settings → Models → Decision model. Off by default; turning it on turns every decision on (spec §5.3). */
@Serializable
data class DecisionConfig(
    val enabled: Boolean = false,
    val service: DecisionService = DecisionService.TYPESAFE,
    val customUrl: String = "",
    /** "" = the service default. */
    val systemOneModel: String = "",
    val chatProvider: String = "",
    val chatModel: String = "",
    val filter: Boolean = true,
    val screenState: Boolean = true,
    val describedTap: Boolean = true,
    val intent: Boolean = true,
    val routes: Boolean = true,
    /** The second screen's chain inside a series of steps; stays off until it passed its bar on a phone. */
    val chain: Boolean = false,
)

fun DecisionConfig.on(d: Decision): Boolean =
    enabled &&
        when (d) {
            Decision.FILTER -> filter
            Decision.SCREEN_STATE -> screenState
            Decision.DESCRIBED_TAP -> describedTap
            Decision.INTENT -> intent
            Decision.ROUTES -> routes
            Decision.CHAIN -> chain
        }

const val TYPESAFE_URL = "https://api.typesafe.ai/v1/systemone"
const val TYPESAFE_MODEL = "jev-latest"
const val OPENROUTER_URL = "https://openrouter.ai/api/v1/systemone"
const val OPENROUTER_MODEL = "typesafe/jev-1.14"

/** The connector for [c], or null when it is off or cannot work (missing key, unsafe address, unknown provider). */
fun deciderFor(
    c: DecisionConfig,
    secrets: ProviderSecrets,
    providers: List<ProviderSpec>,
): Decider? {
    if (!c.enabled) return null

    fun model(default: String) = c.systemOneModel.trim().ifEmpty { default }
    return when (c.service) {
        DecisionService.TYPESAFE ->
            secrets.get(ProviderSecrets.JEV_KEY)?.takeIf(String::isNotBlank)?.let { SystemOneDecider(TYPESAFE_URL, model(TYPESAFE_MODEL), it) }
        DecisionService.OPENROUTER ->
            secrets.get(ProviderSecrets.DECISION_OPENROUTER_KEY)?.takeIf(String::isNotBlank)?.let {
                SystemOneDecider(OPENROUTER_URL, model(OPENROUTER_MODEL), it)
            }
        DecisionService.CUSTOM_SYSTEM_ONE -> {
            val url = c.customUrl.trim()
            if (!safeUrl(url)) return null
            SystemOneDecider(url, model(TYPESAFE_MODEL), secrets.get(ProviderSecrets.DECISION_CUSTOM_KEY)?.takeIf(String::isNotBlank))
        }
        DecisionService.CHAT_MODEL -> {
            val spec = providers.firstOrNull { it.id == c.chatProvider } ?: return null
            if (c.chatModel.isBlank()) return null
            val key = secrets.get(ProviderCatalog.keyName(spec.id))?.takeIf(String::isNotBlank)
            if (spec.requiresKey && key == null) return null
            ChatDecider(spec.api, spec.baseUrl, c.chatModel, key)
        }
    }
}

/** https anywhere; plain http only to this device or the local network (screen text must not cross the internet unencrypted). */
internal fun safeUrl(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    val host = uri.host?.takeIf(String::isNotBlank) ?: return false
    return when (uri.scheme) {
        "https" -> true
        "http" -> host == "localhost" || host.endsWith(".local") || isPrivateLiteral(host)
        else -> false
    }
}

private fun isPrivateLiteral(host: String): Boolean {
    // Only IP literals: a name would need DNS here, and a name can resolve anywhere.
    if (!host.all { it.isDigit() || it == '.' || it == ':' || it in 'a'..'f' || it in 'A'..'F' || it == '[' || it == ']' }) return false
    val addr = runCatching { InetAddress.getByName(host.trim('[', ']')) }.getOrNull() ?: return false
    return addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress
}
