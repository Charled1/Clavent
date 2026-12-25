package dev.clavent.quick

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Build
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import dev.clavent.R
import dev.clavent.assistant.VoiceModeActivity

class LiveTileService : TileService() {
    override fun onClick() {
        if (isLocked) unlockAndRun { openLive() } else openLive()
    }

    @Suppress("DEPRECATION")
    private fun openLive() {
        val intent = VoiceModeActivity.live(this)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            startActivityAndCollapse(intent)
        }
    }
}

class LiveWidget : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        manager: AppWidgetManager,
        ids: IntArray,
    ) {
        val launch = PendingIntent.getActivity(context, 0, VoiceModeActivity.live(context), PendingIntent.FLAG_IMMUTABLE)
        val views = RemoteViews(context.packageName, R.layout.widget_live)
        views.setOnClickPendingIntent(R.id.live_launch, launch)
        manager.updateAppWidget(ids, views)
    }
}
