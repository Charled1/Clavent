package dev.clavent.tools.files

import java.io.File

/**
 * The folder in Download where the agent's own files land. It carried the app's former name; that folder is emptied
 * into the new one at start-up, and a path that still names the old place (an old chat card, an old note of the
 * agent) finds the file in the new one. The trash took the new name in the same way.
 */
object AgentFolder {
    const val PATH = "Download/Clavent"
    const val FORMER = "Download/Orion"
    const val FORMER_TRASH = ".orion-trash"

    /** Both places, for a search or for sharing: a file whose name was taken stays in the old one. */
    val NAMES = listOf(PATH, FORMER).map { it.substringAfter('/') }

    /** [file] itself while it is there or was never in an old folder, else the same file in the new folder. */
    fun current(file: File): File =
        if (file.exists()) file else renamed(file, FORMER_TRASH, FileRules.TRASH) ?: renamed(file, FORMER, PATH) ?: file

    private fun renamed(
        file: File,
        former: String,
        new: String,
    ): File? {
        val path = file.invariantSeparatorsPath
        val at = path.lastIndexOf("/$former")
        val rest = if (at < 0) "" else path.substring(at + 1 + former.length)
        return if (at >= 0 && (rest.isEmpty() || rest.startsWith("/"))) File(path.take(at + 1) + new + rest) else null
    }

    /**
     * Moves what lies in the old folder and the old trash of [root] into the new ones; returns how many entries moved. Nothing is
     * overwritten: an entry whose name is taken stays where it is, and an old folder goes only once it is empty.
     */
    fun moveFormer(root: File): Int = move(root, FORMER, PATH) + move(root, FORMER_TRASH, FileRules.TRASH)

    private fun move(
        root: File,
        former: String,
        current: String,
    ): Int {
        val old = File(root, former)
        val entries = old.listFiles() ?: return 0
        val new = File(root, current).apply { mkdirs() }
        val moved =
            entries.count { entry ->
                val target = File(new, entry.name)
                !target.exists() && entry.renameTo(target)
            }
        if (old.list()?.isEmpty() == true) old.delete()
        return moved
    }
}
