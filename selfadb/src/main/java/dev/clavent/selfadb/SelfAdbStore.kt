package dev.clavent.selfadb

import android.content.Context
import android.os.Build
import java.io.File

/**
 * On-device storage for the self-ADB link (ADR-0063): the wrapped adb key, the paired marker, the last
 * working connect port, and the enabled switch, all under the excluded `self-adb` files root. Nothing
 * here is ever part of a backup (see BackupCatalog.EXCLUDED_FILE_ROOTS in :app). Callers do file I/O
 * off the main thread; [SelfAdbLink] caches the results it exposes synchronously.
 */
internal class SelfAdbStore(context: Context) {
    private val filesDir: File = context.applicationContext.filesDir

    @Volatile private var cachedIdentity: AdbIdentity? = null

    fun isPaired(): Boolean = fileFor(PAIRED_FILE_NAME).isFile

    /**
     * The persisted enable switch (ADR-0063 item 11): default enabled, and disabling it keeps the
     * pairing and the key untouched — only the ADB path stops being selected.
     */
    fun isEnabled(): Boolean {
        val file = fileFor(ENABLED_FILE_NAME)
        var enabled = true
        if (file.isFile) {
            enabled = runCatching { file.readText().trim() != DISABLED_MARKER }.getOrDefault(true)
        }
        return enabled
    }

    fun setEnabled(enabled: Boolean) {
        val file = fileFor(ENABLED_FILE_NAME)
        file.parentFile?.mkdirs()
        file.writeText(if (enabled) ENABLED_MARKER else DISABLED_MARKER)
    }

    fun markPaired() {
        fileFor(PAIRED_FILE_NAME).apply { parentFile?.mkdirs() }.writeText("paired")
    }

    fun clearAll() {
        synchronized(this) { cachedIdentity = null }
        WrappedAdbKeyStore(fileFor(SelfAdbLink.KEY_FILE_NAME), AndroidKeystoreWrappingKey()).clear()
        fileFor(PAIRED_FILE_NAME).delete()
        fileFor(PORT_FILE_NAME).delete()
    }

    fun cachedPort(): Int? {
        val file = fileFor(PORT_FILE_NAME)
        val parsed =
            if (file.isFile) {
                runCatching { file.readText().trim().toIntOrNull() }.getOrNull()
            } else {
                null
            }
        return parsed?.takeIf { it in 1..MAX_PORT }
    }

    fun savePort(port: Int) {
        runCatching { fileFor(PORT_FILE_NAME).apply { parentFile?.mkdirs() }.writeText(port.toString()) }
    }

    /** The cached identity, loading (or, when nothing is stored yet, creating) it once per store. */
    @Synchronized
    fun identity(): AdbIdentity = cachedIdentity ?: loadOrCreateIdentity().also { cachedIdentity = it }

    /** Loads the stored identity, creating and wrapping a fresh one only when nothing is stored yet. */
    private fun loadOrCreateIdentity(): AdbIdentity {
        val keyStore = WrappedAdbKeyStore(fileFor(SelfAdbLink.KEY_FILE_NAME), AndroidKeystoreWrappingKey())
        val stored = keyStore.read()
        val name = KEY_NAME_PREFIX + "-" + Build.MODEL.replace(WHITESPACE, "_")
        return if (stored == null) {
            val identity = AdbIdentity.generate(name)
            val pkcs8 = identity.keyPair.private.encoded
            try {
                keyStore.write(pkcs8)
            } finally {
                // The encoded copy is key material; the wrapped file is the only place it may persist.
                pkcs8.fill(0)
            }
            identity
        } else {
            try {
                AdbIdentity.fromPkcs8(stored, name)
            } finally {
                // fromPkcs8 already wipes its input; wipe again here so this caller owns the contract too.
                stored.fill(0)
            }
        }
    }

    private fun fileFor(fileName: String): File = File(File(filesDir, SelfAdbLink.KEY_DIR_NAME), fileName)

    private companion object {
        private const val PAIRED_FILE_NAME = "paired"
        private const val PORT_FILE_NAME = "connect-port"
        private const val ENABLED_FILE_NAME = "enabled"
        private const val ENABLED_MARKER = "1"
        private const val DISABLED_MARKER = "0"
        private const val KEY_NAME_PREFIX = "clavent"
        private const val MAX_PORT = 65535
        private val WHITESPACE = Regex("\\s")
    }
}
