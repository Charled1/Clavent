package dev.clavent.health

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts the sensitive fields of a health row (ADR-0045). */
interface FieldCipher {
    fun encrypt(plain: String): String

    /** Throws when the text cannot be decrypted (key gone after a reset, tampered row). */
    fun decrypt(cipher: String): String
}

/**
 * AES-GCM with an Android Keystore key of its own (`clavent_health`); the key never leaves the device.
 * The Keystore key is loaded once and cached (perf report #3), not re-read on every field.
 */
class KeystoreFieldCipher : FieldCipher {
    @Volatile private var cachedKey: SecretKey? = null

    override fun encrypt(plain: String): String {
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val data = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return enc(c.iv) + ":" + enc(data)
    }

    override fun decrypt(cipher: String): String {
        val (iv, data) = cipher.split(':').map { Base64.decode(it, Base64.NO_WRAP) }
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }
        return String(c.doFinal(data), Charsets.UTF_8)
    }

    private fun enc(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)

    @Synchronized
    private fun key(): SecretKey {
        cachedKey?.let { return it }
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val loaded = (ks.getKey(ALIAS, null) as? SecretKey) ?: generateKey()
        cachedKey = loaded
        return loaded
    }

    private fun generateKey(): SecretKey =
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
        }.generateKey()

    private companion object {
        const val ALIAS = "clavent_health"
        const val TRANSFORM = "AES/GCM/NoPadding"
    }
}
