package dev.clavent.mcp

import dev.clavent.policy.Approvals
import dev.clavent.policy.DeviceGuard
import dev.clavent.policy.PolicyEngine
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay

class FakeGuard(var locked: Boolean = false, var app: Pair<String?, String?> = "com.whatsapp" to "WhatsApp") : DeviceGuard {
    override fun isLocked() = locked

    override fun foregroundApp() = app
}

class FakeApprovals(var answer: Boolean = true) : Approvals {
    val asked = mutableListOf<String>()
    val alwaysAskSeen = mutableListOf<Boolean>()
    val outwardSeen = mutableListOf<Boolean>()

    /** How long the fake user takes to answer (ms). */
    var wait: Long = 0

    override suspend fun request(
        tool: String,
        title: String,
        detail: String,
    ): Boolean {
        asked += "$tool:$title"
        val ctx = currentCoroutineContext()
        alwaysAskSeen += ctx[TaskCalls.AlwaysAsk] != null
        outwardSeen += ctx[TaskCalls.Outward] != null
        if (wait > 0) delay(wait)
        return answer
    }
}

fun testPolicy(
    guard: FakeGuard = FakeGuard(),
    approvals: FakeApprovals = FakeApprovals(),
) = PolicyEngine(guard, approvals)
