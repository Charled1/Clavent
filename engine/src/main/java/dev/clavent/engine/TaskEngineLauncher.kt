package dev.clavent.engine

import android.content.Context
import dev.clavent.mcp.RemoteMcpServer
import dev.clavent.mcp.RemoteMcpStore
import dev.clavent.mcp.RemoteMcpTokens
import dev.clavent.settings.ProviderSecrets
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit

/**
 * Starts one task engine: `libdshnode.so` exec'd from nativeLibraryDir (a PIE `node` executable, DSH
 * native/dshnode/main.cc; exec from there is allowed at targetSdk 28) as a child of the app's main process, with the
 * same prepared engine, environment and argv as the chat engine except the phone-mcp bearer, which is the run's own
 * token. stderr goes to `logs/task-engine.log` (overwritten per run).
 */
class TaskEngineLauncher(
    private val context: Context,
    private val providers: EngineProviders,
    private val secrets: ProviderSecrets,
    private val personality: () -> String = { "short" },
    private val lightRoute: () -> String? = { null },
    private val mcpTokens: (List<RemoteMcpServer>) -> Map<String, String> = RemoteMcpTokens(secrets)::forServers,
) : TaskEngine.Launcher {
    override fun start(phoneMcpToken: String): TaskEngine.TaskProcess {
        // This launcher runs in the main process, so reading the injected main-process seams here
        // gives the same fresh values the chat engine receives over the binder (P0-5).
        val reader =
            EngineLaunchReader(
                EngineLaunchValuesSource {
                    val servers = RemoteMcpStore(context.filesDir).all()
                    EngineLaunchValues(
                        phoneMcpToken = phoneMcpToken,
                        personality = personality(),
                        providers = providers.engineProviders(),
                        keys = providers.keys(),
                        mcpTokens = mcpTokens(servers),
                        remoteMcpServers = servers,
                        lightRoute = lightRoute(),
                    )
                },
            )
        val prepared = EngineLaunch.prepare(context, reader)
        val node = File(context.applicationInfo.nativeLibraryDir, "libdshnode.so")
        // EngineEnv.argv has no program name (nativeStart adds "node"); here the executable path is argv[0].
        val command = listOf(node.path) + EngineEnv.argv(prepared.engineDir, prepared.proxy)
        val logs = File(context.filesDir, "logs").apply { mkdirs() }
        val process =
            ProcessBuilder(command)
                .directory(File(prepared.env.getValue("HOME")))
                .redirectError(File(logs, "task-engine.log"))
                .apply {
                    // On top of the app process environment, like the chat engine; values hold secrets: never logged.
                    environment().putAll(prepared.env)
                }.start()
        return Proc(process)
    }

    private class Proc(private val p: Process) : TaskEngine.TaskProcess {
        override val pid: Long = pidOf(p)
        override val stdin: OutputStream get() = p.outputStream
        override val stdout: InputStream get() = p.inputStream

        override fun isAlive() = p.isAlive

        override fun waitFor(ms: Long) = p.waitFor(ms, TimeUnit.MILLISECONDS)

        override fun destroyForcibly() {
            p.destroyForcibly()
        }
    }

    private companion object {
        /** java.lang.Process.pid() where present, else Android's UNIXProcess `pid` field; 0 when neither works. */
        fun pidOf(p: Process): Long =
            runCatching { (Process::class.java.getMethod("pid").invoke(p) as Number).toLong() }.getOrNull()
                ?: runCatching { p.javaClass.getDeclaredField("pid").apply { isAccessible = true }.getInt(p).toLong() }.getOrNull()
                ?: 0L
    }
}
