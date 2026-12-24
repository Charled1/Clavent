package dev.clavent.selfadb

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Supplies the symmetric key that wraps the stored adb PKCS#8 (an AndroidKeystore key on device). */
fun interface WrappingKeyProvider {
    fun wrappingKey(): SecretKey
}

/**
 * Storage for the wrapped adb key: [read] returns null when nothing is stored and throws when the
 * stored bytes are unreadable.
 */
interface AdbKeyStore {
    fun read(): ByteArray?

    fun write(pkcs8: ByteArray)

    fun clear()
}

/**
 * AES-GCM wrapped key file: one IV-length byte, the IV, then the ciphertext. The IV comes from the Cipher
 * (AndroidKeystore keys must not be given a caller-chosen IV for encryption). The file lives under the
 * excluded `self-adb` files root and never enters a backup (ADR-0062/0063).
 */
class WrappedAdbKeyStore(
    private val file: File,
    private val provider: WrappingKeyProvider,
) : AdbKeyStore {
    override fun read(): ByteArray? {
        if (!file.isFile) return null
        return try {
            val bytes = file.readBytes()
            require(bytes.isNotEmpty()) { "key file is empty" }
            val ivLength = bytes[0].toInt() and BYTE_MASK
            require(bytes.size > 1 + ivLength) { "key file is truncated" }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val spec = GCMParameterSpec(TAG_BITS, bytes.copyOfRange(1, 1 + ivLength))
            cipher.init(Cipher.DECRYPT_MODE, provider.wrappingKey(), spec)
            cipher.doFinal(bytes, 1 + ivLength, bytes.size - 1 - ivLength)
        } catch (failure: GeneralSecurityException) {
            unreadable(failure)
        } catch (failure: IOException) {
            unreadable(failure)
        } catch (failure: IllegalArgumentException) {
            unreadable(failure)
        }
    }

    override fun write(pkcs8: ByteArray) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, provider.wrappingKey())
        val iv = cipher.iv
        val content = byteArrayOf(iv.size.toByte()) + iv + cipher.doFinal(pkcs8)
        file.parentFile?.mkdirs()
        val staging = File(file.parentFile, file.name + ".tmp")
        staging.writeBytes(content)
        check(staging.renameTo(file) || staging.copyTo(file, overwrite = true).exists()) { "cannot write ${file.name}" }
        staging.delete()
    }

    override fun clear() {
        file.delete()
    }

    private fun unreadable(cause: Throwable): Nothing {
        throw AdbKeyUnreadableException("cannot unwrap ${file.name}", cause)
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128
        private const val BYTE_MASK = 0xff
    }
}

/** The non-exportable AES-256 wrapping key in the AndroidKeystore, created on first use. */
class AndroidKeystoreWrappingKey(
    private val alias: String = DEFAULT_ALIAS,
) : WrappingKeyProvider {
    override fun wrappingKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = keyStore.getKey(alias, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val specification =
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                .build()
        generator.init(specification)
        return generator.generateKey()
    }

    companion object {
        const val DEFAULT_ALIAS = "dev.clavent.selfadb.key"
        private const val KEY_BITS = 256
    }
}
