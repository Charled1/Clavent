package dev.clavent.engine

import dev.clavent.automation.RunResult

/**
 * Runs one automation task on the embedded dsh engine (G2/A1 seam): the app's TaskEngine
 * implements this; TaskRunner in :automation depends on the interface, never on :app.
 */
interface DshTaskEngine {
    suspend fun run(
        taskId: String,
        prompt: String,
        allowedTools: Set<String>,
        timeoutMs: Long,
        taskModel: String = "",
        routeOverride: DshRoute? = null,
        /** The engine's pid and the run's session id: a run that dies without a result can still be looked up. */
        onProcessStarted: (Long, String) -> Unit = { _, _ -> },
    ): RunResult
}
