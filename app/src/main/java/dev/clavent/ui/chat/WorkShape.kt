package dev.clavent.ui.chat

import dev.clavent.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** What the agent is busy with, as a form the dots of [WorkCloud] take. */
internal enum class WorkShape { THINK, SEARCH, READ, WRITE, PHONE, WAIT }

private val searches = setOf(R.string.say_search_now, R.string.say_api_now)
private val writes =
    setOf(
        R.string.say_write_now, R.string.say_reply_now, R.string.say_draw_now, R.string.say_plan_now, R.string.say_own_write_now, R.string.say_calendar_write_now,
        R.string.say_budget_write_now, R.string.say_invest_write_now, R.string.say_health_write_now, R.string.say_remember_now, R.string.say_miniapp_now,
    )
private val touches =
    setOf(
        R.string.say_open_now, R.string.say_open_of_now, R.string.say_tap_now, R.string.say_tap_of_now, R.string.say_type_now, R.string.say_type_of_now,
        R.string.say_series_now, R.string.say_series_of_now, R.string.say_move_now, R.string.say_device_now, R.string.say_dismiss_now,
    )

/** Work that is neither read nor written, and work nobody has a form for, looks like thinking. */
private val thinks =
    setOf(
        R.string.say_other_now, R.string.say_shell_now, R.string.say_helper_now, R.string.say_wait_now, R.string.say_message_wait_now, R.string.say_cmd_wait_now,
        R.string.say_cmd_program_now, R.string.say_cmd_media_now, R.string.say_cmd_install_now, R.string.say_cmd_delete_now, R.string.say_tidy_now,
        R.string.say_own_now, R.string.say_done_now,
    )

internal fun workShape(head: WorkHead): WorkShape =
    when (head) {
        WorkHead.Waiting -> WorkShape.WAIT
        WorkHead.Thinking -> WorkShape.THINK
        is WorkHead.Doing ->
            when (head.voice.now) {
                in searches -> WorkShape.SEARCH
                in writes -> WorkShape.WRITE
                in touches -> WorkShape.PHONE
                in thinks -> WorkShape.THINK
                else -> WorkShape.READ
            }
    }

/** Where every dot stands: x and y in -1..1 from the middle, and how lit it is in 0..1. No memory is taken per frame. */
@Suppress("MagicNumber")
internal object WorkForms {
    const val DOTS = 96
    private const val TURN = (2 * PI).toFloat()
    private val golden = (PI * (3 - sqrt(5.0))).toFloat()

    private const val RINGS = 4
    private const val ROW = 12
    private const val ROWS = DOTS / ROW
    private const val LINES = 4
    private const val FRAME = 64
    private const val HALF_W = 0.44f
    private const val HALF_H = 0.86f

    /** Writes dot [i] of [shape] at [t] seconds into [out]: x, y, light. */
    fun place(
        shape: WorkShape,
        i: Int,
        t: Float,
        out: FloatArray,
    ) {
        when (shape) {
            WorkShape.THINK -> ball(i, t, out)
            WorkShape.SEARCH -> rings(i, t, out)
            WorkShape.READ -> page(i, t, out)
            WorkShape.WRITE -> lines(i, t, out)
            WorkShape.PHONE -> phone(i, t, out)
            WorkShape.WAIT -> ask(i, t, out)
        }
    }

    private fun FloatArray.set(
        x: Float,
        y: Float,
        light: Float,
    ) {
        this[0] = x
        this[1] = y
        this[2] = light.coerceIn(0f, 1f)
    }

    /** A ring that stands still and pulses; two dots share a place, so that it reads as dots and not as a line. */
    private fun ask(
        i: Int,
        t: Float,
        out: FloatArray,
    ) {
        val a = (i / 2) * 2 * TURN / DOTS
        out.set(0.78f * cos(a), 0.78f * sin(a), 0.7f + 0.3f * sin(t * 1.8f))
    }

    /** A turning ball that breathes. */
    private fun ball(
        i: Int,
        t: Float,
        out: FloatArray,
    ) {
        val y = 1 - 2 * (i + 0.5f) / DOTS
        val r = sqrt(1 - y * y)
        val a = i * golden + t * 0.6f
        val breath = 0.84f + 0.08f * sin(t * 1.6f + i * 0.35f)
        out.set(r * cos(a) * breath, y * breath, (r * sin(a) + 1) / 2)
    }

    /** Rings that spread from the middle and fade. */
    private fun rings(
        i: Int,
        t: Float,
        out: FloatArray,
    ) {
        val r = ((i % RINGS) / RINGS.toFloat() + t * 0.25f) % 1f
        val a = (i / RINGS) * TURN * RINGS / DOTS
        out.set(r * 0.95f * cos(a), r * 0.95f * sin(a), 1 - r * 0.9f)
    }

    /** A page whose lines light up from the top down. */
    private fun page(
        i: Int,
        t: Float,
        out: FloatArray,
    ) {
        val row = i / ROW
        val short = if (row % 4 == 3) 0.6f else 1f
        val x = -0.75f + 1.5f * (i % ROW) / (ROW - 1) * short
        out.set(x, -0.7f + 1.4f * row / (ROWS - 1), 1 - abs(row - (t * 3) % ROWS))
    }

    /** Lines that fill from the left like handwriting. */
    private fun lines(
        i: Int,
        t: Float,
        out: FloatArray,
    ) {
        val at = i * LINES / DOTS.toFloat()
        val line = at.toInt()
        val along = at - line
        val ahead = at > (t * 0.35f) % 1.25f * LINES
        val wave = if (ahead) 0f else 0.06f * sin(along * 26 + line)
        out.set(-0.8f + 1.6f * along * (if (line == LINES - 1) 0.6f else 1f), -0.54f + line * 0.36f + wave, if (ahead) 0f else 0.85f)
    }

    /** A phone with a finger's touch spreading on it. */
    private fun phone(
        i: Int,
        t: Float,
        out: FloatArray,
    ) {
        if (i < FRAME) {
            val d = (i / 2) * 2 * 4 * (HALF_W + HALF_H) / FRAME
            val w = 2 * HALF_W
            val h = 2 * HALF_H
            when {
                d < w -> out.set(d - HALF_W, -HALF_H, 0.7f)
                d < w + h -> out.set(HALF_W, d - w - HALF_H, 0.7f)
                d < 2 * w + h -> out.set(HALF_W - (d - w - h), HALF_H, 0.7f)
                else -> out.set(-HALF_W, HALF_H - (d - 2 * w - h), 0.7f)
            }
            return
        }
        val spread = (t * 0.8f) % 1f
        val r = 0.34f * spread * (if (i % 2 == 0) 1f else 0.55f)
        val a = (i - FRAME) * TURN / (DOTS - FRAME)
        out.set(0.08f + r * cos(a), 0.22f + r * sin(a), 1 - spread * 0.8f)
    }
}
