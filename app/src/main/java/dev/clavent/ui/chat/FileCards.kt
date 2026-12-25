package dev.clavent.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.hairline
import dev.clavent.ui.theme.panelFill
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private const val VIDEO_ASPECT_RATIO = 16f / 9f
private const val PDF_TILE_LINE_COUNT = 3
private const val PDF_TILE_LINE_STEP = 0.2f

/** Precomputed counts for screenshot tests; a null falls back to the parsers on a background thread. */
internal data class FileCardKnownValues(
    val pageCount: Int? = null,
    val entryCount: Int? = null,
)

/**
 * Stitch 40 document card: type tile, real name and metadata (size plus the type, the PDF page count
 * or the archive entry count when known), Aç/Paylaş actions, and the real parent folder as footer.
 * A PDF opens on tap (chevron); an archive lists its contents. [knownValues] carries precomputed
 * counts for screenshot tests; null counts load off the main thread.
 */
@Composable
internal fun FileDocumentCard(
    file: File,
    mime: String,
    genericGlyph: ImageVector = CpIcons.Notebook,
    openGlyph: ImageVector = CpIcons.OpenInNew,
    knownValues: FileCardKnownValues = FileCardKnownValues(),
) {
    val c = Cp.colors
    val context = LocalContext.current
    val kind = fileKindOf(file.name, mime)
    val sizeText = formatFileSize(remember(file.absolutePath) { file.length() }, Locale.getDefault())
    val loadedPageCount by produceState<Int?>(null, file.absolutePath, kind) {
        value = if (kind == FileKind.PDF) withContext(Dispatchers.Default) { pdfPageCount(file) } else null
    }
    val loadedEntryCount by produceState<Int?>(null, file.absolutePath, kind) {
        value = if (kind == FileKind.ARCHIVE) withContext(Dispatchers.Default) { archiveEntryCount(file) } else null
    }
    var showContents by remember(file.absolutePath) { mutableStateOf(false) }
    val tappable = kind == FileKind.PDF || kind == FileKind.ARCHIVE
    Column(
        Modifier
            .fillMaxWidth()
            .clip(Radius.xl)
            .panelFill()
            .hairline(Radius.xl, c.border)
            .clickable(enabled = tappable, role = Role.Button) { openToolFile(context, file, mime) }
            .padding(Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        FileCardHeader(
            kind = kind,
            fileName = file.name,
            metadata =
                fileMetadataText(
                    kind = kind,
                    sizeText = sizeText,
                    typeLabel = fileTypeLabel(file.name),
                    pageCount = knownValues.pageCount ?: loadedPageCount,
                    entryCount = knownValues.entryCount ?: loadedEntryCount,
                ),
            genericGlyph = genericGlyph,
            onViewContents = { showContents = true },
        )
        if (!tappable) {
            FileCardActions(file, mime, openGlyph)
        }
        Text(
            displayParentPath(file.path),
            style = MaterialTheme.typography.labelSmall,
            color = c.labelTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (showContents && kind == FileKind.ARCHIVE) {
        ArchiveContentsDialog(file) { showContents = false }
    }
}

/** The metadata row under the file name: only facts the file itself proved (see FileDocumentCard). */
@Composable
private fun fileMetadataText(
    kind: FileKind,
    sizeText: String,
    typeLabel: String?,
    pageCount: Int?,
    entryCount: Int?,
): String {
    val parts = mutableListOf<String>()
    when (kind) {
        FileKind.PDF -> {
            if (pageCount != null && pageCount > 0) {
                parts += pluralStringResource(R.plurals.file_pages, pageCount, pageCount)
            }
            parts += sizeText
        }
        FileKind.ARCHIVE -> {
            if (entryCount != null) {
                parts += pluralStringResource(R.plurals.file_count, entryCount, entryCount)
            }
            parts += sizeText
        }
        else -> {
            parts += sizeText
            typeLabel?.let { parts += it }
        }
    }
    return parts.joinToString(" · ")
}

/** Tile, name and metadata, plus the PDF chevron or the archive's "view contents" action. */
@Composable
private fun FileCardHeader(
    kind: FileKind,
    fileName: String,
    metadata: String,
    genericGlyph: ImageVector,
    onViewContents: () -> Unit,
) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        FileKindTile(kind, genericGlyph)
        Column(Modifier.weight(1f)) {
            Text(
                fileName,
                style = MaterialTheme.typography.titleMedium,
                color = c.labelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                metadata,
                style = MaterialTheme.typography.bodySmall,
                color = c.labelSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        when (kind) {
            FileKind.PDF -> Icon(CpIcons.ChevronRight, null, Modifier.size(20.dp), tint = c.labelTertiary)
            FileKind.ARCHIVE ->
                Text(
                    stringResource(R.string.file_view_contents),
                    Modifier
                        .clip(Radius.sm)
                        .clickable(role = Role.Button, onClick = onViewContents)
                        .padding(vertical = Space.xs),
                    style = MaterialTheme.typography.labelLarge,
                    color = c.accentText,
                    maxLines = 1,
                )
            else -> Unit
        }
    }
}

/** The kind's glyph in its tinted tile: green table for spreadsheets, a document tile for PDF. */
@Composable
private fun FileKindTile(
    kind: FileKind,
    genericGlyph: ImageVector,
) {
    val c = Cp.colors
    when (kind) {
        // The mockup's PDF tile: the type label over text lines on a document-shaped tile.
        FileKind.PDF ->
            Column(
                Modifier
                    .size(width = 44.dp, height = 56.dp)
                    .clip(Radius.md)
                    .background(c.bgLayer2)
                    .padding(Space.sm),
                verticalArrangement = Arrangement.spacedBy(Space.xxs),
            ) {
                Text(
                    stringResource(R.string.file_pdf_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = c.error,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                repeat(PDF_TILE_LINE_COUNT) { i ->
                    Box(
                        Modifier
                            .fillMaxWidth(1f - i * PDF_TILE_LINE_STEP)
                            .height(3.dp)
                            .clip(CircleShape)
                            .background(c.labelTertiary.copy(alpha = 0.6f)),
                    )
                }
            }
        FileKind.SPREADSHEET ->
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(c.success.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) { Icon(CpIcons.Grid, null, Modifier.size(24.dp), tint = c.success) }
        FileKind.ARCHIVE ->
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(c.accentSoft),
                contentAlignment = Alignment.Center,
            ) { Icon(CpIcons.Layers, null, Modifier.size(24.dp), tint = c.accent) }
        FileKind.DOCUMENT ->
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(c.accentSoft),
                contentAlignment = Alignment.Center,
            ) { Icon(CpIcons.Document, null, Modifier.size(24.dp), tint = c.accent) }
        else ->
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(c.bgLayer2),
                contentAlignment = Alignment.Center,
            ) { Icon(genericGlyph, null, Modifier.size(24.dp), tint = c.accent) }
    }
}

/** The document card's Aç (filled) and Paylaş (outline) actions, both through the real intents. */
@Composable
private fun FileCardActions(
    file: File,
    mime: String,
    openGlyph: ImageVector,
) {
    val context = LocalContext.current
    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        CpButton(
            stringResource(R.string.file_open),
            { openToolFile(context, file, mime) },
            Modifier.weight(1f),
            icon = openGlyph,
        )
        CpButton(
            stringResource(R.string.file_share),
            { shareToolFile(context, file, mime) },
            Modifier.weight(1f),
            primary = false,
            icon = CpIcons.Share,
        )
    }
}

/**
 * Stitch 40 video card: the caller's thumbnail fills the top with a centred play badge and the real
 * duration badge, then the real name, duration and tap hint, and the parent folder. Tapping plays
 * the file in its handling app. [knownDurationMs] carries a precomputed value for screenshot tests.
 */
@Composable
internal fun FileVideoCard(
    file: File,
    mime: String,
    playGlyph: ImageVector = CpIcons.Play,
    knownDurationMs: Long? = null,
    thumbnail: @Composable () -> Unit,
) {
    val c = Cp.colors
    val context = LocalContext.current
    val loadedDuration by produceState<Long?>(null, file.absolutePath) {
        value = withContext(Dispatchers.Default) { videoDurationMs(file.absolutePath) }
    }
    val durationText = (knownDurationMs ?: loadedDuration)?.let { formatVideoDuration(it) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(Radius.xl)
            .panelFill()
            .hairline(Radius.xl, c.border),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(VIDEO_ASPECT_RATIO)
                .background(c.bgLayer2)
                .clickable(role = Role.Button) { openToolFile(context, file, mime) },
            contentAlignment = Alignment.Center,
        ) {
            thumbnail()
            Box(
                Modifier.size(64.dp).clip(CircleShape).background(c.accent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(playGlyph, null, Modifier.size(28.dp).padding(start = 3.dp), tint = c.onBrand)
            }
            if (durationText != null) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(Space.sm)
                        .clip(Radius.sm)
                        .background(Color.Black.copy(alpha = 0.65f))
                        .padding(horizontal = Space.sm, vertical = Space.xxs),
                ) {
                    Text(durationText, style = MaterialTheme.typography.labelSmall, color = Color.White)
                }
            }
        }
        FileVideoCaption(file, durationText)
    }
}

