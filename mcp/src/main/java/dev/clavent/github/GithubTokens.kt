package dev.clavent.github

import dev.clavent.settings.ProviderSecrets
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What a sign-in left behind (ADR-0129). Not a data class: its text form must never carry the token. */
@Serializable
class GithubToken(
    val access: String,
    /** Only for a token that ends by itself. */
    val refresh: String? = null,
    val endsAt: Long? = null,
    val login: String = "",
) {
    fun named(login: String) = GithubToken(access, refresh, endsAt, login)
}

/**
 * The GitHub sign-in's one place: the Keystore-encrypted [ProviderSecrets]. Its name stands outside `api_key.`, so no
 * service definition of the API vault, whatever its id and address, can ever have this token sent along.
 */
class GithubTokens(private val secrets: ProviderSecrets) {
    fun get(): GithubToken? = secrets.get(NAME)?.let { runCatching { Json.decodeFromString(GithubToken.serializer(), it) }.getOrNull() }

    /** Durable before returning: a renewed token has already ended the one before it. */
    fun put(token: GithubToken?) = secrets.putSync(NAME, token?.let { Json.encodeToString(GithubToken.serializer(), it) })

    companion object {
        const val NAME = "oauth.github"
    }
}
