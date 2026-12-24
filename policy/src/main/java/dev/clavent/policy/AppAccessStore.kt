package dev.clavent.policy

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** ADR-0051: the per-app rules on the device ("app_access" prefs); one per process, read by PolicyEngine on every call. */
class AppAccessStore private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("app_access", Context.MODE_PRIVATE)
    private val _rules = MutableStateFlow(AppAccess.decode(prefs.getString(KEY, null) ?: "{}"))
    val rules: StateFlow<Map<String, AppRule>> = _rules

    fun level(
        pkg: String?,
        action: AppAction,
    ): AccessLevel = AppAccess.level(pkg?.let { _rules.value[it] }, action, System.currentTimeMillis(), SESSION)

    /** Saves [rule] for [pkg], stamped now and with this process for its span. */
    fun set(
        pkg: String,
        rule: AppRule,
    ) = save(_rules.value + (pkg to rule.copy(setAt = System.currentTimeMillis(), session = SESSION)))

    fun clear(pkg: String) = save(_rules.value - pkg)

    fun expired(rule: AppRule): Boolean = AppAccess.expired(rule, System.currentTimeMillis(), SESSION)

    @Synchronized
    private fun save(next: Map<String, AppRule>) {
        prefs.edit().putString(KEY, AppAccess.encode(next)).apply()
        _rules.value = next
    }

    companion object {
        private const val KEY = "rules"

        /** This app process; a SESSION rule lasts until it restarts. */
        val SESSION: String = java.util.UUID.randomUUID().toString()

        @Volatile private var instance: AppAccessStore? = null

        fun shared(context: Context): AppAccessStore =
            instance ?: synchronized(this) { instance ?: AppAccessStore(context.applicationContext).also { instance = it } }
    }
}
