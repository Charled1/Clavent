package dev.clavent.ui.chat

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.chat.ChatItem
import dev.clavent.chat.Step
import dev.clavent.policy.ApprovalCenter
import dev.clavent.tools.files.AgentFolder
import dev.clavent.ui.ChatRow
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Base64

/**
 * A run of tool steps. While it runs it is the job in words ([WorkNowView]); finished, it folds to one sentence that opens
 * the same lines. Tool names and raw results live only behind "details".
 */
@Composable
fun JobStepsCard(
    tools: List<ChatItem.Tool>,
    running: Boolean,
    approvals: ApprovalCenter,
    showApproval: Boolean,
    transcript: List<ChatItem> = tools,
    plan: List<Step> = emptyList(),
    replanning: Boolean = false,
    revision: Int = 0,
    since: Long = 0L,
    screen: (@Composable () -> Unit)? = null,
) {
    val pending by approvals.pending.collectAsState()
    val waiting = showApproval && pending.isNotEmpty()
    var details by remember(tools.first().key) { mutableStateOf(false) }
    val jobs = remember(transcript) { transcript.filterIsInstance<ChatItem.Job>().map { it.info } }
    if (running || waiting) {
        val clock = jobClock(running = true)
        Column(Modifier.fillMaxWidth()) {
            if (replanning || revision > 0) {
                Text(
                    if (replanning) stringResource(R.string.plan_replanning) else stringResource(R.string.plan_revised, revision),
                    style = MaterialTheme.typography.labelLarge,
                    color = Cp.colors.accentText,
                )
            }
            WorkNowView(
                remember(tools, plan, waiting) { workNow(tools, plan, waiting) },
                if (since > 0) (clock - since) / MS else null,
                screen = screen,
            )
            WorkGo(stringResource(if (details) R.string.say_details_less else R.string.say_details), "task-steps-details") { details = !details }
            AnimatedVisibility(details) {
                Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) { tools.takeLast(MAX_LIVE).forEach { TaskStepRow(it) } }
            }
        }
    } else {
        FinishedJob(tools, transcript, details) { details = !details }
    }
    // A command outlives the step that started it: while it runs it has a line and a stop of its own.
    jobs.filter { it.running }.forEach { LiveJobLine(it) }
}

@Composable
private fun FinishedJob(
    tools: List<ChatItem.Tool>,
    transcript: List<ChatItem>,
    details: Boolean,
    onDetails: () -> Unit,
) {
    val c = Cp.colors
    var open by remember(tools.first().key) { mutableStateOf(false) }
    val end = workEnd(tools, transcript.filterIsInstance<ChatItem.Job>().map { it.info })
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.heightIn(min = Space.touch).testTag("task-steps-done"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Text(
                when (end) {
                    WorkEnd.FINE -> pluralStringResource(R.plurals.say_end_fine, tools.size, tools.size)
                    WorkEnd.SOME_FAILED -> pluralStringResource(R.plurals.say_end_some, tools.size, tools.size)
                    WorkEnd.ALL_FAILED -> stringResource(R.string.say_end_failed)
                    WorkEnd.UNSURE -> pluralStringResource(R.plurals.say_end_unsure, tools.size, tools.size)
                },
                Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.bodyMedium,
                color = if (end == WorkEnd.FINE) c.labelTertiary else c.warn,
            )
            Icon(CpIcons.ChevronRight, null, Modifier.size(16.dp).rotate(if (open) 90f else 0f), tint = c.labelTertiary)
        }
        AnimatedVisibility(open) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Column { WorkLines(0, remember(tools) { workLines(tools) }) }
                tools.forEach { ToolFilePreview(it.image, it.filePath, it.fileMime) }
                WorkGo(stringResource(if (details) R.string.say_details_less else R.string.say_details), "task-steps-details", onDetails)
                AnimatedVisibility(details) { Column { transcript.forEach { ChatRow(it) } } }
            }
        }
    }
}

private const val MS = 1000L

