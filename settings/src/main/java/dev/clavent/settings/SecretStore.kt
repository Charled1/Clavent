package dev.clavent.settings

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// ProviderSecrets lives in :mcp (dev.clavent.settings package, G2/A1); same package, no import needed.

/**
 * API keys the user pastes in Settings, encrypted with an Android Keystore key (AES-GCM) that never leaves the device.
 *
 * Cold start (perf report #3): neither the prefs file nor the Keystore is touched at construction —
 * both load lazily on first use, and the Keystore key itself is loaded once and cached for the
 * process instead of re-reading the Keystore on every secret (presence checks via [has]/[names]
 * never load the key at all).
 */
class SecretStore internal constructor(
    prefsProvider: () -> SharedPreferences,
    private val keyLoader: () -> SecretKey,
) : ProviderSecrets {
    constructor(context: Context) : this(
        { context.getSharedPreferences("secrets", Context.MODE_PRIVATE) },
        { loadKey() },
    )

    private val prefs by lazy { prefsProvider() }

    @Volatile private var cachedKey: SecretKey? = null

    override fun get(name: String): String? =
        runCatching {
            val blob = prefs.getString(name, null) ?: return null
            val loadedKey = key()
            val (iv, data) = blob.split(':').map { Base64.decode(it, Base64.NO_WRAP) }
            val cipher =
                Cipher.getInstance(TRANSFORM).apply { init(Cipher.DECRYPT_MODE, loadedKey, GCMParameterSpec(128, iv)) }
            String(cipher.doFinal(data), Charsets.UTF_8)
        }.getOrNull()

    override fun put(
        name: String,
        value: String?,
    ) = putInternal(name, value, sync = false)

    override fun putSync(
        name: String,
        value: String?,
    ) = putInternal(name, value, sync = true)

    private fun putInternal(
        name: String,
        value: String?,
        sync: Boolean,
    ) {
        if (value.isNullOrBlank()) {
            val editor = prefs.edit().remove(name)
            if (sync) editor.commit() else editor.apply()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val data = cipher.doFinal(value.trim().toByteArray(Charsets.UTF_8))
        val editor = prefs.edit().putString(name, enc(cipher.iv) + ":" + enc(data))
        if (sync) editor.commit() else editor.apply()
    }

    override fun has(name: String) = prefs.contains(name)

    override fun names(prefix: String): List<String> = prefs.all.keys.filter { it.startsWith(prefix) }.sorted()

    private fun enc(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)

    private fun key(): SecretKey {
        cachedKey?.let { return it }
        return synchronized(this) { cachedKey ?: keyLoader().also { cachedKey = it } }
    }

    companion object {
        // Secret names live on ProviderSecrets in :mcp (G2/A1).
        private const val ALIAS = "clavent_secrets"
        private const val TRANSFORM = "AES/GCM/NoPadding"

        /** The one Keystore load behind [keyLoader] in the public constructor: existing key or a fresh AES-GCM one. */
        private fun loadKey(): SecretKey {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                init(
                    KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .build(),
                )
            }.generateKey()
        }
    }
}
