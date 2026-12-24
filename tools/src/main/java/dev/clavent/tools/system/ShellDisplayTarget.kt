package dev.clavent.tools.system

/** Where shell commands run (G2/A1 seam): the background display when ready, else null = the user's screen. */
interface ShellDisplayTarget {
    suspend fun ensure(): Int?
}
