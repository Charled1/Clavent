package dev.clavent.policy

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Marks a phone-mcp call made by an unattended task run (it presented the task token, McpAuth). ApprovalCenter
 * reads it: auto and full approval never cover such a call (spec: full approval does not apply to tasks).
 */
object Unattended : AbstractCoroutineContextElement(Unattended.Key) {
    object Key : CoroutineContext.Key<Unattended>
}