/** Opens a tool-written file with the app that handles its type (Excel/WPS, gallery, player). */
internal fun openToolFile(
    context: Context,
    file: File,
    mime: String,
) {
    val uri = toolFileUri(context, file) ?: return toastFileUnavailable(context)
    runCatching {
        val intent =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        if (intent.resolveActivity(context.packageManager) != null) {
            context.startActivity(intent)
        } else {
            context.startActivity(Intent.createChooser(intent, null))
        }
    }.onFailure { toastFileUnavailable(context) }
}

private fun decodeSampledImage(path: String): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= 720) sample *= 2
    return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
}

private fun videoThumbnail(path: String): Bitmap? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(path)
        retriever.getFrameAtTime(0)
    } catch (e: Exception) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}

/**
 * The file a tool step produced, shown in place: inline image preview,
 * video thumbnail with a play badge, or a tappable document row that opens
 * the file in its handling app. Nothing renders without a file or an image.
 */
@Composable
internal fun ToolFilePreview(
    image: Pair<String, String>?,
    filePath: String?,
    fileMime: String?,
) {
    val c = Cp.colors
    val context = LocalContext.current
    val file = filePath?.let { AgentFolder.current(File(it)) }
    val mime = fileMime.orEmpty()
    val exists = file != null && file.isFile
    when {
        image != null -> {
            val (imgMime, data) = image
            if (imgMime.startsWith("image/")) {
                val bitmap by produceState<Bitmap?>(null, data, file?.absolutePath) {
                    value =
                        withContext(Dispatchers.Default) {
                            runCatching {
                                val bytes = Base64.getMimeDecoder().decode(data)
                                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            }.getOrNull() ?: file?.let { decodeSampledImage(it.absolutePath) }
                        }
                }
                bitmap?.let { bmp ->
                    Image(
                        bmp.asImageBitmap(),
                        contentDescription = null,
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp)
                            .clip(Radius.md)
                            .clickable(enabled = exists) { if (file != null) openToolFile(context, file, mime) },
                        contentScale = ContentScale.Fit,
                    )
                }
            }
        }
        exists && mime.startsWith("image/") -> {
            val bitmap by produceState<Bitmap?>(null, file.absolutePath) {
                value = withContext(Dispatchers.Default) { runCatching { decodeSampledImage(file.absolutePath) }.getOrNull() }
            }
            bitmap?.let { bmp ->
                Image(
                    bmp.asImageBitmap(),
                    contentDescription = null,
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 240.dp)
                        .clip(Radius.md)
                        .clickable { openToolFile(context, file, mime) },
                    contentScale = ContentScale.Fit,
                )
            }
        }
        exists && mime.startsWith("video/") -> {
            val thumb by produceState<Bitmap?>(null, file.absolutePath) {
                value = withContext(Dispatchers.Default) { runCatching { videoThumbnail(file.absolutePath) }.getOrNull() }
            }
            FileVideoCard(file, mime, CpIcons.Play) {
                thumb?.let { bmp ->
                    Image(bmp.asImageBitmap(), contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
            }
        }
        exists -> {
            FileDocumentCard(file, mime, genericGlyph = CpIcons.Notebook, openGlyph = CpIcons.OpenInNew)
        }
    }
}

private const val MAX_LIVE = 5

/** Shares a tool-written file through the system share sheet (Stitch 40 "Paylaş"). */
internal fun shareToolFile(
    context: Context,
    file: File,
    mime: String,
) {
    val uri = toolFileUri(context, file) ?: return toastFileUnavailable(context)
    runCatching {
        val intent =
            Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        context.startActivity(Intent.createChooser(intent, null))
    }.onFailure { toastFileUnavailable(context) }
}

/** The real page count of a PDF, or null when it cannot be opened as one. */
internal fun pdfPageCount(file: File): Int? =
    runCatching {
        val descriptor =
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        descriptor.use {
            PdfRenderer(it).use { renderer -> renderer.pageCount }
        }
    }.getOrNull()

/** The real duration of a video file in milliseconds, or null when it cannot be read. */
internal fun videoDurationMs(path: String): Long? =
    runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(path)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        } finally {
            runCatching { retriever.release() }
        }
    }.getOrNull()
