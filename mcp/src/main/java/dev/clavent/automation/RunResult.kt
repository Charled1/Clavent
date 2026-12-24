package dev.clavent.automation

/** Structured signals from this invocation only. Free-form output never controls delivery. */
data class RunResult(
    val ok: Boolean,
    val text: String,
    val sessionId: String?,
    val notifyCalled: Boolean = false,
    val approvalRequested: Boolean = false,
    val attention: Boolean = false,
) {
    val needsAttention: Boolean get() = !ok || notifyCalled || approvalRequested || attention
}
