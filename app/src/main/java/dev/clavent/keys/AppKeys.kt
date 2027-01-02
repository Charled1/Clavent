package dev.clavent.keys

import androidx.annotation.StringRes
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.apivault.AuthStyle
import dev.clavent.apivault.androidApiVault
import dev.clavent.engine.ModelCheckFailure
import dev.clavent.engine.ModelCheckResult
import dev.clavent.engine.ModelDiscovery
import dev.clavent.futures.FuturesEnv
import dev.clavent.futures.KeyCheck
import dev.clavent.futures.KeyStatus
import dev.clavent.futures.SecretShape
import dev.clavent.futures.secretShape
import dev.clavent.keepalive.mediaProviders
import dev.clavent.sports.lacksKey
import dev.clavent.tools.keys.KeyPlace
import dev.clavent.tools.keys.KeyPlaces
import dev.clavent.tools.media.MediaProvider
import dev.clavent.ui.futures.DEMO_URL
import dev.clavent.ui.futures.REAL_URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URI

internal const val BINANCE = "binance"
internal const val BINANCE_DEMO = "binance_demo"
internal const val MAIL = "mail"
internal const val OF_MODEL = "model."
internal const val OF_SERVICE = "service."
private const val FOOTBALL = OF_SERVICE + "live-football-api"

/** Why a key was not kept. Nothing of it is left anywhere. [atBinance]: the fix is on Binance's own page. */
internal data class KeyTrouble(
    @param:StringRes val title: Int,
    @param:StringRes val text: Int,
    val atBinance: Boolean = false,
)

/** What Binance says about a key before it is kept; null = it may be kept. [read] null = Binance did not answer. */
internal fun binanceTrouble(
    secret: String,
    read: () -> KeyStatus?,
): KeyTrouble? {
    when (secretShape(secret)) {
        SecretShape.HMAC -> Unit
        SecretShape.PRIVATE_KEY -> return KeyTrouble(R.string.key_card_no, R.string.key_card_pem, atBinance = true)
        SecretShape.OTHER -> return KeyTrouble(R.string.key_card_no, R.string.key_card_shape)
    }
    val status = read() ?: return KeyTrouble(R.string.key_card_silent, R.string.key_card_silent_text)
    return when (status.check) {
        KeyCheck.Ok, KeyCheck.SkippedOnTestnet -> null
        KeyCheck.WithdrawEnabled -> KeyTrouble(R.string.key_card_withdraw, R.string.key_card_withdraw_text, atBinance = true)
        KeyCheck.FuturesDisabled -> KeyTrouble(R.string.key_card_no_futures, R.string.key_card_no_futures_text, atBinance = true)
        KeyCheck.Invalid -> KeyTrouble(R.string.key_card_no, R.string.key_card_refused, atBinance = true)
    }
}

/** The place a media call waits for: the named service, or the one that could do it when none has a key. */
internal fun mediaMissing(
    all: List<MediaProvider>,
    named: String?,
    able: (MediaProvider) -> Boolean,
): MediaProvider? =
    when {
        named != null -> all.firstOrNull { it.id == named }?.takeIf { it.key.isNullOrBlank() }
        all.any { !it.key.isNullOrBlank() } -> null
        else -> all.firstOrNull(able)
    }

/** ADR-0155: the places the app keeps keys for, and the one way a key from the chat's card gets there. */
internal class AppKeys(private val app: ClaventApp) : KeyPlaces {
    private val vault by lazy { androidApiVault(app, app.secrets) }

    override suspend fun all(): List<KeyPlace> =
        withContext(Dispatchers.IO) {
            listOf(binance(FuturesEnv.REAL), binance(FuturesEnv.DEMO), KeyPlace(MAIL, app.getString(R.string.key_place_mail), app.mail.load().isNotEmpty())) +
                app.dshProviders.catalog().definitions().filter { it.requiresKey }.map { KeyPlace(OF_MODEL + it.id, it.displayName, app.dshProviders.hasKey(it.id)) } +
                vault.services().filterNot { it.auth is AuthStyle.None }.map { KeyPlace(OF_SERVICE + it.id, it.name, vault.keyPresent(it.id)) }
        }

    suspend fun place(id: String): KeyPlace? = all().firstOrNull { it.id == id }

