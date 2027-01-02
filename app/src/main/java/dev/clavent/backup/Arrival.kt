package dev.clavent.backup

import java.io.File

/**
 * Records brought over from another install, such as today's Clavent, which keeps running beside this one. Two of them
 * must not do the same jobs or trade on the same account, so after such a restore everything that runs by itself waits
 * until the user says go on, and Vadeli stays shut until they open it here.
 */
internal object Arrival {
    private const val MARK = "arrived"

    fun note(
        manifest: BackupManifest,
        filesDir: File,
    ) {
        if (manifest.appId != filesDir.absoluteFile.parentFile?.name) File(filesDir.apply { mkdirs() }, MARK).writeText("")
    }

    /** True once after such a restore. The mark goes last: a start that breaks off does it again. */
    fun settle(
        filesDir: File,
        quiet: () -> Unit,
    ): Boolean {
        val mark = File(filesDir, MARK)
        if (!mark.exists()) return false
        quiet()
        mark.delete()
        return true
    }
}
