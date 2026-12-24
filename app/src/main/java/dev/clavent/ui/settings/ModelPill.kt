package dev.clavent.ui.settings

import dev.clavent.engine.Readiness

/**
 * What the settings-home status pill may say about the model (ROADMAP 3b-1): the engine being up is not the model
 * being callable.
 */
enum class ModelPill { READY, UNTRIED, UNAVAILABLE }

/**
 * The pill's model word from the engine's own health and the route's readiness (no network probe: readiness here
 * rests on the local credential state and the last recorded attempt, exactly like the Models page without its probe).
 */
fun modelPill(
    engineAlive: Boolean,
    readiness: Readiness,
): ModelPill =
    when {
        !engineAlive -> ModelPill.UNAVAILABLE
        readiness == Readiness.READY -> ModelPill.READY
        readiness == Readiness.UNTRIED -> ModelPill.UNTRIED
        else -> ModelPill.UNAVAILABLE
    }
