package dev.clavent.startup

import dev.clavent.ClaventApp
import dev.clavent.diag.DiagLog
import kotlinx.coroutines.launch
import java.io.File
import kotlin.concurrent.thread

/**
 * Debug builds only: runs files/direct-probe.sh (placed with `adb run-as`) under the app's own sandbox and seccomp
 * filter, which `run-as` does not have, and logs its output. For trying engine launch variants without a rebuild.
 */
internal fun runDebugProbe(app: ClaventApp) {
    // files/debug-prompt.txt (placed with `adb run-as`): sent once as a new chat, so the engine can be tested on a locked phone.
    File(app.filesDir, "debug-prompt.txt").takeIf { it.isFile }?.let { file ->
        val text = file.readText().trim()
        file.delete()
        if (text.isNotEmpty()) {
            app.scope.launch {
                app.chat.newChat()
                app.chat.send(text)
            }
        }
    }
    val script = File(app.filesDir, "direct-probe.sh").takeIf { it.isFile } ?: return
    thread(name = "debug-probe", isDaemon = true) {
        runCatching {
            val p =
                ProcessBuilder("/system/bin/sh", script.path).redirectErrorStream(true)
                    .apply { environment()["NATIVE_LIB_DIR"] = app.applicationInfo.nativeLibraryDir }.start()
            p.inputStream.bufferedReader().forEachLine { DiagLog.log("probe", it.take(400)) }
            DiagLog.log("probe", "exit ${p.waitFor()}")
        }.onFailure { DiagLog.error("probe", "failed", it) }
    }
}
