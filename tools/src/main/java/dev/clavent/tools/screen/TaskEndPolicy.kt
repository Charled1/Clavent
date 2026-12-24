package dev.clavent.tools.screen

import android.view.Display
import dev.clavent.shizuku.ShizukuShell.TaskRow

/** Media sessions are package-wide. Do not pause an app also present on another display. */
object TaskEndPolicy {
    fun toPause(
        background: Int?,
        rows: List<TaskRow>,
        launched: Set<String>,
        handedOver: Int?,
        playing: Set<String>,
    ): Set<String> {
        if (background == null || background == Display.DEFAULT_DISPLAY) return emptySet()
        val candidates = launched intersect playing
        val protected = rows.filter { it.displayId != background || it.taskId == handedOver }.map { it.packageName }.toSet()
        return rows.filter { it.displayId == background }.map { it.packageName }.toSet() intersect (candidates - protected)
    }
}
