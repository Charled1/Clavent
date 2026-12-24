package dev.clavent.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class PiperWorkerTest {
    @Test fun expiryWaitsForPlaybackAndThenUnloads() {
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val unloaded = CountDownLatch(1)
        val worker = PiperWorker({ unloaded.countDown() }, idleMs = 20)
        worker.execute {
            started.countDown()
            finish.await(5, TimeUnit.SECONDS)
        }
        try {
            assertTrue(started.await(3, TimeUnit.SECONDS))
            assertFalse(unloaded.await(80, TimeUnit.MILLISECONDS))
        } finally {
            finish.countDown()
        }
        assertTrue(unloaded.await(3, TimeUnit.SECONDS))
    }

    @Test fun cancelledWarmupUnloadsAfterTheNativeCallReturns() {
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val released = CountDownLatch(1)
        val worker = PiperWorker({ released.countDown() })
        worker.execute {
            started.countDown()
            finish.await(5, TimeUnit.SECONDS)
        }
        try {
            assertTrue(started.await(3, TimeUnit.SECONDS))
            worker.release()
            assertFalse(released.await(80, TimeUnit.MILLISECONDS))
        } finally {
            finish.countDown()
        }
        assertTrue(released.await(3, TimeUnit.SECONDS))
    }

    @Test fun backgroundReleasesWithoutWaitingForExpiry() {
        val unloaded = CountDownLatch(1)
        val worker = PiperWorker({ unloaded.countDown() })
        worker.execute {}
        worker.release()
        assertTrue(unloaded.await(3, TimeUnit.SECONDS))
    }
}
