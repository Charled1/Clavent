package dev.clavent.keepalive

import android.content.Context
import dev.clavent.settings.ProviderSecrets
import dev.clavent.settings.SecretStore
import java.security.SecureRandom

/**
 * Bearer token for phone-mcp. Persistent so the `claude mcp add` entry survives restarts; rotate from the UI.
 *
 * F7 (2.0 report): tokens live only in the Keystore-encrypted [SecretStore] (`clavent_secrets`), never in
 * plain prefs. On first read, a legacy plain value from the "phone_mcp" prefs is migrated into the secret
 * store and its plain copy deleted. The task token carries an expiry and is re-minted once it lapses.
 */
object TokenStore {
    private const val PREFS = "phone_mcp"
    private const val KEY = "token"
    private const val TASK_KEY = "taskToken"

    /** How long a task token stays valid before [PhoneTokenStore.taskToken] re-mints it. */
    internal const val TASK_TOKEN_TTL_MS: Long = 24L * 60L * 60L * 1000L

    fun get(context: Context): String = store(context).mainToken()

    fun rotate(context: Context): String = store(context).rotate()

    /**
     * The token dsh task processes present (ADR-0023): phone-mcp runs their calls as unattended, so auto and full
     * approval never answer for the user (spec: full approval does not apply to tasks).
     */
    fun taskToken(context: Context): String = store(context).taskToken()

    /** The encrypted token logic over an injected secret store, so unit tests can stand in fakes. */
    internal class PhoneTokenStore(
        private val secrets: ProviderSecrets,
        private val legacyGet: (String) -> String?,
        private val legacyClear: (String) -> Unit,
        private val nowMs: () -> Long = System::currentTimeMillis,
        private val sleep: (Long) -> Unit = Thread::sleep,
    ) {
        /**
         * One token per install. Device 2026-12-13: concurrent first readers (server, engine launch) or one failed
         * keystore read minted a second token, so the engine held a token the server no longer accepted. Minting is
         * serialized, and a stored token that fails to read is re-read before it is ever replaced.
         */
        fun mainToken(): String =
            synchronized(LOCK) {
                migrate(KEY, ProviderSecrets.PHONE_MCP_TOKEN)
                readStored(ProviderSecrets.PHONE_MCP_TOKEN)?.let { return it }
                val token = mint()
                secrets.putSync(ProviderSecrets.PHONE_MCP_TOKEN, token)
                token
            }

        private fun readStored(name: String): String? {
            var value = secrets.get(name)?.takeIf { it.isNotBlank() }
            // Stored but unreadable (a keystore hiccup): read again before anyone mints over it.
            var retries = if (value == null && secrets.has(name)) READ_TRIES - 1 else 0
            while (value == null && retries-- > 0) {
                sleep(READ_RETRY_MS)
                value = secrets.get(name)?.takeIf { it.isNotBlank() }
            }
            return value
        }

        fun taskToken(): String {
            migrate(TASK_KEY, ProviderSecrets.PHONE_MCP_TASK_TOKEN)
            val expiry = secrets.get(ProviderSecrets.PHONE_MCP_TASK_TOKEN_EXPIRES_AT)?.toLongOrNull()
            val existing = secrets.get(ProviderSecrets.PHONE_MCP_TASK_TOKEN)?.takeIf { it.isNotBlank() }
            // A just-migrated legacy token gets one fresh TTL window; an expired one is re-minted.
            return when {
                existing != null && expiry != null && expiry > nowMs() -> existing
                existing != null && expiry == null -> {
                    storeTaskExpiry()
                    existing
                }
                else -> {
                    val token = mint()
                    secrets.putSync(ProviderSecrets.PHONE_MCP_TASK_TOKEN, token)
                    storeTaskExpiry()
                    token
                }
            }
        }

        /**
         * Synchronous (O2): if the process dies right after a rotate, an async write could be lost and the
         * next start would mint a different token, silently invalidating the registration inside proot.
         * The task token rotates with it: one "rotate" invalidates every credential phone-mcp accepts.
         */
        fun rotate(): String {
            val main = mint()
            secrets.putSync(ProviderSecrets.PHONE_MCP_TOKEN, main)
            secrets.putSync(ProviderSecrets.PHONE_MCP_TASK_TOKEN, mint())
            storeTaskExpiry()
            legacyClear(KEY)
            legacyClear(TASK_KEY)
            return main
        }

        private fun storeTaskExpiry() {
            val expiresAt = nowMs() + TASK_TOKEN_TTL_MS
            secrets.putSync(ProviderSecrets.PHONE_MCP_TASK_TOKEN_EXPIRES_AT, expiresAt.toString())
        }

        private fun migrate(
            legacyKey: String,
            secretName: String,
        ) {
            if (secrets.get(secretName).isNullOrBlank()) {
                legacyGet(legacyKey)?.takeIf { it.isNotBlank() }?.let { secrets.putSync(secretName, it) }
            }
            legacyClear(legacyKey)
        }
    }

    private val LOCK = Any()
    private const val READ_TRIES = 3
    private const val READ_RETRY_MS = 50L

    private fun store(context: Context): PhoneTokenStore {
        return PhoneTokenStore(SecretStore(context), legacyGet(context), legacyClear(context))
    }

    private fun legacyGet(context: Context): (String) -> String? =
        { key -> context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null) }

    private fun legacyClear(context: Context): (String) -> Unit =
        { key -> context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(key).commit() }

    private fun mint(): String = ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
}
