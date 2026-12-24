package dev.clavent.apivault

/**
 * The slice of SharedPreferences the vault persists through (ADR-0067 §1). Pure Kotlin so the
 * module stays unit-testable without Android; the Android adapter lives in :app, backed by the
 * `api_services`, `api_usage` and `api_pending` preference files.
 */
interface KeyValueStore {
    fun get(key: String): String?

    fun put(
        key: String,
        value: String?,
    )

    fun remove(key: String)

    fun keys(): Set<String>
}
