package dev.clavent.ui.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.chat.Attachments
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
    val picture by produceState<Bitmap?>(null, name) {
        value = withContext(Dispatchers.IO) { runCatching { userPicture(name, folder) }.getOrNull() }
    }
    picture?.let {
        Image(
            it.asImageBitmap(),
            stringResource(R.string.chat_sent_picture),
            Modifier.fillMaxWidth().heightIn(max = 180.dp).clip(Radius.md),
            contentScale = ContentScale.Crop,
        )
        return
    }
    Row(
        Modifier.clip(Radius.md).background(Cp.colors.bgModule).padding(horizontal = Space.md, vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Icon(if (Attachments.imageMime(name) != null) CpIcons.Image else CpIcons.Document, null, Modifier.size(18.dp), tint = Cp.colors.labelSecondary)
        Text(name, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
    }
}

private const val PICTURE_SIDE = 720

/** Only a plain name of a picture still in [folder]; read small enough for a chat bubble. */
internal fun userPicture(
    name: String,
    folder: File,
): Bitmap? {
    if (Attachments.imageMime(name) == null) return null
    val path = Attachments.restorable(listOf(name), folder).singleOrNull()?.path ?: return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    var sample = 1
    while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= PICTURE_SIDE) sample *= 2
    return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
}
