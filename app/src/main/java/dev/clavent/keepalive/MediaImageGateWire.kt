package dev.clavent.keepalive

import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.engine.Capability
import dev.clavent.settings.ProviderBudget
import dev.clavent.tools.media.MediaImageGate
import dev.clavent.tools.media.MediaImageGateHolder
import dev.clavent.tools.media.MediaImagePick
import dev.clavent.usage.UsageStore
import java.time.LocalDate

/**
 * ROADMAP 3b-4 app wiring: the image tool's pick/budget/usage seam reads the live Settings pick, the
 * per-provider daily budget and the usage store on every call, so changing any of them takes effect at once.
 * Installed once from KeepAliveService before the tool registry builds media_generate_image.
 */
internal fun installMediaImageGate(app: ClaventApp) {
    MediaImageGateHolder.gate =
        object : MediaImageGate {
            override fun pick(): MediaImagePick? =
                app.settings.capabilityPicks.value.pick(Capability.IMAGE)?.let { MediaImagePick(it.provider, it.model) }

            override fun videoPick(): MediaImagePick? =
                app.settings.capabilityPicks.value.pick(Capability.VIDEO)?.let { MediaImagePick(it.provider, it.model) }

            override fun overBudget(providerId: String): Boolean {
                val budget = app.dshProviders.budget(providerId)
                if (budget == ProviderBudget.UNLIMITED) return false
                val (requests, tokens) = app.usage.dayProvider(LocalDate.now(), providerId)
                return budget.over(tokens, requests)
            }

            override fun remainingText(providerId: String): String? {
                val budget = app.dshProviders.budget(providerId)
                val (requests, tokens) = app.usage.dayProvider(LocalDate.now(), providerId)
                val leftRequests = budget.limitedRequests()?.let { (it - requests).coerceAtLeast(0) }
                val leftTokens = budget.limitedTokens()?.let { (it - tokens).coerceAtLeast(0L) }
                val left =
                    listOfNotNull(
                        leftRequests?.let {
                            app.resources.getQuantityString(R.plurals.media_image_budget_requests_left, it, it)
                        },
                        leftTokens?.let { app.resources.getQuantityString(R.plurals.tokens, it.toInt(), it) },
                    )
                return left.takeIf { it.isNotEmpty() }?.let {
                    app.getString(R.string.media_image_budget_left, it.joinToString(" · "))
                }
            }

            override fun budgetExceededText(): String = app.getString(R.string.provider_budget_exceeded)

            override fun record(
                providerId: String,
                model: String,
                tokens: Long,
            ) {
                app.usage.add(
                    UsageStore.Entry(System.currentTimeMillis(), "media_image", model, null, tokens, providerId),
                )
            }
        }
}
