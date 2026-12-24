package dev.clavent.sports

/** Strings by key: SharedPreferences on the phone, a map in tests (G2/A1: extracted from SportsPrefs). */
interface Kv {
    fun get(key: String): String?

    fun put(
        key: String,
        value: String?,
    )
}
