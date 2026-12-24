package dev.clavent.engine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * The user-tunable agent guard limits (Settings › Agent limits): per-class tool-call budgets
 * (shape / similar / per-minute window / per-turn), the turn step budget, the loop-continue
 * question timeout, the browser idle close minutes and the subagent tree caps (greatest depth
 * below the root / how many subagents may run at once). Defaults are exactly the values the guard
 * ran with before they became parametric; every value carries a hard clamp range so neither a
 * stale client nor a careless slider can disable the guard, and OUTWARD can never loosen past
 * about twice its defaults. The same ranges are hard-clamped again in the engine
 * (repeat-guard.js LIMIT_RANGES) — keep the two in sync.
 *
 * [browserIdleMinutes] is Kotlin-side only (the browser activity); it is stored with the rest but
 * never sent to the engine. Hardline, policy and approval rules are not part of this class.
 */
data class AgentLimits(
    val readShapeLimit: Int = DEFAULT_READ_SHAPE_LIMIT,
    val readSimilarLimit: Int = DEFAULT_READ_SIMILAR_LIMIT,
    val readToolWindowLimit: Int = DEFAULT_READ_TOOL_WINDOW_LIMIT,
    val readToolTurnLimit: Int = DEFAULT_READ_TOOL_TURN_LIMIT,
    val writeShapeLimit: Int = DEFAULT_WRITE_SHAPE_LIMIT,
    val writeSimilarLimit: Int = DEFAULT_WRITE_SIMILAR_LIMIT,
    val writeToolWindowLimit: Int = DEFAULT_WRITE_TOOL_WINDOW_LIMIT,
    val writeToolTurnLimit: Int = DEFAULT_WRITE_TOOL_TURN_LIMIT,
    val outwardShapeLimit: Int = DEFAULT_OUTWARD_SHAPE_LIMIT,
    val outwardSimilarLimit: Int = DEFAULT_OUTWARD_SIMILAR_LIMIT,
    val outwardToolWindowLimit: Int = DEFAULT_OUTWARD_TOOL_WINDOW_LIMIT,
    val outwardToolTurnLimit: Int = DEFAULT_OUTWARD_TOOL_TURN_LIMIT,
    val outwardWindowLimit: Int = DEFAULT_OUTWARD_WINDOW_LIMIT,
    val outwardTurnLimit: Int = DEFAULT_OUTWARD_TURN_LIMIT,
    val phoneShapeLimit: Int = DEFAULT_PHONE_SHAPE_LIMIT,
    val phoneSimilarLimit: Int = DEFAULT_PHONE_SIMILAR_LIMIT,
    val phoneToolWindowLimit: Int = DEFAULT_PHONE_TOOL_WINDOW_LIMIT,
    val phoneToolTurnLimit: Int = DEFAULT_PHONE_TOOL_TURN_LIMIT,
    val stepLimit: Int = DEFAULT_STEP_LIMIT,
    val loopContinueTimeoutSec: Int = DEFAULT_LOOP_TIMEOUT_SEC,
    val browserIdleMinutes: Int = DEFAULT_BROWSER_IDLE_MINUTES,
    val subagentMaxDepth: Int = DEFAULT_SUBAGENT_MAX_DEPTH,
    val subagentMaxParallel: Int = DEFAULT_SUBAGENT_MAX_PARALLEL,
) {
    /** Every knob coerced into its hard range. */
    fun clamped(): AgentLimits =
        copy(
            readShapeLimit = readShapeLimit.coerceIn(READ_SHAPE_RANGE),
            readSimilarLimit = readSimilarLimit.coerceIn(READ_SIMILAR_RANGE),
            readToolWindowLimit = readToolWindowLimit.coerceIn(READ_TOOL_WINDOW_RANGE),
            readToolTurnLimit = readToolTurnLimit.coerceIn(READ_TOOL_TURN_RANGE),
            writeShapeLimit = writeShapeLimit.coerceIn(WRITE_SHAPE_RANGE),
            writeSimilarLimit = writeSimilarLimit.coerceIn(WRITE_SIMILAR_RANGE),
            writeToolWindowLimit = writeToolWindowLimit.coerceIn(WRITE_TOOL_WINDOW_RANGE),
            writeToolTurnLimit = writeToolTurnLimit.coerceIn(WRITE_TOOL_TURN_RANGE),
            outwardShapeLimit = outwardShapeLimit.coerceIn(OUTWARD_SHAPE_RANGE),
            outwardSimilarLimit = outwardSimilarLimit.coerceIn(OUTWARD_SIMILAR_RANGE),
            outwardToolWindowLimit = outwardToolWindowLimit.coerceIn(OUTWARD_TOOL_WINDOW_RANGE),
            outwardToolTurnLimit = outwardToolTurnLimit.coerceIn(OUTWARD_TOOL_TURN_RANGE),
            outwardWindowLimit = outwardWindowLimit.coerceIn(OUTWARD_WINDOW_RANGE),
            outwardTurnLimit = outwardTurnLimit.coerceIn(OUTWARD_TURN_RANGE),
            phoneShapeLimit = phoneShapeLimit.coerceIn(PHONE_SHAPE_RANGE),
            phoneSimilarLimit = phoneSimilarLimit.coerceIn(PHONE_SIMILAR_RANGE),
            phoneToolWindowLimit = phoneToolWindowLimit.coerceIn(PHONE_TOOL_WINDOW_RANGE),
            phoneToolTurnLimit = phoneToolTurnLimit.coerceIn(PHONE_TOOL_TURN_RANGE),
            stepLimit = stepLimit.coerceIn(STEP_RANGE),
            loopContinueTimeoutSec = loopContinueTimeoutSec.coerceIn(LOOP_TIMEOUT_RANGE),
            browserIdleMinutes = browserIdleMinutes.coerceIn(BROWSER_IDLE_RANGE),
            subagentMaxDepth = subagentMaxDepth.coerceIn(SUBAGENT_DEPTH_RANGE),
            subagentMaxParallel = subagentMaxParallel.coerceIn(SUBAGENT_PARALLEL_RANGE),
        )

    /** The engine wire object for `android/session/permission` (`limits`): nested per class, clamped,
     *  without the Kotlin-only browser idle. Unknown keys on the way back are ignored by the engine. */
    fun toJsonObject(): JsonObject {
        val limits = clamped()
        return buildJsonObject {
            put(
                "read",
                buildJsonObject {
                    put("shapeLimit", limits.readShapeLimit)
                    put("similarLimit", limits.readSimilarLimit)
                    put("toolWindowLimit", limits.readToolWindowLimit)
                    put("toolTurnLimit", limits.readToolTurnLimit)
                },
            )
            put(
                "write",
                buildJsonObject {
                    put("shapeLimit", limits.writeShapeLimit)
                    put("similarLimit", limits.writeSimilarLimit)
                    put("toolWindowLimit", limits.writeToolWindowLimit)
                    put("toolTurnLimit", limits.writeToolTurnLimit)
                },
            )
            put(
                "outward",
                buildJsonObject {
                    put("shapeLimit", limits.outwardShapeLimit)
                    put("similarLimit", limits.outwardSimilarLimit)
                    put("toolWindowLimit", limits.outwardToolWindowLimit)
                    put("toolTurnLimit", limits.outwardToolTurnLimit)
                    put("outwardWindowLimit", limits.outwardWindowLimit)
                    put("outwardTurnLimit", limits.outwardTurnLimit)
                },
            )
            put(
                "phone",
                buildJsonObject {
                    put("shapeLimit", limits.phoneShapeLimit)
                    put("similarLimit", limits.phoneSimilarLimit)
                    put("toolWindowLimit", limits.phoneToolWindowLimit)
                    put("toolTurnLimit", limits.phoneToolTurnLimit)
                },
            )
            put("stepLimit", limits.stepLimit)
            put("loopContinueTimeoutSec", limits.loopContinueTimeoutSec)
            put("subagentMaxDepth", limits.subagentMaxDepth)
            put("subagentMaxParallel", limits.subagentMaxParallel)
        }
    }

    /** The persisted form: the wire object plus the Kotlin-only browser idle minutes. */
    fun encodeStored(): String {
        val stored = toJsonObject().toMutableMap()
        stored["browserIdleMinutes"] = JsonPrimitive(clamped().browserIdleMinutes)
        return JsonObject(stored).toString()
    }

    companion object {
        const val DEFAULT_READ_SHAPE_LIMIT = 10
        const val DEFAULT_READ_SIMILAR_LIMIT = 12
        const val DEFAULT_READ_TOOL_WINDOW_LIMIT = 12
        const val DEFAULT_READ_TOOL_TURN_LIMIT = 20
        const val DEFAULT_WRITE_SHAPE_LIMIT = 4
        const val DEFAULT_WRITE_SIMILAR_LIMIT = 4
        const val DEFAULT_WRITE_TOOL_WINDOW_LIMIT = 6
        const val DEFAULT_WRITE_TOOL_TURN_LIMIT = 10
        const val DEFAULT_OUTWARD_SHAPE_LIMIT = 3
        const val DEFAULT_OUTWARD_SIMILAR_LIMIT = 3
        const val DEFAULT_OUTWARD_TOOL_WINDOW_LIMIT = 3
        const val DEFAULT_OUTWARD_TOOL_TURN_LIMIT = 4
        const val DEFAULT_OUTWARD_WINDOW_LIMIT = 4
        const val DEFAULT_OUTWARD_TURN_LIMIT = 6
        const val DEFAULT_PHONE_SHAPE_LIMIT = 8
        const val DEFAULT_PHONE_SIMILAR_LIMIT = 10
        const val DEFAULT_PHONE_TOOL_WINDOW_LIMIT = 20
        const val DEFAULT_PHONE_TOOL_TURN_LIMIT = 40
        const val DEFAULT_STEP_LIMIT = 120
        const val DEFAULT_LOOP_TIMEOUT_SEC = 60
        const val DEFAULT_BROWSER_IDLE_MINUTES = 2
        const val DEFAULT_SUBAGENT_MAX_DEPTH = 3
        const val DEFAULT_SUBAGENT_MAX_PARALLEL = 4

        val READ_SHAPE_RANGE = 2..40
        val READ_SIMILAR_RANGE = 2..48
        val READ_TOOL_WINDOW_RANGE = 2..60
        val READ_TOOL_TURN_RANGE = 2..100
        val WRITE_SHAPE_RANGE = 1..20
        val WRITE_SIMILAR_RANGE = 1..20
        val WRITE_TOOL_WINDOW_RANGE = 1..30
        val WRITE_TOOL_TURN_RANGE = 1..50
        val OUTWARD_SHAPE_RANGE = 1..6
        val OUTWARD_SIMILAR_RANGE = 1..6
        val OUTWARD_TOOL_WINDOW_RANGE = 1..6
        val OUTWARD_TOOL_TURN_RANGE = 1..8
        val OUTWARD_WINDOW_RANGE = 1..8
        val OUTWARD_TURN_RANGE = 1..12
        val PHONE_SHAPE_RANGE = 2..50
        val PHONE_SIMILAR_RANGE = 2..60
        val PHONE_TOOL_WINDOW_RANGE = 2..100
        val PHONE_TOOL_TURN_RANGE = 10..150
        val STEP_RANGE = 30..400
        val LOOP_TIMEOUT_RANGE = 10..300
        val BROWSER_IDLE_RANGE = 1..30
        val SUBAGENT_DEPTH_RANGE = 1..5
        val SUBAGENT_PARALLEL_RANGE = 1..8

        /** Reads the nested wire/stored shape; unknown keys are ignored, missing or unusable
         *  values fall back to the defaults, and the result is clamped. Null means defaults. */
        fun fromJsonObject(obj: JsonObject?): AgentLimits {
            if (obj == null) return AgentLimits()

            fun num(
                group: String,
                key: String,
                fallback: Int,
            ): Int {
                val groupObject = obj[group] as? JsonObject ?: return fallback
                return (groupObject[key] as? JsonPrimitive)?.content?.toIntOrNull() ?: fallback
            }

            fun top(
                key: String,
                fallback: Int,
            ): Int = (obj[key] as? JsonPrimitive)?.content?.toIntOrNull() ?: fallback

            return AgentLimits(
                readShapeLimit = num("read", "shapeLimit", DEFAULT_READ_SHAPE_LIMIT),
                readSimilarLimit = num("read", "similarLimit", DEFAULT_READ_SIMILAR_LIMIT),
                readToolWindowLimit = num("read", "toolWindowLimit", DEFAULT_READ_TOOL_WINDOW_LIMIT),
                readToolTurnLimit = num("read", "toolTurnLimit", DEFAULT_READ_TOOL_TURN_LIMIT),
                writeShapeLimit = num("write", "shapeLimit", DEFAULT_WRITE_SHAPE_LIMIT),
                writeSimilarLimit = num("write", "similarLimit", DEFAULT_WRITE_SIMILAR_LIMIT),
                writeToolWindowLimit = num("write", "toolWindowLimit", DEFAULT_WRITE_TOOL_WINDOW_LIMIT),
                writeToolTurnLimit = num("write", "toolTurnLimit", DEFAULT_WRITE_TOOL_TURN_LIMIT),
                outwardShapeLimit = num("outward", "shapeLimit", DEFAULT_OUTWARD_SHAPE_LIMIT),
                outwardSimilarLimit = num("outward", "similarLimit", DEFAULT_OUTWARD_SIMILAR_LIMIT),
                outwardToolWindowLimit = num("outward", "toolWindowLimit", DEFAULT_OUTWARD_TOOL_WINDOW_LIMIT),
                outwardToolTurnLimit = num("outward", "toolTurnLimit", DEFAULT_OUTWARD_TOOL_TURN_LIMIT),
                outwardWindowLimit = num("outward", "outwardWindowLimit", DEFAULT_OUTWARD_WINDOW_LIMIT),
                outwardTurnLimit = num("outward", "outwardTurnLimit", DEFAULT_OUTWARD_TURN_LIMIT),
                phoneShapeLimit = num("phone", "shapeLimit", DEFAULT_PHONE_SHAPE_LIMIT),
                phoneSimilarLimit = num("phone", "similarLimit", DEFAULT_PHONE_SIMILAR_LIMIT),
                phoneToolWindowLimit = num("phone", "toolWindowLimit", DEFAULT_PHONE_TOOL_WINDOW_LIMIT),
                phoneToolTurnLimit = num("phone", "toolTurnLimit", DEFAULT_PHONE_TOOL_TURN_LIMIT),
                stepLimit = top("stepLimit", DEFAULT_STEP_LIMIT),
                loopContinueTimeoutSec = top("loopContinueTimeoutSec", DEFAULT_LOOP_TIMEOUT_SEC),
                browserIdleMinutes = top("browserIdleMinutes", DEFAULT_BROWSER_IDLE_MINUTES),
                subagentMaxDepth = top("subagentMaxDepth", DEFAULT_SUBAGENT_MAX_DEPTH),
                subagentMaxParallel = top("subagentMaxParallel", DEFAULT_SUBAGENT_MAX_PARALLEL),
            ).clamped()
        }

        /** The persisted form ([encodeStored]); anything unreadable means the defaults. */
        fun decodeStored(json: String?): AgentLimits {
            if (json.isNullOrBlank()) return AgentLimits()
            return runCatching { fromJsonObject(Json.parseToJsonElement(json).jsonObject) }.getOrDefault(AgentLimits())
        }
    }
}
