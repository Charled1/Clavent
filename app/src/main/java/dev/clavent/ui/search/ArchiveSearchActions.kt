package dev.clavent.ui.search

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import dev.clavent.ClaventApp
import dev.clavent.archivefiles.archiveFileEntries
import dev.clavent.chat.ChatHistory
import dev.clavent.memory.SavedKind
import dev.clavent.tools.files.AgentFolder
import dev.clavent.ui.nav.Destination
import java.io.File
import java.time.ZoneId

private const val SAVED_LIMIT = 40
private const val CHAT_LIMIT = 20
private const val FILE_LIMIT = 20

/** The three real stores, searched in one IO pass; a store that cannot be read is skipped, never fatal. */
internal fun archiveSearch(
    app: ClaventApp,
    query: String,
    zone: ZoneId,
): List<ArchiveHit> {
    val saved = archiveHitsFromSaved(runCatching { app.savedSearch(query, SAVED_LIMIT) }.getOrDefault(emptyList()))
    val listing =
        runCatching { app.chat.history.listing() }.getOrNull()
            ?: (emptyList<ChatHistory.Entry>() to emptyList())
    val chats = searchChats(query, listing.first + listing.second, zone, CHAT_LIMIT)
    val files = searchFiles(query, agentFiles(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)), zone, FILE_LIMIT)
    // ADR-0073: the opt-in personal file index joins the same result list (empty while opted out).
    val indexed =
        runCatching { archiveHitsFromFiles(archiveFileEntries(app), query, zone, FILE_LIMIT) }
            .getOrDefault(emptyList())
    return saved + chats + files + indexed
}

internal fun agentFiles(downloads: File): List<ArchiveFile> =
    AgentFolder.NAMES.flatMap { File(downloads, it).listFiles().orEmpty().toList() }
        .filter { it.isFile }
        .map { ArchiveFile(it.name, it.absolutePath, it.lastModified()) }

/** A tap: chats open, lists open their screen, documents open in their app; a memory opens the memory screen. */
internal fun openArchiveHit(
    app: ClaventApp,
    context: Context,
    hit: ArchiveHit,
    onNavigate: (Destination) -> Unit,
) {
    when (hit.kind) {
        ArchiveKind.CHAT ->
            hit.ref?.let {
                app.chat.open(it)
                onNavigate(Destination.CHAT)
            }
        ArchiveKind.DOCUMENT ->
            hit.ref?.let { ref ->
                if (ref.startsWith("content://")) openArchiveUri(context, ref) else openArchiveFile(context, File(ref))
            }
        ArchiveKind.PHOTO, ArchiveKind.RECEIPT -> hit.ref?.let { openArchiveUri(context, it) }
        ArchiveKind.NOTE ->
            when (hit.savedKind) {
                SavedKind.LIST ->
                    hit.ref?.let {
                        app.listOpen.offer(it)
                        onNavigate(Destination.CHECKLISTS)
                    }
                SavedKind.MEMORY -> onNavigate(Destination.MEMORY)
                SavedKind.SCREEN, SavedKind.SUMMARY, null -> Unit
            }
        ArchiveKind.SCREEN -> Unit
    }
}

/** Opens a file of the agent's folder with its handler app (the chat file cards' pattern, same FileProvider). */
private fun openArchiveFile(
    context: Context,
    file: File,
) {
    runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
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
    }
}

/** Opens an indexed file by its content uri (MediaStore photo or SAF PDF) with its handler app (ADR-0073). */
private fun openArchiveUri(
    context: Context,
    uriText: String,
) {
    runCatching {
        val uri = Uri.parse(uriText)
        val mime = context.contentResolver.getType(uri) ?: "*/*"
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
    }
}
