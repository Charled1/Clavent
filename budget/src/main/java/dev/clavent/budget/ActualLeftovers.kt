package dev.clavent.budget

import dev.clavent.settings.ProviderSecrets
import java.io.File

/**
 * The embedded Actual server is gone (ADR-0034). Its unpacked runtime and data under `<filesDir>/actual` and its two
 * generated secrets are removed once; running again finds nothing to do.
 */
object ActualLeftovers {
    private val SECRET_KEYS = listOf("actual_bridge_token", "actual_password")

    fun clean(
        filesDir: File,
        secrets: ProviderSecrets,
    ) {
        File(filesDir, "actual").takeIf { it.exists() }?.deleteRecursively()
        SECRET_KEYS.filter(secrets::has).forEach { secrets.put(it, null) }
    }
}
