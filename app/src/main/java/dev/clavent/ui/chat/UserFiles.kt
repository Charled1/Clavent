package dev.clavent.ui.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.chat.Attachments
import dev.clavent.chat.SentKind
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** The line [Attachments.note] adds so the engine finds the file; it is for the engine, never for the reader. */
private val FILE_NOTE = Regex("""(?m)^\[Ek: (?:[^\]\n]*/)?uploads/([^/\]\n]+)]$\n?""")

internal fun withoutFileNotes(text: String): String = if ("[Ek: " in text) FILE_NOTE.replace(text, "").trim() else text

/** The files a message carries: the names kept with it, or the ones its notes give after a restart. */
internal fun messageFiles(
    names: List<String>,
    text: String,
): List<String> = names.ifEmpty { FILE_NOTE.findAll(text).map { it.groupValues[1] }.distinct().toList() }

/** What the user sent along: a picture is shown as itself, any other file by its name. */
@Composable
internal fun UserFiles(names: List<String>) {
    val folder = File(LocalContext.current.filesDir, "home/uploads")
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) { names.forEach { UserFile(it, folder) } }
}

@Composable
private fun UserFile(
    name: String,
    folder: File,
) {
    val picture = rememberPicture(name, folder, PICTURE_SIDE)
    if (picture.loading) {
        Box(Modifier.fillMaxWidth().height(180.dp).clip(Radius.md).background(Cp.colors.bgModule))
        return
    }
    picture.bitmap?.let {
        val film = SentKind.ofName(name) == SentKind.VIDEO
        Box(Modifier.fillMaxWidth().heightIn(max = 180.dp).clip(Radius.md)) {
            Image(
                it.asImageBitmap(),
                stringResource(if (film) R.string.chat_sent_video else R.string.chat_sent_picture),
                Modifier.fillMaxWidth(),
                contentScale = ContentScale.Crop,
            )
            if (film) FilmMark(Modifier.align(Alignment.BottomStart))
        }
        return
    }
    Row(
        Modifier.clip(Radius.md).background(Cp.colors.bgModule).padding(horizontal = Space.md, vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Icon(fileIcon(name), null, Modifier.size(18.dp), tint = Cp.colors.labelSecondary)
        Text(name, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
    }
}

/** The files waiting to be sent, over the text field: a picture is shown as itself, any other file by its name. */
@Composable
internal fun DraftFiles(
    names: List<String>,
    onRemove: (Int) -> Unit,
) {
    val folder = File(LocalContext.current.filesDir, "home/uploads")
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) { names.forEachIndexed { i, name -> DraftFile(name, folder) { onRemove(i) } } }
}

@Composable
private fun DraftFile(
    name: String,
    folder: File,
    onRemove: () -> Unit,
) {
    val picture = rememberPicture(name, folder, DRAFT_SIDE)
    val remove = stringResource(R.string.chat_remove_attachment, name)
    if (picture.loading || picture.bitmap != null) {
        Box(Modifier.size(96.dp).clip(Radius.md).background(Cp.colors.bgModule)) {
            picture.bitmap?.let {
                val film = SentKind.ofName(name) == SentKind.VIDEO
                Image(it.asImageBitmap(), stringResource(if (film) R.string.chat_attached_video else R.string.chat_attached_picture), Modifier.size(96.dp), contentScale = ContentScale.Crop)
                if (film) FilmMark(Modifier.align(Alignment.BottomStart))
            }
            Box(
                Modifier.align(Alignment.TopEnd).size(48.dp).clickable(onClickLabel = remove, role = Role.Button, onClick = onRemove),
                contentAlignment = Alignment.TopEnd,
            ) {
                Box(Modifier.padding(Space.xs).size(24.dp).clip(CircleShape).background(Cp.colors.bgModule), Alignment.Center) {
                    Icon(CpIcons.Close, remove, Modifier.size(14.dp), tint = Cp.colors.labelPrimary)
                }
            }
        }
        return
    }
    Row(
        Modifier.clip(Radius.md).background(Cp.colors.bgModule).padding(start = Space.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Icon(fileIcon(name), null, Modifier.size(18.dp), tint = Cp.colors.labelSecondary)
        Text(
            name,
            Modifier.widthIn(max = 160.dp),
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.labelSecondary,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
        )
        Box(Modifier.size(48.dp).clickable(onClickLabel = remove, role = Role.Button, onClick = onRemove), Alignment.Center) {
            Icon(CpIcons.Close, remove, Modifier.size(14.dp), tint = Cp.colors.labelSecondary)
        }
    }
}

/** Tells a film from a photo; both are shown as one picture. */
@Composable
private fun FilmMark(modifier: Modifier) =
    Box(modifier.padding(Space.xs).size(24.dp).clip(CircleShape).background(Cp.colors.bgModule), Alignment.Center) {
        Icon(CpIcons.Play, null, Modifier.size(14.dp), tint = Cp.colors.labelPrimary)
    }

@Composable
private fun rememberPicture(
    name: String,
    folder: File,
    side: Int,
): Picture {
    val key = "$folder/$name@$side"
    val picture by produceState(seen.get(key).let { Picture(it, loading = it == null && hasPicture(name)) }, key) {
        value = Picture(withContext(Dispatchers.IO) { runCatching { keepPicture(name, folder, side) }.getOrNull() }, loading = false)
    }
    return picture
}

/** A picture on its way holds its place, so its file name never flashes by first. */
private class Picture(
    val bitmap: Bitmap?,
    val loading: Boolean,
)

/** The pictures drawn last; scrolling back to one shows it at once. */
private val seen =
    object : LruCache<String, Bitmap>(SEEN_BYTES) {
        override fun sizeOf(
            key: String,
            value: Bitmap,
        ) = value.byteCount
    }

internal fun keepPicture(
    name: String,
    folder: File,
    side: Int = PICTURE_SIDE,
): Bitmap? = userPicture(name, folder, side)?.also { seen.put("$folder/$name@$side", it) }

private const val SEEN_BYTES = 24 * 1024 * 1024

private const val PICTURE_SIDE = 720
internal const val DRAFT_SIDE = 288

/** Only a plain name of a picture still in [folder]; read small, and upright: a camera writes the turn next to the pixels. */
internal fun userPicture(
    name: String,
    folder: File,
    side: Int = PICTURE_SIDE,
): Bitmap? {
    if (!hasPicture(name)) return null
    val path = Attachments.restorable(listOf(name), folder).singleOrNull()?.path ?: return null
    if (SentKind.ofName(name) == SentKind.VIDEO) return videoPicture(path, side)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    var sample = 1
    while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= side) sample *= 2
    val flat = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val turn = runCatching { turnOf(path) }.getOrDefault(0f)
    return if (turn == 0f) flat else Bitmap.createBitmap(flat, 0, 0, flat.width, flat.height, Matrix().apply { postRotate(turn) }, true)
}

/** The first moment that shows something; most films begin in the dark. */
private fun videoPicture(
    path: String,
    side: Int,
): Bitmap? {
    val r = MediaMetadataRetriever()
    try {
        r.setDataSource(path)
        return r.getScaledFrameAtTime(FIRST_LOOK_US, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, side, side)
    } finally {
        r.release()
    }
}

private const val FIRST_LOOK_US = 500_000L

private fun hasPicture(name: String) = SentKind.ofName(name).let { it == SentKind.PICTURE || it == SentKind.VIDEO }

private fun fileIcon(name: String) =
    when (SentKind.ofName(name)) {
        SentKind.PICTURE -> CpIcons.Image
        SentKind.VIDEO -> CpIcons.Play
        else -> CpIcons.Document
    }

/** What the user should know of the waiting files before they send them; said once for each kind. */
@Composable
internal fun DraftNotes(names: List<String>) {
    val kinds = names.map { SentKind.ofName(it) to it }
    if (kinds.any { it.first == SentKind.VIDEO }) FileLine(stringResource(R.string.attach_video_note))
    kinds.firstOrNull { it.first == SentKind.SOUND }?.let { FileLine(stringResource(R.string.attach_sound_note, it.second)) }
    val folder = File(LocalContext.current.filesDir, "home/uploads")
    val closed by produceState<String?>(null, names) {
        value =
            withContext(Dispatchers.IO) {
                Attachments.restorable(names, folder).firstOrNull { runCatching { SentKind.of(it) }.getOrNull() == SentKind.UNKNOWN }?.name
            }
    }
    closed?.let { FileLine(stringResource(R.string.attach_unknown_note, it)) }
}

@Composable
internal fun FileLine(text: String) = Text(text, Modifier.padding(horizontal = Space.sm), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)

private fun turnOf(path: String): Float =
    when (ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
    }
