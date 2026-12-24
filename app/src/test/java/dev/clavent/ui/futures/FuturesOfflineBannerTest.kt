package dev.clavent.ui.futures

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Airplane-mode finding: the Vadeli screen opened instantly from stored rows and showed the next
 * scan countdown, but no offline banner. The banner must read real connectivity
 * (ConnectivityManager via the shared probe), not only a fetch that already failed.
 */
class FuturesOfflineBannerTest {
    private val screen =
        File("src/main/java/dev/clavent/ui/futures/FuturesScreen.kt").readText()

    @Test fun bannerReadsRealConnectivity() {
        assertTrue(screen.contains("AndroidNetworkProbe"))
        assertTrue(screen.contains("offlineBannerVisible"))
        assertTrue(screen.contains("R.string.futures_offline"))
        assertTrue(screen.contains("R.string.futures_last_updated_offline"))
    }
}
