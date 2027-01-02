package dev.clavent.health

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.text.format.DateFormat
import android.view.View
import android.widget.RemoteViews
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.ui.nav.Destination
import java.text.NumberFormat
import java.util.Date
import java.util.Locale

/** Home screen part (ADR-0099): a glass that fills with the day, today's water and "+1 glass", without opening the app. */
class WaterWidget : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        manager: AppWidgetManager,
        ids: IntArray,
    ) {
        // The amounts live in the encrypted database, so the receiver reads them off the main thread and draws.
        context.sendBroadcast(Intent(context, WaterReceiver::class.java).setAction(WaterReceiver.ACTION_WAKE))
    }

    companion object {
        private const val DEFAULT_ML = 2000.0
        private const val ML_PER_L = 1000.0

        fun draw(
            context: Context,
            today: WaterToday?,
        ) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, WaterWidget::class.java))
            if (ids.isNotEmpty()) manager.updateAppWidget(ids, views(context, today))
        }

        /** [today] null: water is not tracked, so nothing can be added. */
        internal fun views(
            context: Context,
            today: WaterToday?,
        ): RemoteViews =
            RemoteViews(context.packageName, R.layout.widget_water).apply {
                setTextViewText(R.id.water_amount, amount(context, today))
                setTextViewText(R.id.water_last, last(context, today))
                setImageViewBitmap(R.id.water_glass, glass(context, today?.let { it.ml / (it.goalMl ?: DEFAULT_ML) } ?: 0.0))
                setViewVisibility(R.id.water_add, if (today == null) View.GONE else View.VISIBLE)
                setOnClickPendingIntent(R.id.water_root, openHealth(context))
                setOnClickPendingIntent(
                    R.id.water_add,
                    PendingIntent.getBroadcast(
                        context,
                        0,
                        Intent(context, WaterReceiver::class.java).setAction(WaterReceiver.ACTION_ADD),
                        PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
            }

        internal fun amount(
            context: Context,
            today: WaterToday?,
        ): String {
            if (today == null) return context.getString(R.string.health_metric_water)
            val f = NumberFormat.getNumberInstance(Locale.getDefault()).apply { maximumFractionDigits = 2 }
            val goal = today.goalMl ?: return context.getString(R.string.water_liters, f.format(today.ml / ML_PER_L))
            return context.getString(R.string.water_liters_of, f.format(today.ml / ML_PER_L), f.format(goal / ML_PER_L))
        }

        private fun last(
            context: Context,
            today: WaterToday?,
        ): String {
            if (today == null) return context.getString(R.string.water_untracked)
            val at = today.lastAt ?: return context.getString(R.string.water_nothing_yet)
            return context.getString(R.string.water_last, DateFormat.getTimeFormat(context).format(Date(at)))
        }

        /** The mockup's glass (42 × 52), filled from the bottom to [part] of the day. */
        internal fun glass(
            context: Context,
            part: Double,
        ): Bitmap {
            val k = context.resources.displayMetrics.density
            val bitmap = Bitmap.createBitmap((WIDTH * k).toInt(), (HEIGHT * k).toInt(), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap).apply { scale(k, k) }
            val shape =
                Path().apply {
                    moveTo(4f, 4f)
                    lineTo(38f, 4f)
                    lineTo(34f, 44f)
                    quadTo(33.5f, 48f, 29f, 48f)
                    lineTo(13f, 48f)
                    quadTo(8.5f, 48f, 8f, 44f)
                    close()
                }
            val top = axis(part, 1, TOP, BOTTOM, clip = true)
            canvas.save()
            canvas.clipPath(shape)
            canvas.drawRect(0f, top, WIDTH, HEIGHT, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.water_fill) })
            canvas.restore()
            canvas.drawPath(
                shape,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 2f
                    color = context.getColor(R.color.water_glass)
                },
            )
            return bitmap
        }

        private const val WIDTH = 42f
        private const val HEIGHT = 52f
        private const val TOP = 6f
        private const val BOTTOM = 48f

        fun openHealth(context: Context): PendingIntent =
            PendingIntent.getActivity(
                context,
                WaterNotifier.ID + 2,
                Intent(context, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_TAB, Destination.HEALTH.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
    }
}
