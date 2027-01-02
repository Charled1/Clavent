package dev.clavent.ui

import dev.clavent.engine.Capability
import dev.clavent.engine.CapabilityPicks
import dev.clavent.engine.DshRoute
import dev.clavent.engine.MAX_BACKUP_ROUTES
import dev.clavent.engine.ModelFeature
import dev.clavent.engine.Support
import dev.clavent.engine.cleanBackupRoutes
import dev.clavent.engine.routeKey
import java.util.Locale

/*
 * The question "who does this work" without its page: which models are offered for it and in what order, what is said of
 * each from real facts only, and when a backup may be taken.
 */

/** Which setting the shared picker writes to when the user applies a pick. */
internal sealed interface PickerTarget {
    data object Main : PickerTarget

    data object Light : PickerTarget

    data object Vision : PickerTarget

    /** The model the helpers run on. */
    data object Helpers : PickerTarget

    /** One slot of the backup chain; a slot at the chain's end appends instead of replacing. */
    data class Backup(
        val slot: Int,
    ) : PickerTarget

    data class CapabilityKind(
        val capability: Capability,
    ) : PickerTarget
}

/** A model tag the picker may show: only facts the app actually knows about a model. */
internal enum class ModelTag { FREE, VISION, NO_TOOLS }

/** Tags of one model: "free" only for an id ending in "-free", "vision" from the resolved input capabilities. */
internal fun modelTags(
    modelId: String,
    visionCapable: Boolean,
): List<ModelTag> =
    buildList {
        if (modelId.endsWith(FREE_SUFFIX)) add(ModelTag.FREE)
        if (visionCapable) add(ModelTag.VISION)
    }

private const val FREE_SUFFIX = "-free"

/** Whether [spec] cannot answer until a key is saved — the one predicate every status line uses. */
internal fun providerNeedsKey(
    requiresKey: Boolean,
    hasKey: Boolean,
): Boolean = requiresKey && !hasKey

/**
 * What a key-edit dialog saves: the trimmed input, or null for "keep the key already saved".
 * A blank dialog must never silently delete a stored key (the old dialog started empty and a
 * blank save removed the key while the engine kept running on the old env until restart).
 */
internal fun keyToSave(typed: String): String? = typed.trim().ifBlank { null }

/** Masked key for display: bullets plus the last four characters at most, never the key itself. */
internal fun maskedKey(key: String?): String? {
    val clean = key?.trim().orEmpty()
    return when {
        clean.isEmpty() -> null
        clean.length <= MASK_TAIL -> BULLETS
        else -> BULLETS + clean.takeLast(MASK_TAIL)
    }
}

private const val MASK_TAIL = 4
private const val BULLETS = "••••••••"

/** One service's models as a question offers them. */
internal data class ModelPickerGroupUi(
    val providerId: String,
    val title: String,
    val models: List<String>,
)

/**
 * The routes the picker may offer as recently used: the ones currently assigned somewhere
 * (main, Hafif, Görme, backups, capability picks), distinct by route key, in that order.
 * Derived from the existing settings only — no new stored history.
 */
internal fun recentRoutes(
    main: DshRoute,
    light: DshRoute?,
    vision: DshRoute?,
    backups: List<DshRoute>,
    picks: CapabilityPicks,
): List<DshRoute> {
    val assigned =
        listOfNotNull(main, light, vision) + backups +
            Capability.entries.mapNotNull { picks.pick(it) }.map { DshRoute(it.provider, it.model) }
    return assigned.distinctBy(::routeKey)
}

/**
 * The backup chain after picking [candidate] for [slot]: replaces that slot, or appends when
 * the slot is the chain's end (below [MAX_BACKUP_ROUTES]). Null when the pick may not be a
 * backup (blank, the primary itself, or a duplicate of another slot).
 */
