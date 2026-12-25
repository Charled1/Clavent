package dev.clavent.ui.search

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.archivefiles.archiveFileEntries
import dev.clavent.archivefiles.archiveFileStore
import dev.clavent.archivefiles.indexArchiveFilesNow
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.settings.AppSettings
import dev.clavent.ui.settings.PlainAsk
import dev.clavent.ui.settings.PlainLine
import dev.clavent.ui.settings.PlainSection
import dev.clavent.ui.settings.PlainSwitch
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.net.URLDecoder

/**
 * The personal-files opt-in (ADR-0073), on this page above the search: off by default, and while on,
 * nothing is scanned until the user picks the Camera/Screenshots buckets and/or a SAF PDF folder.
 * Picking a source asks for the storage permission / folder access and starts one indexing pass at
 * once; later passes run from the keep-alive heartbeat while charging or idle.
 */
@Composable
internal fun ArchiveFilesCard(app: ClaventApp) {
    val settings = app.settings
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val index = remember(app, scope) { ArchiveFilesIndex(app, scope) }
    val enabled by settings.archiveFilesEnabled.collectAsState()
    val camera by settings.archiveFilesCamera.collectAsState()
    val screenshots by settings.archiveFilesScreenshots.collectAsState()
    val pdfFolder by settings.archiveFilesPdfFolder.collectAsState()
    var pendingBucket by remember { mutableStateOf<String?>(null) }

    fun indexNow() = index.indexNow()

    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val bucket = pendingBucket
            pendingBucket = null
            if (granted && bucket != null) {
                settings.setArchiveBucket(bucket, true)
                indexNow()
            }
        }
    val treeLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            settings.setArchiveFilesPdfFolder(uri.toString())
            indexNow()
        }

    fun setBucket(
        bucket: String,
        on: Boolean,
    ) {
        // Turning a source off needs no permission; turning one on asks for storage access first.
        val permission = Manifest.permission.READ_EXTERNAL_STORAGE
        val granted = !on || context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            settings.setArchiveBucket(bucket, on)
            indexNow()
        } else {
            pendingBucket = bucket
            permissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    LaunchedEffect(enabled, camera, screenshots, pdfFolder) { index.refresh() }

    PlainSection(stringResource(R.string.archive_files_section)) {
        PlainSwitch(stringResource(R.string.archive_files_title), stringResource(R.string.archive_files_desc), enabled, last = !enabled) { on ->
            settings.setArchiveFilesEnabled(on)
            if (on) indexNow()
        }
        if (enabled) {
            ArchiveFilesLines(
                ArchiveFilesUi(camera, screenshots, pdfFolder, index.count),
                ArchiveFilesActions(
                    onBucket = ::setBucket,
                    onPickPdf = { treeLauncher.launch(null) },
                    onClearPdf = {
                        settings.setArchiveFilesPdfFolder(null)
                        indexNow()
                    },
                    onDelete = index::clear,
                ),
            )
        }
    }
    MoneyNote(stringResource(R.string.archive_footer_local), Modifier.padding(vertical = Space.md))
}

/** The part's indexed-file count and its indexing / clearing passes, all off the main thread. */
private class ArchiveFilesIndex(
    private val app: ClaventApp,
    private val scope: CoroutineScope,
) {
    var count by mutableIntStateOf(0)
        private set

    fun refresh() {
        scope.launch(Dispatchers.IO) { count = archiveFileEntries(app).size }
    }

    fun indexNow() {
        scope.launch(Dispatchers.IO) {
            runCatching { indexArchiveFilesNow(app) }
            count = archiveFileEntries(app).size
        }
    }

    fun clear() {
        scope.launch(Dispatchers.IO) {
            runCatching { archiveFileStore(app).clear() }
            count = 0
        }
    }
}

/** The Camera / Screenshots source switch by bucket id ("camera" or "screenshots"). */
private fun AppSettings.setArchiveBucket(
    bucket: String,
    on: Boolean,
) = if (bucket == "camera") setArchiveFilesCamera(on) else setArchiveFilesScreenshots(on)

/** The folder's own path out of a tree address ("…/tree/primary%3ABelgeler%2FPDF" → "Belgeler/PDF"). */
internal fun archiveFolderName(treeUri: String): String =
    URLDecoder.decode(treeUri.substringAfterLast("/tree/").substringBefore("/document/").replace("+", "%2B"), "UTF-8")
        .let { it.substringAfter(':').ifBlank { it } }

internal data class ArchiveFilesUi(
    val camera: Boolean,
    val screenshots: Boolean,
    val pdfFolder: String?,
    val indexedCount: Int,
)

internal data class ArchiveFilesActions(
    val onBucket: (String, Boolean) -> Unit,
    val onPickPdf: () -> Unit,
    val onClearPdf: () -> Unit,
    val onDelete: () -> Unit,
)

/** The sources that may be read, and the index made from them with the way to delete it. */
@Composable
internal fun ArchiveFilesLines(
    ui: ArchiveFilesUi,
    actions: ArchiveFilesActions,
) {
    PlainSwitch(stringResource(R.string.archive_files_camera), null, ui.camera) { on -> actions.onBucket("camera", on) }
    PlainSwitch(stringResource(R.string.archive_files_screenshots), null, ui.screenshots) { on -> actions.onBucket("screenshots", on) }
    PlainLine(
        stringResource(R.string.archive_files_pdf_folder),
        ui.pdfFolder?.let { archiveFolderName(it) } ?: stringResource(R.string.archive_files_pdf_none),
        stringResource(R.string.archive_files_pdf_pick),
        onClick = actions.onPickPdf,
    )
    if (ui.pdfFolder != null) {
        PlainLine(stringResource(R.string.archive_files_pdf_clear), stringResource(R.string.archive_files_pdf_clear_desc), stringResource(R.string.remove), onClick = actions.onClearPdf)
    }
    PlainAsk(
        stringResource(R.string.archive_files_delete),
        stringResource(R.string.archive_files_delete_confirm),
        stringResource(R.string.history_delete),
        detail = pluralStringResource(R.plurals.archive_files_count, ui.indexedCount, ui.indexedCount),
        last = true,
        onConfirm = actions.onDelete,
    )
}
