package dev.clavent.keepalive

import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.automation.RunResult
import dev.clavent.proactive.CardSource
import dev.clavent.proactive.ProactiveCard
import dev.clavent.proactive.Route
import java.util.UUID

internal fun recordConnectorOutcome(
    app: ClaventApp,
    name: String,
    result: RunResult,
) {
    val success = result.ok && !result.attention
    val status = app.getString(if (success) R.string.queue_succeeded else R.string.queue_failed)
    val kind = "connector:$name"
    app.proactiveFeed.add(
        ProactiveCard(
            id = UUID.randomUUID().toString(),
            source = CardSource.CONNECTOR,
            kind = kind,
            title = name,
            body = status,
            prompt = null,
            createdAt = System.currentTimeMillis(),
            route = if (result.needsAttention) Route.NOTIFY else Route.FEED,
        ),
    )
    if (result.needsAttention && (!success || !result.notifyCalled)) {
        app.tasks.notifyResult(kind, name, success, status)
    }
}
