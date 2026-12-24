package dev.clavent.startup

import android.database.sqlite.SQLiteException
import java.io.IOException

/** One database that could not open at startup (report §4.7): its name and the failure's class only. */
data class StartupFailure(
    val database: String,
    val errorClass: String,
)

/**
 * Opens a Room database at startup without letting a broken file crash-loop the app. Expected
 * open/migration failures (missing migration, corrupt SQLite file, disk error) are reported through
 * [onFailure] and yield null, so the caller can enter the degraded recovery mode; anything else
 * (an OutOfMemoryError, a programming error) still propagates. Nothing here ever deletes a database
 * file — recovery always starts from the user's own backup or diagnostics export.
 */
object DatabaseOpener {
    fun <T> open(
        name: String,
        block: () -> T,
        onFailure: (StartupFailure, Throwable) -> Unit,
    ): T? =
        try {
            block()
        } catch (e: IllegalStateException) {
            onFailure(StartupFailure(name, e.javaClass.simpleName), e)
            null
        } catch (e: SQLiteException) {
            onFailure(StartupFailure(name, e.javaClass.simpleName), e)
            null
        } catch (e: IOException) {
            onFailure(StartupFailure(name, e.javaClass.simpleName), e)
            null
        }

    /** The [StartupFailure] for an expected open/migration failure, or null when [e] must propagate. */
    fun failureOf(
        name: String,
        e: Throwable,
    ): StartupFailure? =
        when (e) {
            is IllegalStateException, is SQLiteException, is IOException ->
                StartupFailure(name, e.javaClass.simpleName)
            else -> null
        }
}

/**
 * A Room database built on first access instead of during `Application.onCreate` (perf report #3):
 * wiring the stores that use it on the main thread then costs nothing — [open] typically only
 * assembles the Room instance, and the file itself opens inside the first query (Room runs those on
 * its own executor, or the caller's background thread). [preOpen] forces that file open off the main
 * thread at startup so a broken database still reaches the recovery screen, just without making the
 * first frame wait for it. An expected failure is reported once and cached, never retried in a loop;
 * anything unexpected propagates, exactly as [DatabaseOpener] does.
 */
class DeferredDatabase<T>(
    private val name: String,
    private val onFailure: (StartupFailure, Throwable) -> Unit,
    private val open: () -> T,
    private val forceOpen: (T) -> Unit = {},
) {
    @Volatile private var instance: T? = null

    @Volatile private var failure: Throwable? = null

    val isInitialized: Boolean get() = instance != null

    fun get(): T {
        instance?.let { return it }
        failure?.let { throw it }
        return synchronized(this) {
            instance?.let { return@synchronized it }
            failure?.let { throw it }
            try {
                open().also { instance = it }
            } catch (e: IllegalStateException) {
                fail(e)
            } catch (e: SQLiteException) {
                fail(e)
            } catch (e: IOException) {
                fail(e)
            }
        }
    }

    /**
     * Builds the database and forces the file open (migrations included) on the caller's thread —
     * call from `Dispatchers.IO`. True when usable; an expected failure is reported (once, via [get]
     * or here) and yields false so startup can enter recovery mode.
     */
    fun preOpen(): Boolean =
        try {
            forceOpen(get())
            true
        } catch (e: IllegalStateException) {
            reportOnce(e)
            false
        } catch (e: SQLiteException) {
            reportOnce(e)
            false
        } catch (e: IOException) {
            reportOnce(e)
            false
        }

    private fun fail(e: Throwable): Nothing {
        reportOnce(e)
        throw e
    }

    /** Reports an expected failure once; a failure [get] already cached is not reported twice. */
    private fun reportOnce(e: Throwable) {
        if (failure != null) return
        failure = e
        onFailure(DatabaseOpener.failureOf(name, e) ?: throw e, e)
    }
}
