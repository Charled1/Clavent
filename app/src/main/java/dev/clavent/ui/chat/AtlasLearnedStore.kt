package dev.clavent.ui.chat

import java.io.File

/**
 * [AtlasLearning]'s items in one small file on the device (no backup, never logged). Written only when an observation
 * changes something; a broken or missing file reads as nothing learned yet.
 */
class AtlasLearnedStore(
    private val file: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var items: List<AtlasLearning.Item>? = null

    @Synchronized
    fun all(): List<AtlasLearning.Item> = items ?: (runCatching { AtlasLearning.decode(file.readText()) }.getOrDefault(emptyList())).also { items = it }

    @Synchronized
    fun observe(
        pkg: String,
        kind: AtlasLearning.Kind,
        value: String,
    ) {
        val before = all()
        val after = AtlasLearning.observe(before, pkg, kind, value, clock())
        if (after == before) return
        items = after
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(AtlasLearning.encode(after))
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }

    /** Forgets everything learned for [pkg] (or everything with null). */
    @Synchronized
    fun forget(pkg: String? = null) {
        items = if (pkg == null) emptyList() else all().filter { it.pkg != pkg }
        runCatching { file.writeText(AtlasLearning.encode(items.orEmpty())) }
    }
}
