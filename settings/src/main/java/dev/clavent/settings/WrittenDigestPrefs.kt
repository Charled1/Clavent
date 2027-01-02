package dev.clavent.settings

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** The written morning and evening digest: the master switch, one switch per slot and their times (HH:mm). */
class WrittenDigestPrefs(private val prefs: SharedPreferences) {
    private val timeFormat = DateTimeFormatter.ofPattern("H:mm")

    private val _enabled = MutableStateFlow(prefs.getBoolean("writtenDigestEnabled", true))
    val enabled: StateFlow<Boolean> = _enabled

    fun setEnabled(on: Boolean) {
        _enabled.value = on
        prefs.edit().putBoolean("writtenDigestEnabled", on).apply()
    }

    private val _morningOn = MutableStateFlow(prefs.getBoolean("writtenDigestMorningOn", true))
    val morningOn: StateFlow<Boolean> = _morningOn

    fun setMorningOn(on: Boolean) {
        _morningOn.value = on
        prefs.edit().putBoolean("writtenDigestMorningOn", on).apply()
    }

    private val _eveningOn = MutableStateFlow(prefs.getBoolean("writtenDigestEveningOn", true))
    val eveningOn: StateFlow<Boolean> = _eveningOn

    fun setEveningOn(on: Boolean) {
        _eveningOn.value = on
        prefs.edit().putBoolean("writtenDigestEveningOn", on).apply()
    }

    private val _morningTime =
        MutableStateFlow(storedTime("writtenDigestMorningTime", "08:00"))
    val morningTime: StateFlow<String> = _morningTime

    fun setMorningTime(value: String) {
        parsedTime(value)?.let { parsed ->
            _morningTime.value = parsed
            prefs.edit().putString("writtenDigestMorningTime", parsed).apply()
        }
    }

    private val _eveningTime =
        MutableStateFlow(storedTime("writtenDigestEveningTime", "21:00"))
    val eveningTime: StateFlow<String> = _eveningTime

    fun setEveningTime(value: String) {
        parsedTime(value)?.let { parsed ->
            _eveningTime.value = parsed
            prefs.edit().putString("writtenDigestEveningTime", parsed).apply()
        }
    }

    /** The morning slot's time, or null when the digest (or the morning slot) is off. */
    fun morningTimeOrNull(): LocalTime? =
        parsedTime(_morningTime.value)?.let { LocalTime.parse(it) }
            ?.takeIf { _enabled.value && _morningOn.value }

    /** The evening slot's time, or null when the digest (or the evening slot) is off. */
    fun eveningTimeOrNull(): LocalTime? =
        parsedTime(_eveningTime.value)?.let { LocalTime.parse(it) }
            ?.takeIf { _enabled.value && _eveningOn.value }

    private fun storedTime(
        key: String,
        fallback: String,
    ): String = parsedTime(prefs.getString(key, null)) ?: fallback

    private fun parsedTime(value: String?): String? {
        val time =
            value?.trim()?.let { runCatching { LocalTime.parse(it, timeFormat) }.getOrNull() }
        return time?.let { "%02d:%02d".format(java.util.Locale.ROOT, it.hour, it.minute) }
    }
}
