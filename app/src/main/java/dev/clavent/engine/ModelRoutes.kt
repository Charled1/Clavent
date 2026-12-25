package dev.clavent.engine

import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.settings.ProviderBudget
import dev.clavent.ui.settings.probeEngine
import java.time.LocalDate

/** Which provider and model a piece of work runs on, and why one cannot be used right now. */
class ModelRoutes(private val app: ClaventApp) {
    /** MCP is shared across runs. Prefer text if concurrent callers disagree about image support. */
    fun imagesAllowed(): Boolean {
        val specs = app.dshProviders.catalog().definitions().associateBy { it.id }
        val active = app.chat.runs.value.filter { it.busy.value }.map { it.screenRoute() }
        return active.ifEmpty { listOf(main()) }.all { route ->
            val spec = specs[route.provider] ?: return@all false
            ModelVision.resolve(route.model, spec.vision, spec.visionByModel) == true
        }
    }

    /** The Ana (main) route from settings, for role resolution (ROADMAP 3b-2). */
    fun main(): DshRoute =
        DshRoute(
            app.settings.dshProvider.value,
            app.settings.dshModel.value,
            app.settings.dshEffort.value.ifBlank { null },
        )

    /** The Hafif (light) route, falling back to Ana; the small internal one-shot jobs run on it. */
    fun light(): DshRoute = resolveRoleRoute(app.settings.lightRoute.value, main(), ::usable)

    /** The Hafif route encoded for engine launch values (the session-title model), or null when unset. */
    fun lightCode(): String? = app.settings.lightRoute.value?.let(SessionRouteCodec::encode)

    /** A chat's saved route can still run (D.13): its provider is set up and, when its models are known, offers it. */
    fun usable(route: DshRoute): Boolean {
        if (overBudget(route.provider)) return false
        if (route.provider == DshRoute.DEFAULT.provider) return true
        val spec = app.dshProviders.catalog().definitions().firstOrNull { it.id == route.provider } ?: return false
        if (spec.requiresKey && !app.dshProviders.hasKey(spec.id)) return false
        return spec.models.isEmpty() || route.model in spec.models
    }

    private fun overBudget(providerId: String): Boolean {
        val budget = app.dshProviders.budget(providerId)
        if (budget == ProviderBudget.UNLIMITED) return false
        val (requests, tokens) = app.usage.dayProvider(LocalDate.now(), providerId)
        return budget.over(tokens, requests)
    }

    suspend fun blockFor(route: DshRoute): Int? {
        if (overBudget(route.provider)) return R.string.provider_budget_exceeded
        val hasKey = app.dshProviders.hasKey(route.provider)
        val account = usesAccount(route.provider, hasKey)
        val needsKey = app.dshProviders.catalog().definitions().firstOrNull { it.id == route.provider }?.requiresKey ?: true
        val signedIn = if (account) probeEngine(app).signedIn else null
        return credentialBlock(account, signedIn, needsKey, hasKey)
    }
}
