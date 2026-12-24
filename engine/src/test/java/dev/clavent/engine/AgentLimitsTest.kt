package dev.clavent.engine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Parametric agent limits (Settings › Agent limits): defaults, hard clamps, wire shape. */
class AgentLimitsTest {
    @Test
    fun defaultsMatchTodaysGuardValues() {
        val limits = AgentLimits()
        assertEquals(10, limits.readShapeLimit)
        assertEquals(12, limits.readSimilarLimit)
        assertEquals(12, limits.readToolWindowLimit)
        assertEquals(20, limits.readToolTurnLimit)
        assertEquals(4, limits.writeShapeLimit)
        assertEquals(4, limits.writeSimilarLimit)
        assertEquals(6, limits.writeToolWindowLimit)
        assertEquals(10, limits.writeToolTurnLimit)
        assertEquals(3, limits.outwardShapeLimit)
        assertEquals(3, limits.outwardSimilarLimit)
        assertEquals(3, limits.outwardToolWindowLimit)
        assertEquals(4, limits.outwardToolTurnLimit)
        assertEquals(4, limits.outwardWindowLimit)
        assertEquals(6, limits.outwardTurnLimit)
        assertEquals(8, limits.phoneShapeLimit)
        assertEquals(10, limits.phoneSimilarLimit)
        assertEquals(20, limits.phoneToolWindowLimit)
        assertEquals(40, limits.phoneToolTurnLimit)
        assertEquals(120, limits.stepLimit)
        assertEquals(60, limits.loopContinueTimeoutSec)
        assertEquals(2, limits.browserIdleMinutes)
        assertEquals(3, limits.subagentMaxDepth)
        assertEquals(4, limits.subagentMaxParallel)
    }

    @Test
    fun clampUsesHardRangesOnBothEnds() {
        val clamped =
            AgentLimits(
                readShapeLimit = 0,
                readToolTurnLimit = 5_000,
                phoneShapeLimit = -1,
                phoneToolTurnLimit = 9_999,
                stepLimit = 5,
                loopContinueTimeoutSec = 99_999,
                browserIdleMinutes = 0,
                subagentMaxDepth = 99,
                subagentMaxParallel = 0,
            ).clamped()
        assertEquals(AgentLimits.READ_SHAPE_RANGE.first, clamped.readShapeLimit)
        assertEquals(AgentLimits.READ_TOOL_TURN_RANGE.last, clamped.readToolTurnLimit)
        assertEquals(AgentLimits.PHONE_SHAPE_RANGE.first, clamped.phoneShapeLimit)
        assertEquals(150, clamped.phoneToolTurnLimit)
        assertEquals(AgentLimits.STEP_RANGE.first, clamped.stepLimit)
        assertEquals(AgentLimits.LOOP_TIMEOUT_RANGE.last, clamped.loopContinueTimeoutSec)
        assertEquals(AgentLimits.BROWSER_IDLE_RANGE.first, clamped.browserIdleMinutes)
        assertEquals(AgentLimits.SUBAGENT_DEPTH_RANGE.last, clamped.subagentMaxDepth)
        assertEquals(AgentLimits.SUBAGENT_PARALLEL_RANGE.first, clamped.subagentMaxParallel)
    }

    @Test
    fun outwardLimitsNeverLoosenPastAboutTwiceToday() {
        val clamped =
            AgentLimits(
                outwardShapeLimit = 1_000,
                outwardSimilarLimit = 1_000,
                outwardToolWindowLimit = 1_000,
                outwardToolTurnLimit = 1_000,
                outwardWindowLimit = 1_000,
                outwardTurnLimit = 1_000,
            ).clamped()
        assertEquals(6, clamped.outwardShapeLimit)
        assertEquals(6, clamped.outwardSimilarLimit)
        assertEquals(6, clamped.outwardToolWindowLimit)
        assertEquals(8, clamped.outwardToolTurnLimit)
        assertEquals(8, clamped.outwardWindowLimit)
        assertEquals(12, clamped.outwardTurnLimit)
    }

    @Test
    fun wireJsonIsNestedPerClassAndLeavesOutTheBrowserIdle() {
        val limits = AgentLimits(phoneToolTurnLimit = 77, browserIdleMinutes = 9).clamped()
        val wire = limits.toJsonObject()

        fun num(
            group: String,
            key: String,
        ) = wire[group]!!.jsonObject[key]!!.jsonPrimitive.content.toInt()

        assertEquals(77, num("phone", "toolTurnLimit"))
        assertEquals(8, num("phone", "shapeLimit"))
        assertEquals(6, num("outward", "outwardTurnLimit"))
        assertEquals(120, wire["stepLimit"]!!.jsonPrimitive.content.toInt())
        assertEquals(60, wire["loopContinueTimeoutSec"]!!.jsonPrimitive.content.toInt())
        assertEquals(3, wire["subagentMaxDepth"]!!.jsonPrimitive.content.toInt())
        assertEquals(4, wire["subagentMaxParallel"]!!.jsonPrimitive.content.toInt())
        assertFalse("browser idle is Kotlin-side only", wire.toString().contains("browser"))
    }

    @Test
    fun decodeIgnoresUnknownKeysAndClamps() {
        val raw =
            Json.parseToJsonElement(
                """{"phone":{"toolTurnLimit":5000,"bogus":1},"outward":{"toolTurnLimit":500},"nope":true}""",
            ).jsonObject
        val decoded = AgentLimits.fromJsonObject(raw)
        assertEquals(150, decoded.phoneToolTurnLimit)
        assertEquals(8, decoded.outwardToolTurnLimit)
        assertEquals(AgentLimits().readToolTurnLimit, decoded.readToolTurnLimit)
    }

    @Test
    fun subagentCapsDecodeAndClamp() {
        val raw =
            Json.parseToJsonElement("""{"subagentMaxDepth":99,"subagentMaxParallel":0}""").jsonObject
        val decoded = AgentLimits.fromJsonObject(raw)
        assertEquals(AgentLimits.SUBAGENT_DEPTH_RANGE.last, decoded.subagentMaxDepth)
        assertEquals(AgentLimits.SUBAGENT_PARALLEL_RANGE.first, decoded.subagentMaxParallel)
        val keptRaw = Json.parseToJsonElement("""{"subagentMaxDepth":2,"subagentMaxParallel":6}""").jsonObject
        val kept = AgentLimits.fromJsonObject(keptRaw)
        assertEquals(2, kept.subagentMaxDepth)
        assertEquals(6, kept.subagentMaxParallel)
    }

    @Test
    fun storedJsonRoundTrips() {
        val stored =
            AgentLimits(
                phoneToolTurnLimit = 55,
                browserIdleMinutes = 7,
                loopContinueTimeoutSec = 90,
                subagentMaxDepth = 2,
                subagentMaxParallel = 6,
            ).clamped()
        val encoded = stored.toJsonObject().toString()
        val decoded = AgentLimits.fromJsonObject(Json.parseToJsonElement(encoded).jsonObject)
        assertEquals(55, decoded.phoneToolTurnLimit)
        assertEquals(90, decoded.loopContinueTimeoutSec)
        // The browser idle is not part of the engine wire object; the store keeps it alongside (see encodeStored).
        assertEquals(7, AgentLimits.decodeStored(stored.encodeStored()).browserIdleMinutes)
        assertEquals(stored, AgentLimits.decodeStored(stored.encodeStored()))
        assertTrue(AgentLimits.decodeStored(null) == AgentLimits())
        assertTrue(AgentLimits.decodeStored("{broken") == AgentLimits())
    }
}
