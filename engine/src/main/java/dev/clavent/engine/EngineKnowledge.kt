package dev.clavent.engine

import java.io.File
import java.io.InputStream

/** Copies the bundled app/site knowledge into the embedded engine's workspace on every start. */
object EngineKnowledge {
    fun install(
        home: File,
        names: Collection<String>,
        open: (String) -> InputStream,
    ) {
        val dir = File(home, "knowledge").apply { mkdirs() }
        names.forEach { name ->
            val target = File(dir, name)
            val tmp = File(dir, ".$name.tmp")
            open(name).use { input -> tmp.outputStream().use { input.copyTo(it) } }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }
}
