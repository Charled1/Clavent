package dev.clavent.ui.chat

import android.content.Context
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.tools.apps.InstalledApps

/**
 * The ideas the app map shows (call off the main thread): what was learned on this phone for each app
 * ([AtlasLearning]), with the bundled list (`assets/home_ideas`) only for apps nothing was learned for yet.
 */
internal fun loadAtlasIdeas(
    app: ClaventApp,
    ctx: Context,
    tr: Boolean,
): List<IdeaEntry> {
    val bundled =
        runCatching { ctx.assets.open("home_ideas/${if (tr) "tr" else "en"}.json").bufferedReader().use { it.readText() } }
            .map(HomeIdeas::parse).getOrDefault(emptyList())
    val learned = runCatching { app.notifications.atlasLearned.all() }.getOrDefault(emptyList())
    if (learned.isEmpty()) return bundled
    val apps = InstalledApps(ctx)
    val labels = HashMap<String, String>()
    return AtlasLearning.ideas(bundled, learned, System.currentTimeMillis()) { item ->
        val label = labels.getOrPut(item.pkg) { apps.label(item.pkg) ?: item.pkg }
        when (item.kind) {
            AtlasLearning.Kind.ASKED -> item.value
            AtlasLearning.Kind.MEDIA -> ctx.getString(R.string.atlas_learned_media, label, item.value)
            AtlasLearning.Kind.CONTACT -> ctx.getString(R.string.atlas_learned_contact, label, item.value)
        }
    }
}
