package dev.clavent.automation

/**
 * Guarantees the connector engine is requested whenever the TaskRunner can run, even when the
 * process was started without KeepAliveService (e.g. by AlarmReceiver after the service was
 * killed): the first unwired start/trigger asks the host to wire connectors (start the
 * keep-alive service, which builds the engine on the same PolicyEngine handler path), and a
 * trigger dropped while unwired is logged once per episode instead of silently ignored.
 * A failed request (e.g. a foreground-service start refused from the background) is logged
 * once but retried on the next trigger; observing a wired engine resets the episode.
 *
 * [log] receives fixed diagnostic text only — never notification content.
 */
class ConnectorWiringGate(
    private val requestWiring: () -> Unit,
    private val log: (String) -> Unit,
) {
    private var requested = false
    private var dropLogged = false
    private var failureLogged = false

    /**
     * Returns [current] (resetting the episode), or null after asking for wiring when
     * [current] is null. Any failure to start the wiring (e.g. a refused background
     * foreground-service start) must not crash the runner, hence the broad catch.
     */
    @Suppress("TooGenericExceptionCaught")
    @Synchronized
    fun <T> ensure(current: T?): T? {
        if (current != null) {
            reset()
            return current
        }
        if (!requested) {
            try {
                requestWiring()
                requested = true
            } catch (e: Exception) {
                if (!failureLogged) {
                    failureLogged = true
                    log("connector wiring request failed (${e.javaClass.simpleName})")
                }
            }
        }
        return null
    }

    /** Like [ensure], plus one [log] line per unwired episode naming the dropped [trigger]. */
    @Synchronized
    fun <T> trigger(
        current: T?,
        trigger: String,
    ): T? {
        if (current == null) {
            ensure(null)
            if (!dropLogged) {
                dropLogged = true
                log("connector $trigger dropped: connectors not wired")
            }
            return null
        }
        return ensure(current)
    }

    private fun reset() {
        requested = false
        dropLogged = false
        failureLogged = false
    }
}
