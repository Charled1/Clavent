package dev.clavent.siteapi

import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.diag.DiagLog
import dev.clavent.proactive.CardSource
import dev.clavent.proactive.ProactiveCard
import dev.clavent.proactive.Route
import kotlinx.coroutines.CancellationException
import java.io.File

/** The one site API of the app (ADR-0102): recipes under `filesDir/siteapi/recipes.json`, the real page probe and network. */
object AndroidSiteApi {
    @Volatile private var instance: SiteApi? = null

    fun releaseRows(): Int = instance?.releaseRows() ?: 0

    @Synchronized
    fun get(app: ClaventApp): SiteApi =
        instance ?: SiteApi(
            store = SiteRecipeStore(File(app.filesDir, "siteapi/recipes.json")),
            fetcher = SiteFetcher(HttpUrlSiteTransport, audit = app.audit::write),
            probe = AndroidPageProbe(app),
        ).also { instance = it }
}

/** The background pass: tries the recipes whose site changed. The user hears of it only when no address was found. */
internal suspend fun repairSiteRecipes(app: ClaventApp) {
    val news =
        try {
            AndroidSiteApi.get(app).repairWaiting()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DiagLog.error("site-api", "repair pass failed", e)
            return
        }
    news.forEach { app.proactiveFeed.add(card(app, it)) }
}

private fun card(
    app: ClaventApp,
    news: RepairNews,
): ProactiveCard {
    val recipe = news.recipe
    val now = System.currentTimeMillis()
    return ProactiveCard(
        id = "site-api:${recipe.id}:${recipe.version}:${if (news.healed) "ok" else now}",
        source = CardSource.CONNECTOR,
        kind = "site-api:${recipe.id}",
        title = app.getString(if (news.healed) R.string.site_api_healed_title else R.string.site_api_broken_title, recipe.name),
        body = app.getString(if (news.healed) R.string.site_api_healed_body else R.string.site_api_broken_body),
        prompt = if (news.healed) null else app.getString(R.string.site_api_broken_prompt, recipe.name, recipe.id),
        createdAt = now,
        route = if (news.healed) Route.FEED else Route.NOTIFY,
    )
}
