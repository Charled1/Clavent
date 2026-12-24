package dev.clavent.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Exponential smoothing and easing helpers shared by the holder and the draw passes. */
object MikrokosmosMath {
    private const val SMOOTH_K = 3f

    fun damp(
        dtMs: Float,
        tauMs: Float,
    ): Float = (1 - exp(-dtMs / tauMs)).toFloat()

    fun easeOutCubic(t: Float): Float {
        val u = 1 - t
        return 1 - u * u * u
    }

    fun smooth(t: Float): Float = t * t * (SMOOTH_K - 2 * t)
}

/** One frame of animation input: time, step, mode and primary node, bundled to keep signatures short. */
data class MikrokosmosFrame(val nowMs: Long, val dtMs: Float, val mode: MikrokosmosMode, val primary: Int)

/**
 * Mutable animation state kept outside snapshot state: the withFrameNanos loop mutates it, the Canvas
 * reads it in draw. Positions ease toward the layout targets with the design's time constants
 * (COMPOSE-SPEC §5); packets flow only on active edges and stop dead in typing/waiting.
 */
class MikrokosmosHolder(private val labels: List<String>, val reduceMotion: Boolean) {
    class Packet(val from: Int, val to: Int, var t: Float, val speed: Float, val big: Boolean)

    val count: Int = labels.size
    var layout: MikrokosmosLayout.Result? = null
    val x = FloatArray(count)
    val y = FloatArray(count)
    val op = FloatArray(count)
    val bloom = FloatArray(count)
    val phase = FloatArray(count) { it * PHASE_STEP }
    val init = BooleanArray(count)
    val packets = mutableListOf<Packet>()
    val dust = MikrokosmosLayout.dust()
    private val rng = MikrokosmosLayout.Mulberry32(PACKET_SEED)

    // Snapshot-backed so the TalkBack hit boxes recompose on real state changes only (never per frame).
    var mode: MikrokosmosMode by mutableStateOf(MikrokosmosMode.IDLE)
    var primary: Int by mutableIntStateOf(-1)
    var motionAmp = 1f
    var spawnTimerMs = 0f
    var introStartMs = -1L
    var transitionUntilMs = 0L
    var flightStartMs = -1L
    var frozenSettled = false
    var dirty = true
    var hasDrawn = false
    var labelPrimary = -1
    var labelAbove = false
    var labelAlpha = 0f
    var prevLabelPrimary = -1
    var prevLabelAbove = false
    var prevLabelAlpha = 0f

    fun introActive(nowMs: Long): Boolean {
        val started = introStartMs >= 0L
        val within = started && nowMs - introStartMs < MikrokosmosPolicy.INTRO_MS
        return !reduceMotion && within
    }

    fun introProgress(
        i: Int,
        nowMs: Long,
    ): Float {
        if (reduceMotion) return 1f
        val norm = layout?.norms?.getOrNull(i) ?: 0f
        val elapsed = if (introStartMs < 0L) 0L else nowMs - introStartMs
        val p = (elapsed - norm * INTRO_DELAY_MS) / INTRO_NODE_MS
        return MikrokosmosMath.easeOutCubic(p.coerceIn(0f, 1f))
    }

    fun opacityTarget(
        modeNow: MikrokosmosMode,
        primaryNow: Int,
        i: Int,
    ): Float =
        when {
            i == primaryNow -> 1f
            modeNow == MikrokosmosMode.TYPING -> if (primaryNow >= 0) OPACITY_TYPING_MATCHED else OPACITY_TYPING_NONE
            modeNow == MikrokosmosMode.WORKING || modeNow == MikrokosmosMode.WAITING -> OPACITY_DIM
            else -> 1f
        }

    fun attachLayout(l: MikrokosmosLayout.Result) {
        if (layout === l && !reduceMotion) return
        val first = layout == null
        layout = l
        for (i in 0 until count) {
            val p = l.points.getOrNull(i) ?: continue
            when {
                reduceMotion || frozenSettled -> {
                    x[i] = p.x
                    y[i] = p.y
                    op[i] = opacityTarget(mode, primary, i)
                    init[i] = true
                }
                first -> {
                    x[i] = l.widthDp / 2
                    y[i] = l.heightDp / 2
                    op[i] = 0f
                    init[i] = false
                }
                else -> init[i] = false
            }
        }
        labelPrimary = primary
        if (reduceMotion) labelAlpha = 1f
        prevLabelAlpha = 0f
        labelAbove = primary in labels.indices && MikrokosmosLayout.labelAbove(primary, l, labels[primary])
        dirty = true
    }

