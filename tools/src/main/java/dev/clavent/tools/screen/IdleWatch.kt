package dev.clavent.tools.screen

/**
 * screen_wait idle=true (report §12/I): on animated or still-loading screens a single read can be empty or half drawn.
 * Idle = the screen has readable elements and its fingerprint has not changed for [stableMs].
 */
class IdleWatch(private val stableMs: Long = 600) {
    private var fingerprint: Int? = null
    private var since = 0L

    fun feed(
        fingerprint: Int,
        useful: Boolean,
        now: Long,
    ): Boolean {
        if (!useful) {
            this.fingerprint = null
            return false
        }
        if (fingerprint != this.fingerprint) {
            this.fingerprint = fingerprint
            since = now
            return false
        }
        return now - since >= stableMs
    }
}
