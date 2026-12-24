package dev.clavent.ui.settings

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.chat.SkillImport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

private const val BUFFER_SIZE = 8192

/** Reads the picked file off the UI thread, then fills [state] with a preview or an error. */
internal fun handlePick(
    scope: CoroutineScope,
    app: ClaventApp,
    context: Context,
    uri: Uri,
    state: SkillImportUiState,
) {
    scope.launch {
        val picked = withContext(Dispatchers.IO) { readPicked(context, uri) }
        if (picked == null) {
            state.errorRes = R.string.skill_import_error_read
        } else {
            when (val result = SkillImport.parse(picked)) {
                is SkillImport.Result.Ok -> {
                    val parsed = result.preview
                    state.duplicateDraft = app.mcpSkills.drafts().any { it.name == parsed.name }
                    state.duplicateSkill = app.mcpSkills.skills().any { it.name == parsed.name }
                    state.sourceLabel = displayNameOf(context, uri)
                    state.preview = parsed
                }
                is SkillImport.Result.Rejected -> state.errorRes = importErrorText(result.reason)
            }
        }
    }
}

internal fun importErrorText(reason: SkillImport.Reason): Int =
    when (reason) {
        SkillImport.Reason.TOO_LARGE -> R.string.skill_import_error_too_large
        SkillImport.Reason.INVALID_ENCODING -> R.string.skill_import_error_encoding
        SkillImport.Reason.MISSING_FRONTMATTER, SkillImport.Reason.UNCLOSED_FRONTMATTER ->
            R.string.skill_import_error_frontmatter
        SkillImport.Reason.MISSING_NAME, SkillImport.Reason.INVALID_NAME -> R.string.skill_import_error_name
        SkillImport.Reason.EMPTY_BODY, SkillImport.Reason.BODY_TOO_LONG -> R.string.skill_import_error_body
        SkillImport.Reason.INVALID_PACKAGE -> R.string.skill_import_error_package
        SkillImport.Reason.PACKAGE_TRAVERSAL -> R.string.skill_import_error_traversal
        SkillImport.Reason.PACKAGE_UNSUPPORTED_CONTENT -> R.string.skill_import_error_unsupported
        SkillImport.Reason.PACKAGE_NO_SKILL -> R.string.skill_import_error_no_skill
        SkillImport.Reason.PACKAGE_MULTIPLE_SKILL -> R.string.skill_import_error_multiple
    }

/** Reads at most one byte past the package cap, so an oversize pick is refused without loading it whole. */
private fun readPicked(
    context: Context,
    uri: Uri,
): ByteArray? =
    runCatching {
        val input = context.contentResolver.openInputStream(uri) ?: return@runCatching null
        input.use { stream ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(BUFFER_SIZE)
            while (out.size() <= SkillImport.MAX_PACKAGE_BYTES) {
                val read = stream.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        }
    }.getOrNull()

/** The picked file's own name for the untrusted-source line; display only, never used as a path. */
private fun displayNameOf(
    context: Context,
    uri: Uri,
): String {
    val queried =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
            }
        }.getOrNull()
    val raw = queried ?: uri.lastPathSegment.orEmpty()
    return raw.substringAfterLast('/').substringAfterLast('\\').trim()
}
