package dev.clavent.ui.pages

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.InfiniteAnimationPolicy
import androidx.compose.ui.platform.WindowRecomposerPolicy
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import dev.clavent.ClaventApp
import kotlinx.coroutines.awaitCancellation

class PageShotApplication : ClaventApp() {
    @OptIn(InternalComposeUiApi::class, ExperimentalComposeUiApi::class)
    override fun onCreate() {
        // No page may reach the network from a unit test.
        System.setProperty("http.proxyHost", "127.0.0.1")
        System.setProperty("http.proxyPort", "9")
        System.setProperty("https.proxyHost", "127.0.0.1")
        System.setProperty("https.proxyPort", "9")
        MemoryKeyStore.install()
        WindowRecomposerPolicy.setFactory { view -> view.createLifecycleAwareWindowRecomposer(Still) }
        super.onCreate()
    }

    private object Still : InfiniteAnimationPolicy {
        override suspend fun <R> onInfiniteOperation(block: suspend () -> R): R = awaitCancellation()
    }
}
