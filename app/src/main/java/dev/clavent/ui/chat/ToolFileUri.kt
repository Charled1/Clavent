package dev.clavent.ui.chat

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.widget.Toast
import androidx.core.content.FileProvider
import dev.clavent.R
import java.io.File

/**
 * A content URI another app may read for a tool-written file. Files under a FileProvider root
 * (Download/Clavent) are handed out directly. Any other file on shared storage (the agent writes reports
 * to Download/ too) is handed out as a fresh private copy under cache/share/. App-internal files are
 * never handed out. Null when neither applies (device bug 2026-12-14: Aç / Paylaş silently did nothing).
 */
internal fun toolFileUri(
    context: Context,
    file: File,
): Uri? {
    val authority = "${context.packageName}.files"
    val direct =
        try {
            FileProvider.getUriForFile(context, authority, file)
        } catch (_: IllegalArgumentException) {
            null
        }
    if (direct != null || !isOnSharedStorage(file, Environment.getExternalStorageDirectory())) return direct
    return runCatching { FileProvider.getUriForFile(context, authority, copyForSharing(file, context.cacheDir)) }
        .getOrNull()
}

/** True for an existing regular file that really lies under [sharedRoot] once links and `..` are resolved. */
internal fun isOnSharedStorage(
    file: File,
    sharedRoot: File,
): Boolean {
    val path = runCatching { file.canonicalPath }.getOrNull()
    val root = runCatching { sharedRoot.canonicalPath }.getOrNull()
    return path != null && root != null && file.isFile && path.startsWith(root + File.separator)
}

/** Copies [file] into `cache/share/` under its own name, removing earlier copies so only one stays. */
internal fun copyForSharing(
    file: File,
    cacheDir: File,
): File {
    val dir = File(cacheDir, "share").apply { mkdirs() }
    dir.listFiles()?.forEach { it.delete() }
    return file.copyTo(File(dir, file.name), overwrite = true)
}

/** The visible answer when a file cannot be opened or shared, instead of a silent no-op. */
internal fun toastFileUnavailable(context: Context) {
    Toast.makeText(context, R.string.file_unavailable, Toast.LENGTH_SHORT).show()
}
