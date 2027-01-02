package dev.clavent.health.ui

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.widget.RemoteViews
import dev.clavent.ClaventApp
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.diag.DiagLog
import dev.clavent.health.HealthMetric
import dev.clavent.health.HealthRepo
import dev.clavent.signal.Deviations
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.settings.HEALTH_METRIC_LABELS
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.ZoneId

/** ADR-0113: the own days on the home screen, without one number: whoever looks over the shoulder learns nothing. */
class NormalWidget : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        manager: AppWidgetManager,
        ids: IntArray,
    ) {
        val app = context.applicationContext as? ClaventApp ?: return
        val pending = goAsync()
        app.scope.launch(Dispatchers.IO) {
            try {
                refresh(app, app.health, app.healthPrefs::tracked)
            } finally {
                pending?.finish()
            }
        }
    }

    companion object {
        private const val REQUEST = 0x57C0

        /** Reads nothing while the part is not on the home screen. */
        suspend fun refresh(
            context: Context,
            repo: HealthRepo,
            tracked: (HealthMetric) -> Boolean,
            now: Long = System.currentTimeMillis(),
            zone: ZoneId = ZoneId.systemDefault(),
        ) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, NormalWidget::class.java))
            if (ids.isEmpty()) return
            try {
                manager.updateAppWidget(ids, views(context, leading(repo, tracked, now, zone)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DiagLog.error("NormalWidget", "redraw failed", e)
            }
        }

        internal suspend fun leading(
            repo: HealthRepo,
            tracked: (HealthMetric) -> Boolean,
            now: Long,
            zone: ZoneId,
        ): Normal? =
            leadingNormal(
                Normal.METRICS.filter(tracked).mapNotNull { m -> normalOf(m, normalRows(repo, m, now), now, zone)?.let { m to it } }.toMap(),
            )

        internal fun views(
            context: Context,
            n: Normal?,
        ): RemoteViews =
            RemoteViews(context.packageName, R.layout.widget_normal).apply {
                setTextViewText(R.id.normal_say, say(context, n))
                setTextViewText(R.id.normal_what, what(context, n))
                setImageViewBitmap(R.id.normal_mound, picture(context, n))
                setViewVisibility(R.id.normal_measured, if (n?.metric == HealthMetric.BLOOD_PRESSURE) View.VISIBLE else View.GONE)
                val open = open(context, n?.metric)
                setOnClickPendingIntent(R.id.normal_root, open)
                setOnClickPendingIntent(R.id.normal_measured, open)
            }

        private fun say(
            context: Context,
            n: Normal?,
        ): String {
            if (n == null) return context.getString(R.string.health_widget_empty)
            if (n.usual == null) return context.getString(R.string.health_widget_soon)
            val text =
                when (n.spot) {
                    null -> R.string.health_nothing_today
                    Spot.INSIDE -> R.string.health_widget_inside
                    Spot.HIGH_END, Spot.LOW_END -> R.string.health_widget_edge
                    Spot.HIGH, Spot.LOW -> R.string.health_widget_outside
                }
            return context.getString(text)
        }

        private fun what(
            context: Context,
            n: Normal?,
        ): String {
            if (n == null) return context.getString(R.string.health_widget_label)
            val name = context.getString(HEALTH_METRIC_LABELS.getValue(n.metric))
            return if (n.today == null) name else "$name, " + context.getString(todayLabel(n.time)).lowercase(context.resources.configuration.locales[0])
        }

        /** The mound of the page with all its words taken off. */
        internal fun picture(
            context: Context,
            n: Normal?,
        ): Bitmap {
            val k = context.resources.displayMetrics.density
            val bitmap = Bitmap.createBitmap((WIDTH * k).toInt(), (HEIGHT * k).toInt(), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap).apply { scale(k, k) }
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.health_widget_day) }
            val empty =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = context.getColor(R.color.water_glass)
                    style = Paint.Style.STROKE
                    strokeWidth = LINE
                }
            val today = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.health_widget_today) }
            if (n?.usual == null) places(canvas, n, fill, empty) else mound(canvas, n, fill, empty, today)
            return bitmap
        }

        private fun places(
            canvas: Canvas,
            n: Normal?,
            fill: Paint,
            empty: Paint,
        ) {
            val have = if (n == null) 0 else n.days.size + if (n.today != null) 1 else 0
            repeat(Deviations.MIN_DAYS) { i -> canvas.drawCircle(axis(i + 0.5f, Deviations.MIN_DAYS, WIDTH), HEIGHT / 2, PLACE, if (i < have) fill else empty) }
        }

        private fun mound(
            canvas: Canvas,
            n: Normal,
            fill: Paint,
            empty: Paint,
            today: Paint,
        ) {
            val m = moundOf(n)
            val width = WIDTH / m.columns.size
            val base = HEIGHT - 3
            val pitch = minOf(width, (base - 4) / (m.tallest + 1), MOST)
            val r = pitch / 2 - 0.6f
            val inside = m.columns.indices.filter { m.columns[it].inside }
            val left = width * inside.first()
            val right = width * (inside.last() + 1)
            val band = Paint(fill).apply { alpha = BAND_ALPHA }
            canvas.drawRoundRect(RectF(left, 0f, right, base), CORNER, CORNER, band)
            canvas.drawLine(0f, base, WIDTH, base, empty)
            canvas.drawLine(left, base, right, base, Paint(fill).apply { strokeWidth = 3f })

            fun x(i: Int) = axis(i + 0.5f, m.columns.size, WIDTH)

            fun y(row: Int) = axis(row + 0.5f, 1, base - pitch - 2, base - 2)
            m.columns.forEachIndexed { i, c -> repeat(c.count) { row -> canvas.drawCircle(x(i), y(row), if (c.inside) r else r - LINE / 2, if (c.inside) fill else empty) } }
            val i = m.columnOf(n.today ?: return)
            canvas.drawCircle(x(i), y(m.columns[i].count), r + 1, today)
        }

        private fun open(
            context: Context,
            metric: HealthMetric?,
        ): PendingIntent =
            PendingIntent.getActivity(
                context,
                REQUEST,
                Intent(context, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_TAB, Destination.HEALTH.name)
                    .putExtra(MainActivity.EXTRA_HEALTH_METRIC, metric?.key)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        private const val WIDTH = 300f
        private const val HEIGHT = 84f
        private const val MOST = 14f
        private const val PLACE = 7f
        private const val LINE = 1.6f
        private const val CORNER = 10f
        private const val BAND_ALPHA = 46
    }
}