    private fun binance(env: FuturesEnv): KeyPlace =
        KeyPlace(
            if (env == FuturesEnv.REAL) BINANCE else BINANCE_DEMO,
            app.getString(if (env == FuturesEnv.REAL) R.string.key_place_binance else R.string.key_place_binance_demo),
            app.futuresSettings.hasCredentials(env),
        )

    override suspend fun missing(
        tool: String,
        args: JsonObject,
    ): KeyPlace? {
        fun word(key: String) = (args[key] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
        return when {
            tool == "futures_account" -> binance(app.futuresSettings.activeEnv).takeUnless { it.has }
            tool == "media_generate_image" -> media(word("provider")) { it.imageModels.isNotEmpty() }
            tool == "media_generate_video" -> media(word("provider")) { it.videoModels.isNotEmpty() }
            tool == "media_end_save" -> word("provider")?.let { id -> media(id) { false } }
            tool.startsWith("mail_") -> place(MAIL)?.takeUnless { it.has }
            tool == "api_call" -> word("service")?.let { place(OF_SERVICE + it) }?.takeUnless { it.has }
            tool in SPORTS && app.sports.lacksKey() -> place(FOOTBALL)?.takeUnless { it.has }
            else -> null
        }
    }

    private fun media(
        named: String?,
        able: (MediaProvider) -> Boolean,
    ): KeyPlace? = mediaMissing(app.dshProviders.mediaProviders(), named, able)?.let { KeyPlace(OF_MODEL + it.id, it.displayName, false) }

    /** The address a key of [place] is sent to, for the user to see before it is given. */
    fun host(place: String): String? {
        val url =
            when {
                place.startsWith(OF_MODEL) -> app.dshProviders.catalog().definitions().firstOrNull { it.id == place.removePrefix(OF_MODEL) }?.baseUrl
                place.startsWith(OF_SERVICE) -> vault.service(place.removePrefix(OF_SERVICE))?.baseUrl
                else -> null
            }
        return url?.let { runCatching { URI(it.trim()).host }.getOrNull() }
    }

    /** Tries the key and keeps it only when it is good; null once it is kept. */
    suspend fun keep(
        place: String,
        key: String,
        secret: String,
    ): KeyTrouble? =
        withContext(Dispatchers.IO) {
            when {
                place == BINANCE -> keepBinance(FuturesEnv.REAL, key.trim(), secret.trim())
                place == BINANCE_DEMO -> keepBinance(FuturesEnv.DEMO, key.trim(), secret.trim())
                place.startsWith(OF_MODEL) -> keepModel(place.removePrefix(OF_MODEL), key.trim())
                place.startsWith(OF_SERVICE) -> {
                    vault.setKey(place.removePrefix(OF_SERVICE), key.trim())
                    null
                }
                else -> KeyTrouble(R.string.key_card_no, R.string.key_card_gone)
            }
        }

    private suspend fun keepBinance(
        env: FuturesEnv,
        key: String,
        secret: String,
    ): KeyTrouble? {
        val url = if (env == FuturesEnv.REAL) REAL_URL else DEMO_URL
        val trouble = binanceTrouble(secret) { runCatching { app.futures.client.keyStatus(url, key to secret) }.getOrNull() }
        if (trouble == null) app.futuresSettings.setKey(env, key, secret)
        return trouble
    }

    private suspend fun keepModel(
        id: String,
        key: String,
    ): KeyTrouble? {
        val spec = app.dshProviders.catalog().definitions().firstOrNull { it.id == id } ?: return KeyTrouble(R.string.key_card_no, R.string.key_card_gone)
        // A service without a list of models is no proof against the key; only a refusal or silence is.
        return when ((ModelDiscovery().fetch(spec, key) as? ModelCheckResult.Failed)?.kind) {
            ModelCheckFailure.AUTH -> KeyTrouble(R.string.key_card_no, R.string.key_card_refused)
            ModelCheckFailure.NETWORK, ModelCheckFailure.REDIRECT -> KeyTrouble(R.string.key_card_silent, R.string.key_card_silent_text)
            else -> {
                app.dshProviders.setKey(id, key)
                null
            }
        }
    }

    private companion object {
        val SPORTS = setOf("sports_today", "sports_team", "sports_standings", "sports_match")
    }
}
