package dev.clavent.proactive

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import dev.clavent.ClaventApp
import dev.clavent.tools.system.UsageSummary
import java.io.File
import java.time.Duration
import java.time.LocalDate

/** Habit proposals: a local detector, the Proactive feed and what the user answered. */
class HabitDesk(private val app: ClaventApp) {
    /** Habit-proposal memory (prefs JSON): snoozes, never-again and accepted patterns, the daily rate limit. */
    fun memory(): HabitMemory {
        return HabitMemoryCodec.decode(app.settings.habitMemoryJson())
    }

    fun saveMemory(memory: HabitMemory) {
        app.settings.setHabitMemoryJson(HabitMemoryCodec.encode(memory))
    }

    /** "Şimdi değil" on a habit card: quiet for a week, then the pattern may be proposed again. */
    fun snooze(key: String) {
        saveMemory(
            HabitMemoryCodec.snoozed(memory(), key, LocalDate.now()),
        )
    }

    /** "Bir daha önerme" on a habit card: the pattern never comes back. */
    fun never(key: String) {
        saveMemory(HabitMemoryCodec.never(memory(), key))
    }

    /** "Kur" on a habit card: the user set it up (or dismissed the editor accepting the pattern). */
    fun accept(key: String) {
        saveMemory(HabitMemoryCodec.accepted(memory(), key))
    }

    /** The habit engine: one local proposal a day into the Proactive feed (no model call, no notification). */
    val engine by lazy {
        HabitEngine(
            feed = app.proactiveFeed,
            text =
                HabitText(
                    { id, args -> app.getString(id, *args.toTypedArray()) },
                    { id, n -> app.resources.getQuantityString(id, n, n) },
                ),
            inputs =
                HabitInputs(
                    signals = { signals() },
                    loadMemory = { memory() },
                    saveMemory = { saveMemory(it) },
                    label = { app.installedApps.label(it) ?: it },
                ),
            enabled = { app.settings.proactiveEnabled.value },
        )
    }

    /**
     * On-device habit signals: usage-access foreground events (empty without the grant), the chats' first texts
     * (ChatHistory titles) and the audit log's tool runs. Everything stays on the phone (the local filter).
     */
    private fun signals(): HabitSignals {
        val now = System.currentTimeMillis()
        val from = now - Duration.ofDays(HabitDetector.WINDOW_DAYS).toMillis()
        val foreground =
            runCatching {
                val usm = app.getSystemService(UsageStatsManager::class.java)
                val event = UsageEvents.Event()
                val stream = usm.queryEvents(from, now)
                val out = mutableListOf<HabitEvent>()
                while (stream.hasNextEvent()) {
                    stream.getNextEvent(event)
                    if (event.eventType == UsageSummary.RESUMED) {
                        out += HabitEvent(event.packageName, event.timeStamp)
                    }
                }
                out
            }.getOrDefault(emptyList())
        val chats =
            runCatching {
                app.chat.history.list().filter { !it.system && it.title.isNotBlank() }
                    .map { HabitEvent(it.title, it.modified) }
            }.getOrDefault(emptyList())
        val auditLines =
            runCatching { File(app.filesDir, "logs/app.audit.log").readLines() }.getOrDefault(emptyList())
        val enabledTasks = runCatching { app.tasks.tasks.value }.getOrDefault(emptyList()).filter { it.enabled }
        return HabitSignals(
            foreground = foreground,
            chats = chats,
            auditLines = auditLines,
            existingPackages = enabledTasks.mapNotNull { it.trigger.packageName }.toSet(),
            existingPrompts = enabledTasks.map { it.prompt },
        )
    }
}
