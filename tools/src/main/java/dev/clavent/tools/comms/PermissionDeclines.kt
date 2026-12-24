package dev.clavent.tools.comms

import android.content.Context
import java.time.Instant
import java.time.ZoneId

/**
 * Tasarım 5 · kademeli izin: when the user says "Şimdi değil" to our explanation sheet, that permission is not asked
 * again the same day; the agent is told to try a way without it. [store] maps a permission to the time it was declined.
 */
class PermissionDeclines(
    private val store: MutableMap<String, Long>,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    fun declinedToday(perms: List<String>): Boolean {
        val today = day(clock())
        return perms.any { p -> store[p]?.let { day(it) == today } == true }
    }

    fun decline(perms: List<String>) {
        val now = clock()
        perms.forEach { store[it] = now }
    }

    fun clear(perms: List<String>) {
        perms.forEach { store.remove(it) }
    }

    private fun day(millis: Long) = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

    companion object {
        private const val PREFS = "permission_declines"

        fun of(context: Context): PermissionDeclines {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val map =
                object : HashMap<String, Long>() {
                    override fun put(
                        key: String,
                        value: Long,
                    ): Long? {
                        prefs.edit().putLong(key, value).apply()
                        return super.put(key, value)
                    }

                    override fun remove(key: String): Long? {
                        prefs.edit().remove(key).apply()
                        return super.remove(key)
                    }
                }
            prefs.all.forEach { (k, v) -> if (v is Long) map[k] = v }
            return PermissionDeclines(map)
        }
    }
}
