package dev.clavent.engine

import java.io.File

/** Files under DSH_HOME and the logs the engine service manages at every start. Pure: no Android types. */
object EngineHome {
    const val APP_LAYER = "android/app-layer.patch.yml"
    const val PROFILE_PACKAGE = "profiles/android/package.json"
    const val LOG_KEEP = 3

    /**
     * Every config layer file except our app layer. dsh (dsh-app-boot `readProfilePatches`) loads, after the bundles'
     * own patches inside the engine dir: the profile's `cordis.patch.yml` (`profiles/<name>/`), the home user layer
     * `$DSH_HOME/cordis.patch.yml`, then the `--patch` overlays (only ours, passed by bundle-android main.mjs). To leave
     * no room for a renamed or future layer, every `*.patch.yml` at the DSH_HOME root, in each profile directory and
     * in `android/` goes, whatever its name.
     */
    fun foreignLayers(dshHome: File): List<File> {
        val appLayer = File(dshHome, APP_LAYER)

        fun layers(dir: File) = dir.listFiles()?.filter { it.name.endsWith(PATCH_SUFFIX) && it != appLayer }.orEmpty()
        return layers(dshHome) +
            File(dshHome, "profiles").listFiles()?.filter { it.isDirectory }?.flatMap(::layers).orEmpty() +
            layers(File(dshHome, "android"))
    }

    private const val PATCH_SUFFIX = ".patch.yml"

    /**
     * Before every engine start: removes every non-app config layer, so nothing written on disk (by a tool call or an
     * earlier engine) can loosen the gate, then writes [appLayer] atomically as the only overlay.
     */
    fun prepare(
        dshHome: File,
        appLayer: String,
    ) {
        foreignLayers(dshHome).forEach { f ->
            if (f.exists() || java.nio.file.Files.isSymbolicLink(f.toPath())) check(f.delete() || !f.exists()) { "cannot remove ${f.path}" }
        }
        val target = File(dshHome, APP_LAYER)
        target.parentFile!!.mkdirs()
        val tmp = File(target.parentFile, ".${target.name}.tmp")
        tmp.writeText(appLayer)
        // rename(2) replaces a symlink itself, never the file it points at.
        java.nio.file.Files.move(
            tmp.toPath(),
            target.toPath(),
            java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            java.nio.file.StandardCopyOption.REPLACE_EXISTING,
        )
        writeAtomic(File(dshHome, PROFILE_PACKAGE), profilePackage())
    }

    /** The profile manifest is regenerated too: a tool-written dependency list must not survive an engine restart. */
    fun profilePackage(): String =
        """
        {
          "name": "dsh-profile-android",
          "private": true,
          "dependencies": {},
          "dsh": {
            "profile": {
              "bundles": [
                "@deepseek-ai/dsh-base",
                "@deepseek-ai/dsh-sdk-app",
                "@dsh-android/bundle-android"
              ]
            }
          }
        }
        """.trimIndent() + "\n"

    private fun writeAtomic(
        target: File,
        content: String,
    ) {
        target.parentFile!!.mkdirs()
        val tmp = File(target.parentFile, ".${target.name}.tmp")
        tmp.writeText(content)
        java.nio.file.Files.move(
            tmp.toPath(),
            target.toPath(),
            java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            java.nio.file.StandardCopyOption.REPLACE_EXISTING,
        )
    }

    /** `engine.log` → `.1` → … → `.[LOG_KEEP]`; returns the fresh `engine.log` path (not created). */
    fun rotateLogs(logsDir: File): File {
        logsDir.mkdirs()
        val log = File(logsDir, "engine.log")
        File(logsDir, "engine.log.$LOG_KEEP").delete()
        for (i in LOG_KEEP - 1 downTo 1) File(
            logsDir,
            "engine.log.$i",
        ).takeIf { it.exists() }?.renameTo(File(logsDir, "engine.log.${i + 1}"))
        if (log.exists()) log.renameTo(File(logsDir, "engine.log.1"))
        return log
    }
}
