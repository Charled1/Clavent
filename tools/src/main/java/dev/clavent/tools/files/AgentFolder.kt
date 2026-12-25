package dev.clavent.tools.files

import java.io.File

/**
 * The folder in Download where the agent's own files land. It carried the app's former name: a path that still names
 * the old place (an old chat card, an old note of the agent) finds the file in the new one, the trash too.
 */
object AgentFolder {
    const val PATH = "Download/Clavent"
    const val FORMER = "Download/Orion"
    const val FORMER_TRASH = ".orion-trash"

    /** Both places, for a search or for sharing: a file whose name was taken stays in the old one. */
    val NAMES = listOf(PATH, FORMER).map { it.substringAfter('/') }

    /** [file] itself while it is there or was never in an old folder, else the same file in the new folder. */
    fun current(file: File): File = if (file.exists()) file else renamed(file, FORMER_TRASH, FileRules.TRASH) ?: renamed(file, FORMER, PATH) ?: file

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
}
