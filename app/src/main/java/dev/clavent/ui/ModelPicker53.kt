package dev.clavent.ui

import dev.clavent.engine.Capability
import dev.clavent.engine.CapabilityPicks
import dev.clavent.engine.DshRoute
import dev.clavent.engine.MAX_BACKUP_ROUTES
import dev.clavent.engine.ProviderSpec
import dev.clavent.engine.cleanBackupRoutes
import dev.clavent.engine.routeKey

/**
 * Stitch 53b logic: the shared model picker's targets and its pure decisions — tags from real
 * facts only, search/filtering, the recent list derived from current assignments, the backup
 * pick validation, the masked key and the blank-key-edit rule. The sheet UI is in
 * ModelPickerSheet53.kt; the host (DshModelServices) applies picks per [PickerTarget].
 */

/** Which setting the shared picker writes to when the user applies a pick. */
internal sealed interface PickerTarget {
    data object Main : PickerTarget

    data object Light : PickerTarget

    data object Vision : PickerTarget

    /** One slot of the backup chain; a slot at the chain's end appends instead of replacing. */
    data class Backup(
        val slot: Int,
    ) : PickerTarget

    data class CapabilityKind(
        val capability: Capability,
    ) : PickerTarget
}

/** A model tag the picker may show: only facts the app actually knows about a model. */
internal enum class ModelTag { FREE, VISION }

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

/** One provider's models in the picker: its title, its vision flag (for tags) and its model ids. */
internal data class ModelPickerGroupUi(
    val providerId: String,
    val title: String,
    val visionCapable: Boolean,
    val models: List<String>,
    val visionByModel: Map<String, Boolean> = emptyMap(),
)

/**
 * The picker's groups: the DeepSeek account route first (one built-in model), then every
 * definition [include] accepts, with the models [modelsOf] offers for it.
 */
internal fun pickerGroups(
    definitions: List<ProviderSpec>,
    accountLabel: String,
    accountModel: String,
    include: (ProviderSpec) -> Boolean,
    modelsOf: (ProviderSpec) -> List<String>,
): List<ModelPickerGroupUi> =
    listOf(
        ModelPickerGroupUi(
            providerId = DshRoute.DEFAULT.provider,
            title = accountLabel,
            visionCapable = false,
            models = listOf(accountModel),
        ),
    ) + definitions.filter(include).map { spec ->
        ModelPickerGroupUi(
            providerId = spec.id,
            title = spec.displayName,
            visionCapable = spec.vision,
            models = modelsOf(spec).distinct(),
            visionByModel = spec.visionByModel,
        )
    }

/**
 * The groups the picker shows for a search [query] under a provider [filter] (null: all):
 * models match case-insensitively, groups left empty by the filter drop out.
 */
internal fun filteredPickerGroups(
    groups: List<ModelPickerGroupUi>,
    query: String,
    filter: String?,
): List<ModelPickerGroupUi> {
    val needle = query.trim().lowercase(java.util.Locale.ROOT)
    return groups
        .filter { filter == null || it.providerId == filter }
        .map { group ->
            if (needle.isEmpty()) {
                group
            } else {
                group.copy(models = group.models.filter { it.lowercase(java.util.Locale.ROOT).contains(needle) })
            }
        }.filter { it.models.isNotEmpty() }
}

/** The first model in [groups] whose route key is not in [excludedKeys], or null when none is. */
internal fun firstPickerRoute(
    groups: List<ModelPickerGroupUi>,
    excludedKeys: Set<String>,
): DshRoute? =
    groups.firstNotNullOfOrNull { group ->
        group.models.firstOrNull { model ->
            routeKey(DshRoute(group.providerId, model)) !in excludedKeys
        }?.let { model -> DshRoute(group.providerId, model) }
    }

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

/** One recently used route as the picker shows it: model, where it answers, its vision flag. */
internal data class ModelPickerRecentUi(
    val providerId: String,
    val providerTitle: String,
    val model: String,
    val visionCapable: Boolean,
)
