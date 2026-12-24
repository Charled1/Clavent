package dev.clavent.capture

import java.io.File
import java.util.UUID

/**
 * E1: where the "+" sheet's camera writes. The system camera gets a content:// URI from the app's private,
 * non-exported FileProvider that shares only this cache folder; the shot is copied into uploads by the composer.
 */
object CameraShot {
    const val DIR = "camera"

    fun newFile(cacheDir: File): File {
        val dir = File(cacheDir, DIR).apply { mkdirs() }
        return File(dir, "${UUID.randomUUID()}.jpg")
    }

    fun authority(appId: String) = "$appId.files"
}
