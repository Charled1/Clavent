package dev.clavent.apivault

import android.content.Context
import dev.clavent.mcp.PhoneTool
import dev.clavent.settings.ProviderSecrets

/** Builds the live vault over the device's prefs files and registers its tools (ADR-0067 §6). */
fun androidApiTools(
    context: Context,
    secrets: ProviderSecrets,
    audit: (String) -> Unit = {},
): List<PhoneTool> {
    val vault = androidApiVault(context, secrets)
    return apiTools(vault, DefaultApiExecutor(vault, audit = audit))
}

/** The one device vault (ADR-0067): prefs-backed definitions/counters, built-ins seeded once. */
fun androidApiVault(
    context: Context,
    secrets: ProviderSecrets,
): PrefsApiVault {
    fun store(name: String): KeyValueStore {
        val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        return SharedPrefsKeyValueStore(prefs)
    }
    val vault =
        PrefsApiVault(
            secrets,
            store(PrefsApiVault.SERVICES_PREFS),
            store(PrefsApiVault.USAGE_PREFS),
            store(PrefsApiVault.PENDING_PREFS),
        )
    BuiltInServices.seedInto(vault)
    return vault
}