internal fun backupAfterPick(
    primary: DshRoute,
    shown: List<DshRoute>,
    slot: Int,
    candidate: DshRoute,
): List<DshRoute>? {
    val others = shown.filterIndexed { index, _ -> index != slot }
    val valid =
        candidate.provider.isNotBlank() && candidate.model.isNotBlank() &&
            routeKey(candidate) != routeKey(primary) &&
            others.none { routeKey(it) == routeKey(candidate) }
    val next =
        when {
            !valid -> null
            slot in shown.indices -> shown.mapIndexed { index, route -> if (index == slot) candidate else route }
            slot == shown.size && shown.size < MAX_BACKUP_ROUTES -> shown + candidate
            else -> null
        }
    val clean = next?.let { cleanBackupRoutes(primary, it) }
    return clean?.takeIf { cleaned -> cleaned.any { routeKey(it) == routeKey(candidate) } }
}

/** Whole percent of [limit] that [used] reaches (0 when unlimited); bars clamp separately. */
internal fun usagePercent(
    used: Long,
    limit: Long,
): Int = if (limit <= 0L) 0 else ((used.coerceAtLeast(0L) * PERCENT_BASE) / limit).toInt()

private const val PERCENT_BASE = 100L

/** What a section of the question holds. */
internal enum class ChoiceKind { RECENT, SERVICE, CAN, UNKNOWN, CANNOT }

/** One model that can be chosen; [known] when its own page can be opened. */
internal data class ChoiceRow(
    val route: DshRoute,
    val service: String,
    val tags: List<ModelTag> = emptyList(),
    val known: Boolean = true,
)

internal data class ChoiceSection(
    val key: String,
    val kind: ChoiceKind,
    val title: String,
    val rows: List<ChoiceRow>,
)

/**
 * The models of [groups] in the order they are worth looking at. Work that needs a skill ([feature]) puts those that have it
 * first, then those nobody can tell, then those that lack it; any other work goes by service, after the ones [recent]ly given work.
 */
internal fun choiceSections(
    groups: List<ModelPickerGroupUi>,
    feature: ModelFeature?,
    recent: List<DshRoute>,
    profileOf: (DshRoute) -> ProfileModel?,
): List<ChoiceSection> {
    fun row(
        group: ModelPickerGroupUi,
        model: String,
    ): ChoiceRow {
        val route = DshRoute(group.providerId, model)
        val profile = profileOf(route)
        val sees = profile?.finding(ModelFeature.VISION)?.state == Support.YES
        val noTools = feature == null && profile?.fits(ModelFeature.CHAT)?.state == Support.NO
        return ChoiceRow(route, group.title, modelTags(model, sees && feature != ModelFeature.VISION) + listOfNotNull(ModelTag.NO_TOOLS.takeIf { noTools }), profile != null)
    }
    val rows = groups.flatMap { group -> group.models.map { row(group, it) } }.distinctBy { it.route }.associateBy { it.route }
    if (feature != null) {
        val fits = profileSections(rows.keys.mapNotNull(profileOf), feature)
        return listOf(ChoiceKind.CAN to Support.YES, ChoiceKind.UNKNOWN to Support.UNKNOWN, ChoiceKind.CANNOT to Support.NO).map { (kind, support) ->
            ChoiceSection(kind.name, kind, "", fits[support].orEmpty().mapNotNull { rows[it.route] })
        }.filter { it.rows.isNotEmpty() }
    }
    val used = ChoiceSection(ChoiceKind.RECENT.name, ChoiceKind.RECENT, "", recent.mapNotNull { rows[it] }.distinct())
    return (listOf(used) + groups.map { g -> ChoiceSection("service-" + g.providerId, ChoiceKind.SERVICE, g.title, g.models.mapNotNull { rows[DshRoute(g.providerId, it)] }) })
        .filter { it.rows.isNotEmpty() }
}

/** [sections] with only the models whose name or service holds every word of [query]; what was used lately is not said twice. */
internal fun searched(
    sections: List<ChoiceSection>,
    query: String,
): List<ChoiceSection> {
    val words = query.lowercase(Locale.ROOT).split(' ').filter { it.isNotBlank() }
    if (words.isEmpty()) return sections
    return sections.filter { it.kind != ChoiceKind.RECENT }
        .map { s -> s.copy(rows = s.rows.filter { row -> (row.route.model + " " + row.service).lowercase(Locale.ROOT).let { text -> words.all { it in text } } }) }
        .filter { it.rows.isNotEmpty() }
}
