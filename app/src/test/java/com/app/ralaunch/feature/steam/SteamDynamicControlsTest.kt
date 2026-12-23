package com.app.ralaunch.feature.steam

import com.app.ralaunch.feature.steam.data.download.ByteArrayPool
import com.app.ralaunch.feature.steam.data.download.DynamicByteBudget
import com.app.ralaunch.feature.steam.data.download.DynamicPermitPool
import com.app.ralaunch.feature.steam.data.download.SlidingRateTracker
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class SteamDynamicControlsTest {

    @Test
    fun `DynamicPermitPool wakes parked waiters when limit increases live`() = runBlocking {
        val pool = DynamicPermitPool(initialLimit = 1)
        pool.acquire()
        val acquiredSecond = AtomicBoolean(false)
        val waiter = async {
            pool.acquire()
            acquiredSecond.set(true)
        }
        delay(25)
        assertTrue(!acquiredSecond.get())
        pool.setLimit(2)
        waiter.await()
        assertTrue(acquiredSecond.get())
        assertEquals(2, pool.activeCount)
        pool.release()
        pool.release()
        assertEquals(0, pool.activeCount)
    }

    @Test
    fun `DynamicPermitPool does not leak permits when waiter is cancelled`() = runBlocking {
        val pool = DynamicPermitPool(initialLimit = 1)
        pool.acquire()
        val cancelled = async {
            pool.acquire()
        }
        delay(20)
        cancelled.cancel()
        delay(20)
        pool.release()
        assertEquals(0, pool.activeCount)

        // Should acquire immediately without deadlocking.
        pool.acquire()
        assertEquals(1, pool.activeCount)
        pool.release()
    }

    @Test
    fun `DynamicByteBudget allows oversized chunk when idle and resizes live`() = runBlocking {
        val budget = DynamicByteBudget(initialMaxBytes = 1024L)
        val granted = budget.acquire(4096L)
        assertEquals(1024L, granted)

        val woke = AtomicBoolean(false)
        val waiter = async {
            val g = budget.acquire(512L)
            woke.set(true)
            budget.release(g)
        }
        delay(20)
        assertTrue(!woke.get())
        budget.setMaxBytes(2048L)
        waiter.await()
        assertTrue(woke.get())
        budget.release(granted)
    }

    @Test
    fun `ByteArrayPool reuses buffers and respects cap shrinking`() {
        val pool = ByteArrayPool(initialMaxPoolBytes = 64L * 1024)
        val a = pool.borrow(1000)
        assertEquals(4_096, a.size)
        pool.recycle(a)
        val b = pool.borrow(1000)
        assertSame(a, b)

        pool.recycle(b)
        pool.setMaxPoolBytes(0L)
        pool.clear()
        val c = pool.borrow(1000)
        assertTrue(c !== a)
    }

    @Test
    fun `SlidingRateTracker computes speed and small-file ETA accurately`() {
        val tracker = SlidingRateTracker(windowMs = 3_000L)
        tracker.record(nowMs = 1_000L, bytesDelta = 1_000_000L, filesDelta = 100)
        tracker.record(nowMs = 2_000L, bytesDelta = 1_000_000L, filesDelta = 100)

        val snap = tracker.snapshot(
            nowMs = 2_000L,
            downloadedBytes = 2_000_000L,
            totalBytes = 10_000_000L,
            completedFiles = 200,
            totalFiles = 10_200
        )
        assertEquals(2_000_000L, snap.bytesPerSecond)
        assertEquals(200f, snap.filesPerSecond, 0.5f)
        assertNotNull(snap.etaSeconds)
        // File ETA (10000 / 200 = 50s) dominates byte ETA (8MB / 2MB/s = 4s).
        assertEquals(50L, snap.etaSeconds)
    }
}