/** The video card's caption: real name, the duration with its tap hint, and the parent folder. */
@Composable
private fun FileVideoCaption(
    file: File,
    durationText: String?,
) {
    val c = Cp.colors
    Column(
        Modifier.padding(Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.xxs),
    ) {
        Text(
            file.name,
            style = MaterialTheme.typography.titleMedium,
            color = c.labelPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            listOfNotNull(durationText, stringResource(R.string.file_tap_to_play)).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = c.labelSecondary,
            maxLines = 1,
        )
        Text(
            displayParentPath(file.path),
            style = MaterialTheme.typography.labelSmall,
            color = c.labelTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The archive's real contents ("İçeriği gör"): entry names with their real sizes. */
@Composable
private fun ArchiveContentsDialog(
    file: File,
    onDismiss: () -> Unit,
) {
    val c = Cp.colors
    var entries by remember(file.absolutePath) { mutableStateOf<List<ArchiveEntry>?>(null) }
    var loading by remember(file.absolutePath) { mutableStateOf(true) }
    LaunchedEffect(file.absolutePath) {
        entries = withContext(Dispatchers.Default) { listArchiveEntries(file) }
        loading = false
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.bgLayer1,
        title = {
            Text(
                stringResource(R.string.file_contents_title),
                style = MaterialTheme.typography.titleMedium,
                color = c.labelPrimary,
            )
        },
        text = {
            Column(
                Modifier
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                when (val current = entries) {
                    null ->
                        if (!loading) {
                            Text(
                                stringResource(R.string.file_contents_error),
                                style = MaterialTheme.typography.bodySmall,
                                color = c.labelSecondary,
                            )
                        }
                    else -> ArchiveEntriesList(current)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.dialog_close), color = c.accentText)
            }
        },
    )
}

/** The archive's real entries with their real sizes, or the empty notice for an empty archive. */
@Composable
private fun ArchiveEntriesList(entries: List<ArchiveEntry>) {
    val c = Cp.colors
    if (entries.isEmpty()) {
        Text(
            stringResource(R.string.file_contents_empty),
            style = MaterialTheme.typography.bodySmall,
            color = c.labelSecondary,
        )
        return
    }
    entries.forEach { entry ->
        Row(
            Modifier
                .fillMaxWidth()
                .padding(vertical = Space.xxs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                entry.name,
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = c.labelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                formatFileSize(entry.size, Locale.getDefault()),
                style = MaterialTheme.typography.bodySmall,
                color = c.labelTertiary,
            )
        }
    }
}
