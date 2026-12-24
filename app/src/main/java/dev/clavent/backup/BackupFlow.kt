package dev.clavent.backup

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.clavent.R
import dev.clavent.diag.DiagLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val SUGGESTED_NAME_PATTERN = "'clavent-backup-'yyyyMMdd-HHmm'.claventbk'"

/** Compose state for the Backup page: busy flag, status line and the dialogs' inputs. */
internal class BackupPageState {
    var busy by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)
    var createPassword by mutableStateOf<CharArray?>(null)
    var askingCreate by mutableStateOf(false)
    var pendingRestore by mutableStateOf<Uri?>(null)
    var askingRestore by mutableStateOf(false)
    var opened by mutableStateOf<OpenedBackup?>(null)
    var includeSecrets by mutableStateOf(false)
}

internal fun openPickedBackup(
    context: Context,
    scope: CoroutineScope,
    state: BackupPageState,
    password: CharArray,
) {
    state.askingRestore = false
    state.busy = true
    scope.launch {
        state.message =
            try {
                state.opened = openBackup(context, state.pendingRestore, password)
                null
            } catch (e: BackupException) {
                context.getString(errorText(e.failure))
            } catch (e: IOException) {
                DiagLog.log("backup", "open io failure " + e.javaClass.simpleName)
                context.getString(R.string.backup_failed)
            }
        state.busy = false
    }
}

internal fun restoreOpened(
    context: Context,
    scope: CoroutineScope,
    state: BackupPageState,
    backup: OpenedBackup,
) {
    state.busy = true
    scope.launch {
        try {
            applyRestore(context, backup)
            state.opened = null
            DeviceBackup.restart(context)
        } catch (e: BackupException) {
            failRestore(context, state, backup, e.failure)
        } catch (e: IOException) {
            DiagLog.log("backup", "restore io failure " + e.javaClass.simpleName)
            failRestore(context, state, backup, null)
        }
    }
}

private fun failRestore(
    context: Context,
    state: BackupPageState,
    backup: OpenedBackup,
    failure: BackupFailure?,
) {
    backup.close()
    state.opened = null
    state.message = context.getString(if (failure == null) R.string.backup_failed else errorText(failure))
    state.busy = false
}

/**
 * Runs [write] against [out] wrapped in a byte counter, then flushes and calls [sync] before
 * returning the number of bytes written. The caller still owns closing [out]: success is only
 * reported after this returns and that close, so a storage provider never has to guess the size
 * of a still-open file (the "0 B" picker symptom).
 */
internal fun finishBackupWrite(
    out: OutputStream,
    sync: () -> Unit,
    write: (OutputStream) -> Unit,
): Long {
    val counting = CountingOutputStream(out)
    write(counting)
    counting.flush()
    sync()
    return counting.bytesWritten
}

/** Counts every byte handed to the delegate; the count is the size the page shows. */
internal class CountingOutputStream(delegate: OutputStream) : FilterOutputStream(delegate) {
    var bytesWritten: Long = 0
        private set

    override fun write(b: Int) {
        out.write(b)
        bytesWritten++
    }

    override fun write(b: ByteArray) {
        out.write(b)
        bytesWritten += b.size
    }

    override fun write(
        b: ByteArray,
        off: Int,
        len: Int,
    ) {
        out.write(b, off, len)
        bytesWritten += len
    }
}

internal suspend fun writeBackup(
    context: Context,
    uri: Uri,
    password: CharArray,
    includeSecrets: Boolean = false,
): Long =
    ioGuarded {
        val descriptor =
            context.contentResolver.openFileDescriptor(uri, "w") ?: throw IOException("no output descriptor")
        ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { raw ->
            finishBackupWrite(raw, sync = { runCatching { raw.fd.sync() } }) { stream ->
                DeviceBackup.create(context, password, stream, includeSecrets)
            }
        }
    }

private suspend fun openBackup(
    context: Context,
    uri: Uri?,
    password: CharArray,
): OpenedBackup =
    ioGuarded {
        val picked = uri ?: throw IOException("no backup picked")
        val input = context.contentResolver.openInputStream(picked) ?: throw IOException("no input stream")
        input.use { stream -> DeviceBackup.open(context, stream, password) }
    }

private suspend fun applyRestore(
    context: Context,
    backup: OpenedBackup,
) {
    ioGuarded {
        backup.restoreTo(DeviceBackup.targets(context))
        backup.close()
    }
}

/**
 * Runs [block] on the IO dispatcher and turns unexpected runtime failures (e.g. a platform parser quirk)
 * into [IOException] so the page shows "backup failed" instead of crashing the app. Cancellation passes through.
 */
internal suspend fun <T> ioGuarded(block: suspend () -> T): T =
    withContext(Dispatchers.IO) {
        runCatching { block() }.getOrElse { e ->
            when (e) {
                is CancellationException, is IOException, is Error -> throw e
                else -> throw IOException(e.javaClass.simpleName, e)
            }
        }
    }

internal fun suggestedName(): String = SimpleDateFormat(SUGGESTED_NAME_PATTERN, Locale.US).format(Date())

internal fun errorText(failure: BackupFailure): Int =
    when (failure) {
        BackupFailure.WRONG_PASSWORD_OR_CORRUPT -> R.string.backup_wrong_password
        BackupFailure.NEWER_SCHEMA -> R.string.backup_newer_schema
        BackupFailure.UNSUPPORTED_FORMAT -> R.string.backup_unsupported
        BackupFailure.INVALID_ARCHIVE -> R.string.backup_corrupt
        BackupFailure.IO -> R.string.backup_failed
    }
