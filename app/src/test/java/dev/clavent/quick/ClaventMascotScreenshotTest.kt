package dev.clavent.quick

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Looper
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.ui.ScreenshotTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/** The bubble's face in every state, at real size over a dark, a light and a loud wallpaper, and enlarged. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "w390dp-h844dp-xxhdpi")
class ClaventMascotScreenshotTest {
    private val loud = intArrayOf(Color.rgb(226, 100, 63), Color.rgb(243, 194, 77), Color.rgb(63, 143, 107), Color.rgb(127, 107, 217))
    private val context = RuntimeEnvironment.getApplication()

    private fun face(
        mood: BubbleMood,
        px: Int,
        ms: Long?,
        progress: Float? = null,
        after: BubbleMood = BubbleMood.IDLE,
    ): Bitmap {
        val view = ClaventMascotView(context)
        view.mood = after
        view.draw(Canvas(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)), null)
        view.mood = mood
        view.progress = progress
        view.layout(0, 0, px, px)
        return Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it), ms) }
    }

    @Test fun faces() {
        val real = 68 * 3
        val big = 420
        val moods = BubbleMood.entries
        val sheet = Bitmap.createBitmap(big * (moods.size + 1), big + 3 * (real + 24), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(Color.rgb(15, 14, 22))
        val cells = moods.map { it to null } + (BubbleMood.WORKING to 0.4f)
        val wall = Paint()
        repeat(3) { row ->
            val top = big + row * (real + 24f)
            wall.shader =
                when (row) {
                    0 -> LinearGradient(0f, top, 900f, top + real, Color.rgb(16, 19, 31), Color.rgb(37, 52, 77), Shader.TileMode.MIRROR)
                    1 -> LinearGradient(0f, top, 900f, top + real, Color.rgb(251, 248, 244), Color.rgb(222, 230, 240), Shader.TileMode.MIRROR)
                    else -> LinearGradient(0f, top, 180f, top + 80f, loud, null, Shader.TileMode.REPEAT)
                }
            canvas.drawRect(0f, top, sheet.width.toFloat(), top + real + 24f, wall)
            cells.forEachIndexed {
                    i,
                    (mood, progress),
                ->
                canvas.drawBitmap(face(mood, real, 1_100, progress), i * big + (big - real) / 2f, top + 12, null)
            }
        }
        cells.forEachIndexed { i, (mood, progress) -> canvas.drawBitmap(face(mood, big, 1_100, progress), i * big.toFloat(), 0f, null) }
        sheet.captureRoboImage(File("src/test/screenshots/bubble-faces.png"))
    }

    /** From one state into the next, seven frames each: nothing jumps. */
    @Test fun changes() {
        val px = 204
        val pairs =
            listOf(
                BubbleMood.IDLE to BubbleMood.THINKING,
                BubbleMood.THINKING to BubbleMood.WORKING,
                BubbleMood.WORKING to BubbleMood.WAITING,
                BubbleMood.WORKING to BubbleMood.DONE,
                BubbleMood.WORKING to BubbleMood.FAILED,
            )
        val times = listOf(0L, 70L, 140L, 210L, 300L, 420L, 900L)
        val sheet = Bitmap.createBitmap(px * times.size, px * pairs.size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(Color.rgb(37, 52, 77))
        pairs.forEachIndexed {
                y,
                (a, b),
            ->
            times.forEachIndexed {
                    x,
                    t,
                ->
                canvas.drawBitmap(face(b, px, t, after = a), x * px.toFloat(), y * px.toFloat(), null)
            }
        }
        sheet.captureRoboImage(File("src/test/screenshots/bubble-face-changes.png"))
    }

    @Test fun `a spring arrives, and at once when the system's animations are off`() {
        val looper = shadowOf(Looper.getMainLooper())
        var at = 0f
        var over = false
        springMove(0f, 100f, Give.SNAP, speed = 2_000f, onEnd = { over = true }) { at = it }
        looper.idleFor(Duration.ofSeconds(2))
        assertEquals(100f, at, 0f)
        assertTrue(over)
        val scale = ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType)
        try {
            scale.invoke(null, 0f)
            assertFalse(ValueAnimator.areAnimatorsEnabled())
            springMove(100f, 0f, Give.SNAP) { at = it }
            looper.idle()
            assertEquals(0f, at, 0f)
        } finally {
            scale.invoke(null, 1f)
        }
    }
}
