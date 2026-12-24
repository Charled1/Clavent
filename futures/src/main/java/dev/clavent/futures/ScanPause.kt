package dev.clavent.futures

/** Why automatic scanning waits (4b, user 2026-12-04/05): a setup made now could not be approved or ordered safely. */
enum class ScanPause(val code: String) {
    /** Binance refuses the key (for example the phone's IP is not on the key's list): setups could not be ordered. */
    KEY_REFUSED("key_refused"),

    /** The real key is not locked to an IP list: a security rule of the user's, scanning waits until an IP is added. */
    IP_UNRESTRICTED("ip_unrestricted"),

    /** The user's quiet hours: an approval would time out while they sleep. The first tick after them scans. */
    QUIET_HOURS("quiet_hours"),
    ;

    companion object {
        /** [real] = the active key's status on the real endpoint; null on the demo endpoint or when it could not be read. */
        fun decide(
            quiet: Boolean,
            real: KeyStatus?,
        ): ScanPause? =
            when {
                quiet -> QUIET_HOURS
                real == null -> null
                real.check != KeyCheck.Ok -> KEY_REFUSED
                !real.ipRestricted -> IP_UNRESTRICTED
                else -> null
            }
    }
}
