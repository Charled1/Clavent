package dev.clavent.ui.chat

import dev.clavent.R

/** What the agent is busy with, as a form the dots of [WorkCloud] take. */
internal enum class WorkShape { THINK, SEARCH, READ, WRITE, PHONE, WAIT }

/** The dots of one form; Blood counts on the same number and on the order of [WorkShape]. */
internal const val CLOUD_DOTS = 96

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
