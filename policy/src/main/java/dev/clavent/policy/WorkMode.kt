package dev.clavent.policy

/** High-level chat approval mode. Autonomous is still bounded by AutoPolicy; it is not full approval. */
enum class WorkMode { ASK, AUTONOMOUS }

object WorkModePolicy {
    fun autoActive(mode: WorkMode): Boolean = mode == WorkMode.AUTONOMOUS

    /** Ask always clears the unlimited override; Autonomous never turns that override on by itself. */
    fun enter(
        mode: WorkMode,
        fullApprovalActive: Boolean,
    ): Boolean = mode == WorkMode.AUTONOMOUS && fullApprovalActive
}
