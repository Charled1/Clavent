package dev.clavent.chat

/** Total base64 characters the visible chat may hold as images: roughly 6 MB decoded, newest first. */
const val MAX_CHAT_IMAGE_CHARS = 8_000_000

/**
 * Caps the image payloads in the visible list (up to 300 items, each up to ~1.4 MB of base64): when the
 * total exceeds [budgetChars], the oldest images lose their payload first and the newest image always keeps
 * its own. Text, results and file references are untouched, so an evicted card simply shows no preview;
 * a list already under budget is returned as-is.
 */
fun evictImagesOverBudget(
    items: List<ChatItem>,
    budgetChars: Int = MAX_CHAT_IMAGE_CHARS,
): List<ChatItem> {
    val sizes = IntArray(items.size)
    var total = 0
    for (i in items.indices) {
        val chars = items[i].imageChars()
        sizes[i] = chars
        total += chars
    }
    if (total <= budgetChars) return items
    val out = items.toMutableList()
    var imagesLeft = sizes.count { it > 0 }
    var i = 0
    while (total > budgetChars && imagesLeft > 1 && i < out.size) {
        val chars = sizes[i]
        if (chars > 0) {
            total -= chars
            imagesLeft--
            out[i] = out[i].withoutImage()
        }
        i++
    }
    return out
}

private fun ChatItem.imageChars(): Int =
    when (this) {
        is ChatItem.Tool -> image?.second?.length ?: 0
        is ChatItem.Assistant -> image?.second?.length ?: 0
        else -> 0
    }

private fun ChatItem.withoutImage(): ChatItem =
    when (this) {
        is ChatItem.Tool -> copy(image = null)
        is ChatItem.Assistant -> copy(image = null)
        else -> this
    }