    fun pollChange(
        nowMs: Long,
        modeNow: MikrokosmosMode,
        primaryNow: Int,
    ): Boolean {
        var changed = false
        var modeChanged = false
        if (modeNow != mode) {
            mode = modeNow
            packets.clear()
            spawnTimerMs = 0f
            modeChanged = true
            changed = true
        }
        if (primaryNow != primary) {
            primary = primaryNow
            changed = true
            prevLabelPrimary = labelPrimary
            prevLabelAbove = labelAbove
            prevLabelAlpha = labelAlpha
            labelPrimary = primaryNow
            labelAlpha = 0f
            val l = layout
            labelAbove =
                if (l != null && primaryNow in labels.indices) {
                    MikrokosmosLayout.labelAbove(primaryNow, l, labels[primaryNow])
                } else {
                    false
                }
            val flightReady =
                primaryNow in labels.indices && modeNow == MikrokosmosMode.IDLE && !reduceMotion && !introActive(nowMs)
            flightStartMs = if (flightReady) nowMs else -1L
            if (!modeChanged) transitionUntilMs = maxOf(transitionUntilMs, nowMs + TRANSITION_PRIMARY_MS)
        }
        if (modeChanged) transitionUntilMs = nowMs + TRANSITION_MODE_MS
        if (changed) {
            frozenSettled = false
            dirty = true
        }
        return changed
    }

    fun shouldDraw(
        nowMs: Long,
        changed: Boolean,
        fadeRunning: Boolean,
        lastDrawMs: Long,
    ): Boolean {
        val interval =
            MikrokosmosPolicy.frameIntervalMs(
                reduceMotion = false,
                inTransition = introActive(nowMs) || nowMs < transitionUntilMs || nowMs - flightStartMs in 0..FLIGHT_MS,
            )
        return when {
            layout == null -> false
            reduceMotion -> changed || dirty || fadeRunning || !hasDrawn
            frozenSettled && !changed -> false
            lastDrawMs == 0L -> true
            else -> nowMs - lastDrawMs >= interval
        }
    }

    fun advance(frame: MikrokosmosFrame) {
        val l = layout ?: return
        if (introStartMs < 0L) introStartMs = frame.nowMs
        val target = MikrokosmosState.motionTarget(frame.mode)
        if (!reduceMotion) motionAmp += (target - motionAmp) * MikrokosmosMath.damp(frame.dtMs, MOTION_TAU_MS)
        var maxMove = 0f
        for (i in 0 until count) maxMove = max(maxMove, advanceNode(i, l, frame))
        stepPackets(frame)
        if (reduceMotion) {
            labelAlpha = 1f
            prevLabelAlpha = 0f
        } else {
            labelAlpha = min(1f, labelAlpha + frame.dtMs / LABEL_FADE_MS)
            prevLabelAlpha = max(0f, prevLabelAlpha - frame.dtMs / LABEL_FADE_MS)
        }
        val calmMode = frame.mode == MikrokosmosMode.TYPING || frame.mode == MikrokosmosMode.WAITING
        if (!reduceMotion && calmMode) {
            val pastTransition = frame.nowMs >= transitionUntilMs
            val still = maxMove < FREEZE_MOVE_DP
            val ampSettled = abs(motionAmp - target) < FREEZE_AMP
            val settled = pastTransition && still
            if (settled && ampSettled && !introActive(frame.nowMs)) {
                frozenSettled = true
            }
        }
        dirty = false
        hasDrawn = true
    }

    private fun advanceNode(
        i: Int,
        l: MikrokosmosLayout.Result,
        frame: MikrokosmosFrame,
    ): Float {
        val p = l.points[i]
        val amp = if (reduceMotion) 0f else motionAmp
        val txw = p.x + sin(frame.nowMs * BREATHE_X_FREQ + phase[i]) * BREATHE_X_DP * amp
        val tyw = p.y + cos(frame.nowMs * BREATHE_Y_FREQ + phase[i] * PHASE_Y_FACTOR) * BREATHE_Y_DP * amp
        var move = 0f
        when {
            reduceMotion -> {
                x[i] = p.x
                y[i] = p.y
                op[i] = opacityTarget(frame.mode, frame.primary, i)
                init[i] = true
            }
            introActive(frame.nowMs) -> {
                val prog = introProgress(i, frame.nowMs)
                // Unfurl in a spiral, ending exactly on the hit-tested application centres.
                val angle = (1f - prog) * 1.25f
                val dx = txw - l.widthDp / 2
                val dy = tyw - l.heightDp / 2
                x[i] = l.widthDp / 2 + (dx * cos(angle) - dy * sin(angle)) * prog
                y[i] = l.heightDp / 2 + (dx * sin(angle) + dy * cos(angle)) * prog
                init[i] = true
            }
            !init[i] -> {
                x[i] = txw
                y[i] = tyw
                init[i] = true
            }
            else -> {
                val k = MikrokosmosMath.damp(frame.dtMs, POSITION_TAU_MS)
                val mx = (txw - x[i]) * k
                val my = (tyw - y[i]) * k
                x[i] += mx
                y[i] += my
                move = abs(mx) + abs(my)
            }
        }
        if (bloom[i] > 0f) bloom[i] = max(0f, bloom[i] - frame.dtMs / BLOOM_MS)
        val opTarget = opacityTarget(frame.mode, frame.primary, i)
        op[i] =
            when {
                reduceMotion -> opTarget
                introActive(frame.nowMs) -> opTarget * (INTRO_OP_BASE + INTRO_OP_SPAN * introProgress(i, frame.nowMs))
                else -> op[i] + (opTarget - op[i]) * MikrokosmosMath.damp(frame.dtMs, OPACITY_TAU_MS)
            }
        return move
    }

