package dev.clavent.diag

import java.io.File

/** The file section of the diagnostics report (B.11b): the embedded dsh engine's files. */
object DiagRuntime {
    fun lines(engine: List<File>): List<String> =
        buildList {
            add("--- engine files ---")
            engine.forEach { add(line(it)) }
        }

    private fun line(f: File) = "${if (f.exists()) "OK " else "-- "} ${f.path}"
}
