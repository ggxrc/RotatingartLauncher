package com.app.ralaunch.feature.steam.data.download

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Resizeable, zero-polling permit pool for live-switching concurrency limits.
 * Non-suspending [release] and [setLimit] are safe in `finally` and cancellation hooks.
 */
internal class DynamicPermitPool(initialLimit: Int) {
    private val lock = Any()
    private var limit: Int = initialLimit.coerceAtLeast(1)
    private var inUse: Int = 0
    private val waiters = ArrayDeque<CompletableDeferred<Unit>>()
    private val activeAtomic = AtomicInteger(0)

    val activeCount: Int get() = activeAtomic.get()

    suspend fun acquire() {
        val waiter: CompletableDeferred<Unit> = synchronized(lock) {
            if (inUse < limit) {
                inUse++
                activeAtomic.incrementAndGet()
                return
            }
            CompletableDeferred<Unit>().also { waiters.addLast(it) }
        }
        try {
            waiter.await()
        } catch (e: CancellationException) {
            val wonRace = synchronized(lock) {
                !waiters.remove(waiter)
            }
            // If release()/setLimit() already popped and completed this waiter, return the permit.
            if (wonRace && waiter.isCompleted && !waiter.isCancelled) {
                release()
            }
            throw e
        }
    }

    fun release() {
        var toWake: CompletableDeferred<Unit>? = null
        synchronized(lock) {
            inUse = (inUse - 1).coerceAtLeast(0)
            activeAtomic.decrementAndGet()
            while (inUse < limit && waiters.isNotEmpty()) {
                val next = waiters.removeFirst()
                if (!next.isCancelled && !next.isCompleted) {
                    inUse++
                    activeAtomic.incrementAndGet()
                    toWake = next
                    break
                }
            }
        }
        toWake?.complete(Unit)
    }

    suspend inline fun <T> withPermit(block: () -> T): T {
        acquire()
        try {
            return block()
        } finally {
            release()
        }
    }

    fun setLimit(newLimit: Int) {
        val toWake = mutableListOf<CompletableDeferred<Unit>>()
        synchronized(lock) {
            limit = newLimit.coerceAtLeast(1)
            while (inUse < limit && waiters.isNotEmpty()) {
                val next = waiters.removeFirst()
                if (!next.isCancelled && !next.isCompleted) {
                    inUse++
                    activeAtomic.incrementAndGet()
                    toWake.add(next)
                }
            }
        }
        toWake.forEach { it.complete(Unit) }
    }
}

/**
 * Resizeable, zero-polling byte budget that caps total in-flight chunk memory.
 * Allows an acquisition whenever [usedBytes] is 0 so oversized chunks never deadlock.
 */
internal class DynamicByteBudget(initialMaxBytes: Long) {
    private class Waiter(val bytes: Long, val signal: CompletableDeferred<Unit>)

    private val lock = Any()
    private var maxBytes: Long = initialMaxBytes.coerceAtLeast(1L)
    private var usedBytes: Long = 0L
    private val waiters = ArrayDeque<Waiter>()

    suspend fun acquire(bytes: Long): Long {
        val safeRequest = bytes.coerceAtLeast(1L)
        val granted: Long
        val waiter: Waiter
        synchronized(lock) {
            val capped = safeRequest.coerceAtMost(maxBytes)
            if (waiters.isEmpty() && (usedBytes + capped <= maxBytes || usedBytes == 0L)) {
                usedBytes += capped
                return capped
            }
            granted = capped
            waiter = Waiter(granted, CompletableDeferred())
            waiters.addLast(waiter)
        }
        try {
            waiter.signal.await()
            return waiter.bytes
        } catch (e: CancellationException) {
            val wonRace = synchronized(lock) {
                !waiters.remove(waiter)
            }
            if (wonRace && waiter.signal.isCompleted && !waiter.signal.isCancelled) {
                release(waiter.bytes)
            }
            throw e
        }
    }

    fun release(bytes: Long) {
        if (bytes <= 0L) return
        val toWake = drainWaiters(freed = bytes)
        toWake.forEach { it.complete(Unit) }
    }

    fun setMaxBytes(newMaxBytes: Long) {
        val toWake: List<CompletableDeferred<Unit>>
        synchronized(lock) {
            maxBytes = newMaxBytes.coerceAtLeast(1L)
            toWake = drainWaitersLocked()
        }
        toWake.forEach { it.complete(Unit) }
    }

    private fun drainWaiters(freed: Long): List<CompletableDeferred<Unit>> = synchronized(lock) {
        usedBytes = (usedBytes - freed).coerceAtLeast(0L)
        drainWaitersLocked()
    }

    private fun drainWaitersLocked(): List<CompletableDeferred<Unit>> {
        val toWake = mutableListOf<CompletableDeferred<Unit>>()
        while (waiters.isNotEmpty()) {
            val head = waiters.first()
            if (head.signal.isCancelled || head.signal.isCompleted) {
                waiters.removeFirst()
                continue
            }
            val effective = head.bytes.coerceAtMost(maxBytes)
            if (usedBytes + effective <= maxBytes || usedBytes == 0L) {
                waiters.removeFirst()
                usedBytes += head.bytes
                toWake.add(head.signal)
            } else {
                break
            }
        }
        return toWake
    }
}

/**
 * Lock-free bucketed ByteArray pool to cut GC churn during high-throughput downloads.
 */
