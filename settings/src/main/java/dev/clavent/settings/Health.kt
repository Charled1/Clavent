package dev.clavent.settings

/** What the Settings health band looks at. Read from the device by the UI; decided here. */
data class HealthInputs(
    val engineReady: Boolean,
    /** The accessibility service is bound right now. */
    val accessibility: Boolean,
    /**
     * Enabled in system settings but unbound (another tool holds accessibility): the user
     * cannot fix this by toggling, so it is no health issue — the cards say so instead.
     */
    val a11ySuspended: Boolean = false,
    /** A privileged layer works: Shizuku is READY (the app has no root layer; one would be OR-ed in here). */
    val privileged: Boolean,
    val notificationListener: Boolean,
    val batteryUnrestricted: Boolean,
    /** Why Shizuku is or is not ready, for the band's message and fix (İş 8). */
    val shizuku: dev.clavent.setup.ShizukuSetup =
        if (privileged) dev.clavent.setup.ShizukuSetup.READY else dev.clavent.setup.ShizukuSetup.NOT_RUNNING,
)

/** Problems the band can show, in priority order: the first one present is the one shown. */
enum class HealthIssue { ENGINE, ACCESSIBILITY, PRIVILEGED, LISTENER, BATTERY }

object Health {
    fun issues(i: HealthInputs): List<HealthIssue> =
        HealthIssue.entries.filter {
            when (it) {
                HealthIssue.ENGINE -> !i.engineReady
                HealthIssue.ACCESSIBILITY -> !i.accessibility && !i.a11ySuspended
                HealthIssue.PRIVILEGED -> !i.privileged
                HealthIssue.LISTENER -> !i.notificationListener
                HealthIssue.BATTERY -> !i.batteryUnrestricted
            }
        }

    fun top(i: HealthInputs): HealthIssue? = issues(i).firstOrNull()
}
