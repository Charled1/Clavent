package dev.clavent.policy

/**
 * The narrow app-side host [ApprovalReceiver] needs (G2/A1): the app registers itself once at
 * startup, and the receiver in :policy reaches app services only through this — no upward
 * dependency on the application class. [log] defaults to silent so the receiver stays usable
 * before the app wires its diagnostic log.
 */
interface ApprovalHost {
    val approvals: ApprovalCenter

    fun stopEverything()

    fun log(
        tag: String,
        message: String,
    ) = Unit
}

/** The one registered host (process-wide, like TaskCalls.shared). */
object ApprovalHosts {
    @Volatile var current: ApprovalHost? = null
}
