package dev.clavent.siteapi

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** Calls made for one recipe on one local day (epoch day). */
@Serializable
data class DayUse(val day: Long, val count: Int)

/** Everything the site API keeps: the recipes and today's call counts. */
@Serializable
data class SiteApiDoc(
    val recipes: List<SiteRecipe> = emptyList(),
    val usage: Map<String, DayUse> = emptyMap(),
)

/**
 * `siteapi/recipes.json` under filesDir (ADR-0102 §3). One JSON file, written atomically; a file that cannot
 * be read is copied to `.bak` and the store starts empty, so a damaged file is never silently overwritten.
 */
class SiteRecipeStore(
    private val file: File,
) {
    private val json =
        Json {
            ignoreUnknownKeys = true
            prettyPrint = false
        }
    private var doc: SiteApiDoc? = null

    @Synchronized
    fun all(): List<SiteRecipe> = open().recipes

    @Synchronized
    fun get(id: String): SiteRecipe? = open().recipes.firstOrNull { it.id == id }

    @Synchronized
    fun put(recipe: SiteRecipe) {
        val current = open()
        val others = current.recipes.filterNot { it.id == recipe.id }
        write(current.copy(recipes = others + recipe))
    }

    /** Changes a recipe that is still there; a recipe deleted meanwhile stays deleted. */
    @Synchronized
    fun update(
        id: String,
        change: (SiteRecipe) -> SiteRecipe,
    ): SiteRecipe? {
        val next = change(get(id) ?: return null)
        put(next)
        return next
    }

    @Synchronized
    fun remove(id: String): Boolean {
        val current = open()
        if (current.recipes.none { it.id == id }) return false
        write(current.copy(recipes = current.recipes.filterNot { it.id == id }, usage = current.usage - id))
        return true
    }

    /** Calls already made for [id] on [day]. */
    @Synchronized
    fun usedOn(
        id: String,
        day: Long,
    ): Int = open().usage[id]?.takeIf { it.day == day }?.count ?: 0

    @Synchronized
    fun countCall(
        id: String,
        day: Long,
    ) {
        val current = open()
        val used = usedOn(id, day)
        write(current.copy(usage = current.usage + (id to DayUse(day, used + 1))))
    }

    private fun open(): SiteApiDoc {
        doc?.let { return it }
        val loaded = load()
        doc = loaded
        return loaded
    }

    private fun write(next: SiteApiDoc) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(SiteApiDoc.serializer(), next))
        if (!tmp.renameTo(file)) {
            file.delete()
            check(tmp.renameTo(file)) { "recipes.json not written" }
        }
        doc = next
    }

    private fun load(): SiteApiDoc {
        if (!file.isFile) return SiteApiDoc()
        return runCatching { json.decodeFromString(SiteApiDoc.serializer(), file.readText()) }.getOrElse {
            runCatching { file.copyTo(File(file.parentFile, "${file.name}.bak"), overwrite = true) }
            SiteApiDoc()
        }
    }
}
