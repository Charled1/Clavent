package dev.clavent.ui.chat

import androidx.compose.ui.graphics.ImageBitmap
import dev.clavent.diag.DiagLog
import kotlinx.coroutines.CancellationException

/** One app on the map, with its launcher icon. */
internal class AtlasNode(val app: AppAtlas.App, val icon: ImageBitmap?)

/**
 * [loadNodes] execution without the crash: a loading failure shows the empty fallback (no map)
 * instead of propagating.
 */
internal fun loadNodesOrEmpty(load: () -> List<AtlasNode>): List<AtlasNode> =
    runCatching(load).getOrElse { failure ->
        if (failure is CancellationException || failure is Error) throw failure
        DiagLog.error("atlas", "nodes failed to load; showing no map", failure)
        emptyList()
    }
