package dev.clavent.mcp

/**
 * Engine recovery after a toolless start (F2): the engine is handed a phone endpoint only when the
 * recorded port passes the HMAC probe at launch, so a bind that finishes after that wait leaves the
 * running generation without phone tools. The app marks such a generation when it starts and asks
 * here, at its idle checks, whether to stop it: the next start then re-probes and picks the tools
 * up. Pure decision (like [PhoneMcpEndpoint.decide]) so it is unit tested; the probe itself stays
 * in the caller and still has to pass — this object grants nothing.
 */
object PhoneMcpRecovery {
    /**
     * True only for a generation that started without phone tools, at an idle point (no turn
     * running), once the endpoint verifies now. [endpointVerifiedNow] is consulted last, so a busy
     * turn or a healthy generation never pays for a probe.
     */
    fun shouldRestartAtIdle(
        startedWithoutPhoneTools: Boolean,
        busy: Boolean,
        endpointVerifiedNow: () -> Boolean,
    ): Boolean = startedWithoutPhoneTools && !busy && endpointVerifiedNow()
}
