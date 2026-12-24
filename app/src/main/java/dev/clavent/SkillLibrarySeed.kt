package dev.clavent

import dev.clavent.chat.SkillDrafts
import dev.clavent.chat.SkillImport
import dev.clavent.chat.SkillLibraryStore
import dev.clavent.chat.SkillShelf
import dev.clavent.diag.DiagLog

/**
 * Offers the bundled starter skills (assets/skill-library) as drafts, once: each preview goes through
 * the real importer, and [SkillLibraryStore.seedBundled] never resurrects a starter the user deleted.
 */
internal fun seedBundledSkillLibrary(app: ClaventApp) {
    runCatching {
        val previews =
            app.assets.list("skill-library").orEmpty()
                .filter { it.endsWith(".md") }
                .mapNotNull { name ->
                    val bytes = app.assets.open("skill-library/$name").use { it.readBytes() }
                    (SkillImport.parse(bytes) as? SkillImport.Result.Ok)?.preview
                }
        if (previews.isNotEmpty()) {
            SkillLibraryStore(app.filesDir).seedBundled(
                previews,
                SkillDrafts(app.filesDir),
                SkillShelf(app.filesDir).list().map { it.name }.toSet(),
            )
        }
    }.onFailure { DiagLog.error("skill-library", "seed bundled failed", it) }
}