    private fun stepPackets(frame: MikrokosmosFrame) {
        val packetsOff = !MikrokosmosPolicy.allowsPackets(frame.mode, reduceMotion, frozenSettled)
        if (packetsOff || introActive(frame.nowMs)) return
        spawnTimerMs -= frame.dtMs
        val rate = if (frame.mode == MikrokosmosMode.WORKING) PACKET_RATE_WORKING_MS else PACKET_RATE_IDLE_MS
        if (spawnTimerMs <= 0f) {
            spawnTimerMs = rate * (PACKET_RATE_JITTER_LO + rng.next().toFloat() * PACKET_RATE_JITTER_SPAN)
            spawnAmbient(frame)
        }
        val speedUp = if (frame.mode == MikrokosmosMode.WORKING) PACKET_WORKING_SPEED else 1f
        for (pk in packets) pk.t += pk.speed * frame.dtMs / PACKET_EDGE_MS * speedUp
        packets.removeAll { it.t >= 1f }
    }

    private fun spawnAmbient(frame: MikrokosmosFrame) {
        val budget = MikrokosmosPolicy.packetBudget(frame.mode)
        val ready = packets.size < budget && frame.primary in labels.indices

        fun addPacket(
            from: Int,
            to: Int,
            big: Boolean,
        ) {
            packets.add(Packet(from, to, 0f, (PACKET_SPEED_BASE + rng.next() * PACKET_SPEED_SPAN).toFloat(), big))
        }
        when {
            !ready -> Unit
            frame.mode == MikrokosmosMode.WORKING -> addPacket(-1, frame.primary, rng.next() < CHANCE_BIG_WORKING)
            rng.next() < CHANCE_CORE -> addPacket(-1, frame.primary, rng.next() < CHANCE_BIG_IDLE)
            else -> {
                val nb = MikrokosmosLayout.neighbours(frame.primary, count)
                if (nb.isNotEmpty()) {
                    var from = frame.primary
                    var to = nb[min(nb.lastIndex, (rng.next() * nb.size).toInt())]
                    if (rng.next() < CHANCE_SWAP) {
                        val tmp = from
                        from = to
                        to = tmp
                    }
                    addPacket(from, to, false)
                }
            }
        }
    }

    companion object {
        private const val PHASE_STEP = 1.37f
        private const val PHASE_Y_FACTOR = 1.3f
        private const val BREATHE_X_DP = 2.6f
        private const val BREATHE_Y_DP = 2.2f
        private const val BREATHE_X_FREQ = 0.0005f
        private const val BREATHE_Y_FREQ = 0.00042f
        private const val POSITION_TAU_MS = 160f
        private const val OPACITY_TAU_MS = 150f
        private const val MOTION_TAU_MS = 140f
        private const val BLOOM_MS = 1100f
        private const val INTRO_DELAY_MS = 620f
        private const val INTRO_NODE_MS = 580f
        private const val LABEL_FADE_MS = 400f
        private const val PACKET_EDGE_MS = 900f
        private const val PACKET_RATE_IDLE_MS = 240f
        private const val PACKET_RATE_WORKING_MS = 95f
        private const val PACKET_RATE_JITTER_LO = 0.65f
        private const val PACKET_RATE_JITTER_SPAN = 0.7f
        private const val PACKET_WORKING_SPEED = 1.85f
        private const val PACKET_SPEED_BASE = 0.55
        private const val PACKET_SPEED_SPAN = 0.5
        private const val PACKET_SEED = 20261212
        private const val CHANCE_CORE = 0.55
        private const val CHANCE_BIG_IDLE = 0.18
        private const val CHANCE_BIG_WORKING = 0.22
        private const val CHANCE_SWAP = 0.5
        private const val TRANSITION_PRIMARY_MS = 900L
        private const val TRANSITION_MODE_MS = 1100L
        private const val OPACITY_TYPING_MATCHED = 0.38f
        private const val OPACITY_TYPING_NONE = 0.65f
        private const val OPACITY_DIM = 0.5f
        private const val INTRO_OP_BASE = 0.15f
        private const val INTRO_OP_SPAN = 0.85f
        private const val FREEZE_MOVE_DP = 0.15f
        private const val FREEZE_AMP = 0.02f
    }
}