internal class ByteArrayPool(initialMaxPoolBytes: Long) {
    private val maxPoolBytes = AtomicLong(initialMaxPoolBytes.coerceAtLeast(0L))
    private val pooledBytes = AtomicLong(0L)
    private val buckets = BUCKET_SIZES.map { ConcurrentLinkedQueue<ByteArray>() }

    fun borrow(minSize: Int): ByteArray {
        if (minSize <= 0) return ByteArray(0)
        val idx = bucketIndex(minSize)
        if (idx < 0) return ByteArray(minSize)
        val reused = buckets[idx].poll()
        if (reused != null) {
            pooledBytes.addAndGet(-reused.size.toLong())
            return reused
        }
        return ByteArray(BUCKET_SIZES[idx])
    }

    fun recycle(buf: ByteArray) {
        val idx = exactBucketIndex(buf.size)
        if (idx < 0) return
        val size = buf.size.toLong()
        while (true) {
            val current = pooledBytes.get()
            if (current + size > maxPoolBytes.get()) return
            if (pooledBytes.compareAndSet(current, current + size)) {
                buckets[idx].offer(buf)
                return
            }
        }
    }

    fun setMaxPoolBytes(newCap: Long) {
        val cap = newCap.coerceAtLeast(0L)
        maxPoolBytes.set(cap)
        if (pooledBytes.get() <= cap) return
        for (i in buckets.indices.reversed()) {
            while (pooledBytes.get() > cap) {
                val dropped = buckets[i].poll() ?: break
                pooledBytes.addAndGet(-dropped.size.toLong())
            }
        }
    }

    fun clear() {
        for (queue in buckets) {
            while (true) {
                val dropped = queue.poll() ?: break
                pooledBytes.addAndGet(-dropped.size.toLong())
            }
        }
        pooledBytes.set(0L)
    }

    private fun bucketIndex(minSize: Int): Int {
        for (i in BUCKET_SIZES.indices) {
            if (BUCKET_SIZES[i] >= minSize) return i
        }
        return -1
    }

    private fun exactBucketIndex(size: Int): Int {
        for (i in BUCKET_SIZES.indices) {
            if (BUCKET_SIZES[i] == size) return i
        }
        return -1
    }

    private companion object {
        val BUCKET_SIZES = intArrayOf(
            4_096,
            16_384,
            65_536,
            262_144,
            524_288,
            1_048_576,
            2_097_152,
            4_194_304
        )
    }
}

internal data class RateSnapshot(
    val bytesPerSecond: Long,
    val filesPerSecond: Float,
    val etaSeconds: Long?
)

/**
 * Sliding-window throughput and dual-metric ETA tracker.
 * Coalesces events into 100 ms buckets over [windowMs].
 */
internal class SlidingRateTracker(private val windowMs: Long = 3_000L) {
    private class Bucket(val timestampMs: Long, var bytes: Long, var files: Int)

    private val lock = Any()
    private val buckets = ArrayDeque<Bucket>()
    private var firstSampleMs: Long = -1L

    fun record(nowMs: Long, bytesDelta: Long, filesDelta: Int) {
        if (bytesDelta <= 0L && filesDelta <= 0) return
        synchronized(lock) {
            if (firstSampleMs < 0L) firstSampleMs = nowMs
            val last = buckets.lastOrNull()
            if (last != null && nowMs - last.timestampMs < BUCKET_MS) {
                last.bytes += bytesDelta.coerceAtLeast(0L)
                last.files += filesDelta.coerceAtLeast(0)
            } else {
                buckets.addLast(Bucket(nowMs, bytesDelta.coerceAtLeast(0L), filesDelta.coerceAtLeast(0)))
            }
            pruneLocked(nowMs)
        }
    }

    fun snapshot(
        nowMs: Long,
        downloadedBytes: Long,
        totalBytes: Long,
        completedFiles: Int,
        totalFiles: Int
    ): RateSnapshot {
        val sumBytes: Long
        val sumFiles: Int
        val spanMs: Long
        synchronized(lock) {
            pruneLocked(nowMs)
            sumBytes = buckets.sumOf { it.bytes }
            sumFiles = buckets.sumOf { it.files }
            val start = firstSampleMs
            spanMs = if (start < 0L) 0L else (nowMs - start).coerceIn(250L, windowMs)
        }
        if (spanMs <= 0L) return RateSnapshot(0L, 0f, null)
        val bytesPerSec = (sumBytes * 1_000L) / spanMs
        val filesPerSec = (sumFiles * 1_000f) / spanMs.toFloat()

        val remainingBytes = (totalBytes - downloadedBytes).coerceAtLeast(0L)
        val byteEta = if (bytesPerSec > 0L && totalBytes > 0L) remainingBytes / bytesPerSec else null

        val remainingFiles = (totalFiles - completedFiles).coerceAtLeast(0)
        val fileEta = if (totalFiles >= SMALL_FILE_ETA_THRESHOLD && remainingFiles > 0 && filesPerSec > 0f) {
            (remainingFiles / filesPerSec).toLong()
        } else {
            null
        }

        val eta = when {
            byteEta != null && fileEta != null -> maxOf(byteEta, fileEta)
            byteEta != null -> byteEta
            else -> fileEta
        }
        return RateSnapshot(bytesPerSec, filesPerSec, eta)
    }

    private fun pruneLocked(nowMs: Long) {
        val cutoff = nowMs - windowMs
        while (buckets.isNotEmpty() && buckets.first().timestampMs < cutoff) {
            buckets.removeFirst()
        }
    }

    private companion object {
        const val BUCKET_MS = 100L
        const val SMALL_FILE_ETA_THRESHOLD = 200
    }
}
