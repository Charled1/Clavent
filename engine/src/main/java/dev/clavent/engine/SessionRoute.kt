package dev.clavent.engine

/**
 * The model route a chat runs on (D.13): its own choice when it has one and it is still usable, else the Settings
 * default. [custom]: differs from the default (the picker marks it). [fellBack]: a saved choice could not be used.
 */
data class EffectiveRoute(
    val route: DshRoute,
    val custom: Boolean,
    val fellBack: Boolean,
)

fun effectiveRoute(
    saved: DshRoute?,
    default: DshRoute,
    usable: (DshRoute) -> Boolean,
): EffectiveRoute =
    when {
        saved == null -> EffectiveRoute(default, custom = false, fellBack = false)
        usable(saved) -> EffectiveRoute(saved, custom = saved != default, fellBack = false)
        else -> EffectiveRoute(default, custom = false, fellBack = true)
    }

/** A chat's route as one preference value: `provider\tmodel\teffort` (effort may be empty). */
object SessionRouteCodec {
    fun encode(r: DshRoute): String = "${r.provider}\t${r.model}\t${r.effort.orEmpty()}"

    fun decode(s: String?): DshRoute? {
        val parts = s?.split('\t') ?: return null
        if (parts.size != 3 || parts[0].isBlank() || parts[1].isBlank()) return null
        return DshRoute(parts[0], parts[1], parts[2].ifBlank { null })
    }
}
