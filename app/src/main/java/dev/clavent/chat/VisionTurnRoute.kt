package dev.clavent.chat

import dev.clavent.engine.DshRoute
import dev.clavent.engine.EffectiveRoute
import dev.clavent.engine.resolveRoleRoute

/**
 * ROADMAP 3b-2: a turn that carries images runs on the Görme (vision) role route. A chat's own model choice
 * (the per-chat picker) always wins; without images, or with the role unset/unusable, the turn keeps its route.
 */
fun EffectiveRoute.withVisionRoute(
    hasImages: Boolean,
    configuredVision: DshRoute?,
    usable: (DshRoute) -> Boolean,
): EffectiveRoute =
    if (hasImages && !custom) {
        copy(route = resolveRoleRoute(configuredVision, route, usable), custom = false)
    } else {
        this
    }
