package dev.clavent.ui.home

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import dev.clavent.tools.calendar.CalEvent
import java.time.LocalDate
import java.time.ZoneId

/** Today's calendar instances (the same provider query as the calendar_events tool); null without permission. */
internal fun todayEvents(
    context: Context,
    today: LocalDate,
    zone: ZoneId,
): List<CalEvent>? {
    if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return null
    val begin = today.atStartOfDay(zone).toInstant().toEpochMilli()
    val end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val uri =
        CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, begin)
            ContentUris.appendId(it, end)
        }.build()
    val projection =
        arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.EVENT_ID,
        )
    val out = mutableListOf<CalEvent>()
    runCatching {
        context.contentResolver
            .query(uri, projection, null, null, "${CalendarContract.Instances.BEGIN} ASC")
            ?.use { c ->
                while (c.moveToNext() && out.size < MAX_EVENTS) {
                    out +=
                        CalEvent(
                            c.getString(COL_TITLE).orEmpty(),
                            c.getLong(COL_BEGIN),
                            c.getLong(COL_END),
                            c.getInt(COL_ALL_DAY) == 1,
                            c.getString(COL_LOCATION)?.takeIf { it.isNotBlank() },
                            c.getLong(COL_EVENT_ID),
                        )
                }
            }
    }
    return out
}

private const val MAX_EVENTS = 50
private const val COL_TITLE = 0
private const val COL_BEGIN = 1
private const val COL_END = 2
private const val COL_ALL_DAY = 3
private const val COL_LOCATION = 4
private const val COL_EVENT_ID = 5
