package dev.clavent.engine

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * How long one model can be told to think, as the engine knows it: [ids] in the engine's own words and order, empty
 * when there is nothing to choose; [usual] is what the model does when nobody says anything.
 */
@Serializable
data class ThinkLevels(val ids: List<String>, val usual: String? = null) {
    /** [effort] when this model has it; the engine leaves out any other one, so it is not shown as chosen either. */
    fun fitting(effort: String?): String = effort?.takeIf { it in ids }.orEmpty()

    /** The short thinking for a talk: "low" where the model has it; a model without it, or set even lower, keeps [effort]. */
    fun brief(effort: String?): String? =
        if (BRIEF in ids && (effort.isNullOrEmpty() || ids.indexOf(effort) > ids.indexOf(BRIEF))) BRIEF else effort

    companion object {
        private const val BRIEF = "low"

        /** What is offered while the engine has not said anything about a model yet. */
        val UNKNOWN = ThinkLevels(listOf("low", "medium", "high"))

        /** The engine's answer to `android/models/reasoning` by [routeKey]; a model it could not resolve is left out. */
        fun read(reply: JsonElement): Map<String, ThinkLevels> =
            ((reply as? JsonObject)?.get("models") as? JsonArray)
                .orEmpty()
                .mapNotNull { row ->
                    val model = row as? JsonObject ?: return@mapNotNull null
                    val efforts = model["efforts"] as? JsonArray ?: return@mapNotNull null
                    val provider = model.text("provider") ?: return@mapNotNull null
                    val id = model.text("model") ?: return@mapNotNull null
                    val levels = efforts.mapNotNull { (it as? JsonObject)?.text("id") }.distinct()
                    routeKey(DshRoute(provider, id)) to ThinkLevels(levels, model.text("defaultEffort")?.takeIf { it in levels })
                }.toMap()

        private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    }
}
