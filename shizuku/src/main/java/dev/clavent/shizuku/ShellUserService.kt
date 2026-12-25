package dev.clavent.shizuku

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Build
import android.os.Looper
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Instantiated by Shizuku in a separate process running as the shell user (uid 2000), the same identity as `adb shell`.
 * Keep it dependency-free: it does not run inside the app process.
 *
 * The background display follows Dsh-Android's approach (Apache-2.0, jackwener/Dsh-Android ShellUserService):
 * a trusted virtual display rendering into an ImageReader, created with a Context that claims the shell package.
 */
class ShellUserService : IShellService.Stub() {
    override fun destroy() {
        synchronized(displays) {
            displays.values.forEach {
                it.display.release()
                it.reader.close()
            }
        }
        exitProcess(0)
    }

    override fun exec(
        cmd: String,
        timeoutMs: Long,
    ): String {
        val p = ProcessBuilder("sh", "-c", cmd).directory(File("/")).redirectErrorStream(true).start()
        // Read on a separate thread so a hung command cannot hold a binder thread forever.
        val out = StringBuilder()
        val reader =
            Thread {
                runCatching {
                    p.inputStream.bufferedReader().use { r ->
                        val buf = CharArray(8192)
                        while (true) {
                            val n = r.read(buf)
                            if (n < 0) break
                            synchronized(out) { if (out.length < MAX_OUTPUT) out.append(buf, 0, minOf(n, MAX_OUTPUT - out.length)) }
                        }
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }
        val done = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        if (!done) p.destroyForcibly()
        reader.join(if (done) 2_000 else 500)
        return "${if (done) p.exitValue() else 124}\n${synchronized(out) { out.toString() }}"
    }

    // ---- background display ----

    private class Screen(val display: VirtualDisplay, val reader: ImageReader) {
        var last: Bitmap? = null
    }

    private val displays = HashMap<Int, Screen>()

    @Volatile private var displayError: String? = null
    private val shellContext: ShellContext by lazy { ShellContext.create() }

    @SuppressLint("WrongConstant")
    override fun createDisplay(
        width: Int,
        height: Int,
        dpi: Int,
    ): Int {
        val failures = ArrayList<String>()
        try {
            if (Looper.myLooper() == null) Looper.prepare()
            val dm = shellContext.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            // Newest flag set first; a build that rejects it gets the previous one.
            for (flags in displayFlags()) {
                val vd =
                    try {
                        dm.createVirtualDisplay("clavent-bg", width, height, dpi, reader.surface, flags)
                    } catch (t: Throwable) {
                        failures += "0x${flags.toString(16)}: ${describe(t)}"
                        null
                    } ?: continue
                val id = vd.display.displayId
                synchronized(displays) { displays[id] = Screen(vd, reader) }
                setImePolicyLocal(id)
                displayError = null
                return id
            }
            reader.close()
        } catch (t: Throwable) {
            failures += describe(t)
        }
        displayError = failures.joinToString(" | ").take(600)
        return -1
    }

    override fun lastDisplayError(): String? = displayError

    override fun releaseDisplay(displayId: Int) {
        val s = synchronized(displays) { displays.remove(displayId) } ?: return
        synchronized(s) {
            s.display.release()
            s.reader.close()
            s.last?.recycle()
        }
    }

    override fun captureDisplay(
        displayId: Int,
        maxWidth: Int,
    ): ByteArray? {
        val s = synchronized(displays) { displays[displayId] } ?: return null
        synchronized(s) {
            runCatching { s.reader.acquireLatestImage() }.getOrNull()?.use { image ->
                val plane = image.planes[0]
                val padding = plane.rowStride - plane.pixelStride * image.width
                val bmp = Bitmap.createBitmap(image.width + padding / plane.pixelStride, image.height, Bitmap.Config.ARGB_8888)
                bmp.copyPixelsFromBuffer(plane.buffer)
                val cropped = if (padding == 0) bmp else Bitmap.createBitmap(bmp, 0, 0, image.width, image.height).also { bmp.recycle() }
                s.last?.recycle()
                s.last = cropped
            }
            val frame = s.last ?: return null
            val scaled =
                if (maxWidth in 1 until frame.width) {
                    Bitmap.createScaledBitmap(
                        frame,
                        maxWidth,
                        frame.height * maxWidth / frame.width,
                        true,
                    )
                } else {
                    frame
                }
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 75, out)
            if (scaled !== frame) scaled.recycle()
            return out.toByteArray()
        }
    }

    @get:SuppressLint("PrivateApi")
    private val taskManager: Any by lazy { Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!! }

    @get:SuppressLint("PrivateApi")
    private val taskInfo: Class<*> by lazy { Class.forName("android.app.TaskInfo") }

    override fun tasks(): String? =
        try {
            val f = { name: String -> runCatching { taskInfo.getField(name) }.getOrNull() }
            val id = f("taskId")!!
            val display = f("displayId")!!
            val top = f("topActivity")
            val base = f("baseActivity")
            val visible = f("isVisible")
            allTasks().joinToString("\n") { t ->
                val pkg = (top?.get(t) as? ComponentName)?.packageName ?: (base?.get(t) as? ComponentName)?.packageName ?: ""
                val vis = visible?.getBoolean(t)?.let { if (it) 1 else 0 } ?: -1
                "${id.getInt(t)}\t${display.getInt(t)}\t$pkg\t$vis"
            }
        } catch (t: Throwable) {
            null
        }

    private fun allTasks(): List<Any> {
        val m = taskManager.javaClass.methods.filter { it.name == "getTasks" }.maxByOrNull { it.parameterTypes.size } ?: return emptyList()
        var ints = 0
        val args =
            m.parameterTypes.map { p ->
                when (p) {
                    Int::class.javaPrimitiveType -> if (ints++ == 0) 100 else -1
                    Boolean::class.javaPrimitiveType -> false
                    else -> null
                }
            }
        return (m.invoke(taskManager, *args.toTypedArray()) as? List<*>).orEmpty().filterNotNull()
    }

    override fun moveTask(
        taskId: Int,
        displayId: Int,
    ): Boolean {
        val viaApi =
            runCatching {
                if (Build.VERSION.SDK_INT >= 31) {
                    taskManager.javaClass.getMethod(
                        "moveRootTaskToDisplay",
                        Int::class.java,
                        Int::class.java,
                    ).invoke(taskManager, taskId, displayId)
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
        return viaApi || exec("am display move-stack $taskId $displayId", 10_000).substringBefore('\n') == "0"
    }

    /** Most capable first: Android 14 adds its own focus (no keyboard stealing), 13 its own display group. */
    private fun displayFlags(): List<Int> {
        val base = PUBLIC or OWN_CONTENT_ONLY or SUPPORTS_TOUCH or ROTATES_WITH_CONTENT or DESTROY_CONTENT_ON_REMOVAL or TRUSTED
        val t = base or OWN_DISPLAY_GROUP or ALWAYS_UNLOCKED or TOUCH_FEEDBACK_DISABLED
        val u = t or OWN_FOCUS or STEAL_TOP_FOCUS_DISABLED
        return listOfNotNull(
            u.takeIf {
                Build.VERSION.SDK_INT >= 34
            },
            t.takeIf { Build.VERSION.SDK_INT >= 33 },
            base,
            PUBLIC or OWN_CONTENT_ONLY or TRUSTED or DESTROY_CONTENT_ON_REMOVAL,
        )
    }

    /** The keyboard opens on the background display, never over the user's screen. */
    @SuppressLint("PrivateApi")
    private fun setImePolicyLocal(displayId: Int) {
        if (Build.VERSION.SDK_INT < 31) return
        runCatching {
            val wm = Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null)!!
            wm.javaClass.getMethod("setDisplayImePolicy", Int::class.java, Int::class.java).invoke(wm, displayId, 0)
        }
    }

    private fun describe(t: Throwable): String {
        var e = t
        while (e is InvocationTargetException && e.cause != null) e = e.cause!!
        return "${e.javaClass.simpleName}: ${e.message?.take(200)}"
    }

    /** System context of this shell process, claiming the shell package (DisplayManager checks it against the calling uid). */
    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    private class ShellContext(base: Context) : ContextWrapper(base) {
        override fun getPackageName() = "com.android.shell"

        override fun getOpPackageName() = "com.android.shell"

        override fun getApplicationContext(): Context = this

        override fun getAttributionSource(): AttributionSource =
            if (Build.VERSION.SDK_INT >= 31) {
                AttributionSource.Builder(
                    2000,
                ).setPackageName("com.android.shell").build()
            } else {
                super.getAttributionSource()
            }

        private val displayManager: DisplayManager? by lazy {
            runCatching {
                DisplayManager::class.java.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }.newInstance(this)
            }.getOrNull()
        }

        override fun getSystemService(name: String): Any? = if (name == DISPLAY_SERVICE) displayManager ?: super.getSystemService(name) else super.getSystemService(name)

        companion object {
            fun create(): ShellContext {
                val at = Class.forName("android.app.ActivityThread")
                val thread = at.getMethod("currentActivityThread").invoke(null) ?: at.getMethod("systemMain").invoke(null)
                return ShellContext(at.getMethod("getSystemContext").invoke(thread) as Context)
            }
        }
    }

    private companion object {
        const val MAX_OUTPUT = 64_000

        // DisplayManager.VIRTUAL_DISPLAY_FLAG_* (several are hidden)
        const val PUBLIC = 1 shl 0
        const val OWN_CONTENT_ONLY = 1 shl 3
        const val SUPPORTS_TOUCH = 1 shl 6
        const val ROTATES_WITH_CONTENT = 1 shl 7
        const val DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
        const val TRUSTED = 1 shl 10
        const val OWN_DISPLAY_GROUP = 1 shl 11
        const val ALWAYS_UNLOCKED = 1 shl 12
        const val TOUCH_FEEDBACK_DISABLED = 1 shl 13
        const val OWN_FOCUS = 1 shl 14
        const val STEAL_TOP_FOCUS_DISABLED = 1 shl 16
    }
}
