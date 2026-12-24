package dev.clavent.backup

import java.io.IOException

/** Why a backup operation stopped; the screen maps each value to its own string. */
enum class BackupFailure {
    WRONG_PASSWORD_OR_CORRUPT,
    INVALID_ARCHIVE,
    UNSUPPORTED_FORMAT,
    NEWER_SCHEMA,
    IO,
}

/** A backup failure with a user-readable category; never carries passwords or file contents. */
class BackupException(
    val failure: BackupFailure,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)
