package dev.clavent.chat

import dev.clavent.engine.DshRoute

/**
 * A chat's model choice made before the chat has a session id (D.13): held here and written once the id exists, so a
 * new chat does not lose the model picked before its first message. A null route means "back to the default".
 */
class PendingRoute {
    private var pending = false
    private var route: DshRoute? = null

    @Synchronized fun set(
        sessionId: String?,
        route: DshRoute?,
        remember: (String, DshRoute?) -> Unit,
    ) {
        if (sessionId == null) {
            pending = true
            this.route = route
        } else {
            pending = false
            remember(sessionId, route)
        }
    }

    @Synchronized fun flush(
        sessionId: String,
        remember: (String, DshRoute?) -> Unit,
    ) {
        if (!pending) return
        pending = false
        remember(sessionId, route)
    }
}
