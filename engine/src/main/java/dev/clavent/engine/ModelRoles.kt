package dev.clavent.engine

/**
 * Model role cards (ROADMAP 3b-2): besides the Ana (main) route picked in Model services, two optional roles —
 * Hafif, a cheap model for small internal jobs (chat titles, summaries), and Görme, a vision-capable model for
 * screen and photo understanding. Both are optional: unset (or no longer usable) they fall back to the main
 * route at every use, here in [resolveRoleRoute]. Pure decisions only, like the backup chain next to it.
 *
 * [cleanRoleRoute]: a role route as it may be stored, trimmed, or null when either part is blank.
 */
fun cleanRoleRoute(route: DshRoute?): DshRoute? =
    route
        ?.takeIf { it.provider.isNotBlank() && it.model.isNotBlank() }
        ?.let { DshRoute(it.provider.trim(), it.model.trim(), it.effort?.trim()?.ifBlank { null }) }

/** The route a role actually runs on: its configured route when [usable], else the main [primary]. */
fun resolveRoleRoute(
    configured: DshRoute?,
    primary: DshRoute,
    usable: (DshRoute) -> Boolean,
): DshRoute {
    val clean = cleanRoleRoute(configured) ?: return primary
    return if (usable(clean)) clean else primary
}
