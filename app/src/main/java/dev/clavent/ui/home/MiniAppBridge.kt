package dev.clavent.ui.home

import dev.clavent.mcp.DryRun
import dev.clavent.mcp.McpHandler
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolRegistry
import dev.clavent.mcp.ToolResult
import dev.clavent.policy.TaskCalls
import dev.clavent.tools.miniapp.MiniAppManifest
import dev.clavent.tools.miniapp.MiniAppManifests
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.util.concurrent.TimeUnit

internal fun miniAppAllows(
    manifest: MiniAppManifest,
    tool: String,
    risk: Risk?,
    group: String?,
): Boolean = tool in manifest.tools && group != null && group != "internal" && risk != null && risk != Risk.DANGEROUS

/** Shared across runner instances so reopening an app cannot reset its limits. */
internal class MiniAppCalls {
    private val active = mutableSetOf<String>()
    private val history = mutableMapOf<String, ArrayDeque<Long>>()

    @Synchronized
    fun start(
        id: String,
        now: Long,
    ): Boolean {
        val times = history.getOrPut(id) { ArrayDeque() }
        while (times.isNotEmpty() && now - times.first() >= HOUR) times.removeFirst()
        val allowed = id !in active && times.size < HOURLY && times.count { now - it < MINUTE } < PER_MINUTE
        if (allowed) {
            times.addLast(now)
            active.add(id)
        }
        return allowed
    }

    @Synchronized
    fun finish(id: String) {
        active.remove(id)
    }

    private companion object {
        const val HOUR = 3_600_000L
        const val MINUTE = 60_000L
        const val HOURLY = 100
        const val PER_MINUTE = 10
    }
}

private val calls = MiniAppCalls()

internal class MiniAppBridge(
    val manifest: MiniAppManifest,
    private val installed: File,
    private val live: () -> McpHandler? = { ToolRegistry.liveHandler },
) {
    val session = TaskCalls.MiniApp(manifest.id, manifest.name)

    suspend fun call(
        name: String,
        args: JsonObject,
    ): ToolResult? {
        val handler = live()
        val allowed = miniAppAllows(manifest, name, handler?.riskOf(name), handler?.groupOf(name))
        val now = TimeUnit.NANOSECONDS.toMillis(System.nanoTime())
        if (handler == null || !allowed || DryRun.requested(args)) return null
        return dispatchLimited(handler, name, args, now)
    }

    private suspend fun dispatchLimited(
        handler: McpHandler,
        name: String,
        args: JsonObject,
        now: Long,
    ): ToolResult? {
        if (!calls.start(manifest.id, now)) return null
        return try {
            dispatch(handler, name, args)
        } finally {
            calls.finish(manifest.id)
        }
    }

    private suspend fun dispatch(
        handler: McpHandler,
        name: String,
        args: JsonObject,
    ): ToolResult? =
        withContext(Dispatchers.IO + session + TaskCalls.Outward()) {
            val current = MiniAppManifests.parse(File(installed, "manifest.json").readText())
            if (current != manifest) return@withContext null
            handler.call(name, args)
        }
}
