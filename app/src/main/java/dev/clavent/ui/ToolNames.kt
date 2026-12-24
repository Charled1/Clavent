package dev.clavent.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.clavent.R

/** What each tool does, in the user's words; the lists where tools are allowed show these instead of their ids. */
private val TOOL_NAMES: Map<String, Int> =
    mapOf(
        "web_search" to R.string.tool_web_search,
        "web_fetch" to R.string.tool_web_fetch,
        "read" to R.string.tool_read,
        "read_image" to R.string.tool_read_image,
        "glob" to R.string.tool_glob,
        "grep" to R.string.tool_grep,
        "write" to R.string.tool_write,
        "edit" to R.string.tool_edit,
        "bash" to R.string.tool_bash,
        "android_shell" to R.string.tool_android_shell,
        "skill" to R.string.tool_skill,
        "budget_status" to R.string.tool_budget_status,
        "budget_outlook" to R.string.tool_budget_outlook,
        "budget_plan" to R.string.tool_budget_plan,
        "budget_fund" to R.string.tool_budget_fund,
        "budget_inbox" to R.string.tool_budget_inbox,
        "budget_balance" to R.string.tool_budget_balance,
        "budget_goals" to R.string.tool_budget_goals,
        "budget_limit" to R.string.tool_budget_limit,
        "budget_recurring" to R.string.tool_budget_recurring,
        "budget_export" to R.string.tool_budget_export,
        "budget_add" to R.string.tool_budget_add,
        "budget_edit" to R.string.tool_budget_edit,
        "budget_remove" to R.string.tool_budget_remove,
        "budget_saving" to R.string.tool_budget_saving,
        "budget_saving_move" to R.string.tool_budget_saving_move,
        "budget_goal_create" to R.string.tool_budget_goal_create,
        "budget_goal_set" to R.string.tool_budget_goal_set,
        "budget_goal_delete" to R.string.tool_budget_goal_delete,
        "calendar_events" to R.string.tool_calendar_events,
        "calendar_add" to R.string.tool_calendar_add,
        "calendar_update" to R.string.tool_calendar_update,
        "calendar_delete" to R.string.tool_calendar_delete,
        "screen_read" to R.string.tool_screen_read,
        "screen_do" to R.string.tool_screen_do,
        "screen_tap" to R.string.tool_screen_tap,
        "screen_type" to R.string.tool_screen_type,
        "screen_scroll" to R.string.tool_screen_scroll,
        "screen_swipe" to R.string.tool_screen_swipe,
        "screen_drag" to R.string.tool_screen_drag,
        "screen_pinch" to R.string.tool_screen_pinch,
        "screen_find_text" to R.string.tool_screen_find_text,
        "screen_key" to R.string.tool_screen_key,
        "screen_wait" to R.string.tool_screen_wait,
        "screen_capture" to R.string.tool_screen_capture,
        "screen_ocr" to R.string.tool_screen_ocr,
        "screen_handoff" to R.string.tool_screen_handoff,
        "doc_create" to R.string.tool_doc_create,
        "image_chart" to R.string.tool_image_chart,
        "media_generate_image" to R.string.tool_media_generate_image,
        "media_generate_video" to R.string.tool_media_generate_video,
        "media_video_status" to R.string.tool_media_video_status,
        "media_end_list" to R.string.tool_media_end_list,
        "media_end_save" to R.string.tool_media_end_save,
        "media_end_remove" to R.string.tool_media_end_remove,
        "notif_read" to R.string.tool_notif_read,
        "notif_reply" to R.string.tool_notif_reply,
        "task_create" to R.string.tool_task_create,
        "task_list" to R.string.tool_task_list,
    )

/** The words for [tool], with or without its server's prefix; null for a tool the app has no words for. */
@StringRes
internal fun toolNameRes(tool: String): Int? = TOOL_NAMES[tool.removePrefix("mcp__phone__")]

/** [tool] in the user's words; one that came from elsewhere keeps its own name. */
@Composable
internal fun toolName(tool: String): String = toolNameRes(tool)?.let { stringResource(it) } ?: tool

/** The tools of a mini app as one line, or [none]. */
@Composable
internal fun toolNames(
    tools: List<String>,
    none: String,
): String = tools.map { toolName(it) }.joinToString(", ").ifBlank { none }
