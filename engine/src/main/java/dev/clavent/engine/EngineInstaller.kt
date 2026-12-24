// Adapted from dsh-android: app/src/main/java/io/github/jackwener/dsh/core/engine/EngineInstaller.kt
// DSH_REF 283a6eafeba171f744951c0d4f3182e47f8f197f
// Licensed under the Apache License, Version 2.0 (http://www.apache.org/licenses/LICENSE-2.0).
// Modified: asset access injected, extraction into a temp dir then atomic rename; E7: old versions removed only after
// the new one is in place, essential-file self-check with one reinstall, readable errors, invalidate().
package dev.clavent.engine

import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Unpacks the bundled engine.zip into `<filesDir>/engine/<sha16>/` once per engine build. */
class EngineInstaller(
    private val open: (String) -> InputStream,
    private val filesDir: File,
    /** E7: files an installed engine must have ([EngineFiles.ESSENTIALS] in the app; tests pass their own). */
    private val essentials: List<String> = emptyList(),
) {
    /**
     * [install] under a process-wide lock: an in-JVM monitor (a FileLock is per process, a second thread of the same
     * process would get OverlappingFileLockException) plus `<filesDir>/engine.lock`, so the chat engine (`:engine`) and
     * the task engine (another process) never unpack at the same time. Use this, not [install], from app code.
     * [underLock] runs with the unpacked engine dir while the lock is still held (the DSH_HOME layer cleanup and
     * app-layer rewrite, which both engines do at every start).
     */
    fun installExclusive(underLock: (engineDir: File) -> Unit = {}): File =
        synchronized(JVM_LOCK) {
            filesDir.mkdirs()
            java.io.RandomAccessFile(File(filesDir, LOCK_FILE), "rw").use { raf ->
                raf.channel.lock().use { install().also(underLock) }
            }
        }

    /**
     * The unpacked engine for the bundled build. A marked install missing an essential file is redone once; a fresh one
     * that still misses it is [EngineInstallError.Kind.DAMAGED]. Other versions go only after the new one is in place.
     */
    fun install(): File {
        val sha = open("engine.sha256").bufferedReader().use { it.readText() }.trim().take(16)
        val root = File(filesDir, "engine")
        val dir = File(root, sha)
        val marker = File(dir, ".installed")
        if (marker.exists()) {
            if (verify(dir)) return dir
            marker.delete()
        }
        unpack(root, dir, sha)
        if (!verify(dir)) {
            File(dir, ".installed").delete()
            throw EngineInstallError(EngineInstallError.Kind.DAMAGED, null)
        }
        root.listFiles()?.filter { it.name != sha }?.forEach { it.deleteRecursively() }
        return dir
    }

    /** Whether [dir] has every essential file. */
    fun verify(dir: File): Boolean = essentials.all { File(dir, it).isFile }

    /** Drops the install mark under the lock, so the next start unpacks afresh ("Repair engine"). */
    fun invalidate() =
        synchronized(JVM_LOCK) {
            filesDir.mkdirs()
            java.io.RandomAccessFile(File(filesDir, LOCK_FILE), "rw").use { raf ->
                raf.channel.lock().use {
                    File(filesDir, "engine").listFiles()?.forEach { File(it, ".installed").delete() }
                }
            }
        }

    private fun unpack(
        root: File,
        dir: File,
        sha: String,
    ) {
        root.mkdirs()
        val tmp = File(root, ".tmp-$sha")
        try {
            tmp.deleteRecursively()
            tmp.mkdirs()
            extract(tmp)
            File(tmp, ".installed").writeText(sha)
            dir.deleteRecursively()
            check(tmp.renameTo(dir)) { "cannot move engine into place" }
        } catch (e: IllegalArgumentException) {
            throw e // a hostile zip entry stays what it is
        } catch (e: Exception) {
            throw EngineInstallError(EngineInstallError.kindOf(e), e)
        } finally {
            tmp.deleteRecursively()
        }
    }

    private fun extract(target: File) {
        val base = target.canonicalFile
        ZipInputStream(open("engine.zip").buffered()).use { zip ->
            generateSequence { zip.nextEntry }.forEach { e ->
                val out = File(base, e.name).canonicalFile
                require(out.path.startsWith(base.path + File.separator)) { "bad entry ${e.name}" }
                if (e.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { zip.copyTo(it) }
                }
            }
        }
    }

    private companion object {
        const val LOCK_FILE = "engine.lock"
        val JVM_LOCK = Any()
    }
}

/** E7: an engine install failure the app can explain. */
class EngineInstallError(
    val kind: Kind,
    cause: Throwable?,
) : RuntimeException("engine install: $kind", cause) {
    enum class Kind { NO_SPACE, DAMAGED, OTHER }

    companion object {
        /** The plain-text resource for an install error's [message] as it arrives from the engine process; null otherwise. */
        fun textRes(message: String?): Int? {
            val kind = Regex("engine install: ([A-Z_]+)").find(message.orEmpty())?.groupValues?.get(1) ?: return null
            return when (kind) {
                Kind.NO_SPACE.name -> dev.clavent.engine.R.string.engine_err_no_space
                Kind.DAMAGED.name -> dev.clavent.engine.R.string.engine_err_damaged
                else -> dev.clavent.engine.R.string.engine_err_other
            }
        }

        fun kindOf(e: Throwable): Kind =
            generateSequence(e) { it.cause }.any { c -> c.message.orEmpty().let { it.contains("ENOSPC") || it.contains("No space left", true) } }
                .let { if (it) Kind.NO_SPACE else Kind.OTHER }
    }
}

/** E7: what a working engine install must contain (checked at every start). */
object EngineFiles {
    val ESSENTIALS =
        listOf(
            EngineEnv.ENTRY,
            EngineEnv.PRELOAD,
            "node_modules/@dsh-android/plugin-guard/index.js",
            "node_modules/@deepseek-ai/dsh/package.json",
        )
}
