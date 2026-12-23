package com.app.ralaunch.feature.steam.model

/**
 * Effort level controlling how aggressively the Steam download engine drives
 * CDN concurrency, connection stripes, memory budget, decompression threads,
 * disk writers, and speculative hedged retries. Independent of ISP speed caps.
 */
enum class SteamDownloadEffort(val key: String) {
    SLOW("slow"),
    NORMAL("normal"),
    FAST("fast"),
    MAX("max");

    companion object {
        fun fromKey(key: String?): SteamDownloadEffort =
            entries.find { it.key == key } ?: NORMAL
    }
}

/** Resolved runtime limits for a [SteamDownloadEffort] on a specific device. */
data class SteamEffortProfile(
    val maxConcurrentRequests: Int,
    val activeHostWindow: Int,
    val connectionStripes: Int,
    val decompressWorkers: Int,
    val diskWriteWorkers: Int,
    val memoryBudgetBytes: Long,
    val openFileChannelCache: Int,
    val requestTimeoutMs: Long,
    val hedgeDelayMs: Long,
    val workerPacingMs: Long,
    val boostThreadPriority: Boolean
)

/**
 * Computes concrete engine limits for [this] effort tier.
 * [SteamDownloadEffort.MAX] intentionally disregards device battery, heat, and
 * background friendliness to extract maximum throughput from Steam's CDN.
 */
fun SteamDownloadEffort.resolveProfile(cores: Int, maxHeapBytes: Long): SteamEffortProfile {
    val safeCores = cores.coerceAtLeast(1)
    val safeHeap = if (maxHeapBytes > 0L) maxHeapBytes else 512L * 1024 * 1024
    return when (this) {
        SteamDownloadEffort.SLOW -> SteamEffortProfile(
            maxConcurrentRequests = 8,
            activeHostWindow = 2,
            connectionStripes = 1,
            decompressWorkers = 1,
            diskWriteWorkers = 2,
            memoryBudgetBytes = 12L * 1024 * 1024,
            openFileChannelCache = 8,
            requestTimeoutMs = 25_000L,
            hedgeDelayMs = 0L,
            workerPacingMs = 15L,
            boostThreadPriority = false
        )
        SteamDownloadEffort.NORMAL -> SteamEffortProfile(
            maxConcurrentRequests = 32,
            activeHostWindow = 4,
            connectionStripes = 2,
            decompressWorkers = (safeCores / 2).coerceIn(2, 4),
            diskWriteWorkers = 6,
            memoryBudgetBytes = (safeHeap / 10).coerceIn(32L * 1024 * 1024, 64L * 1024 * 1024),
            openFileChannelCache = 24,
            requestTimeoutMs = 20_000L,
            hedgeDelayMs = 0L,
            workerPacingMs = 0L,
            boostThreadPriority = false
        )
        SteamDownloadEffort.FAST -> SteamEffortProfile(
            maxConcurrentRequests = 96,
            activeHostWindow = 8,
            connectionStripes = 4,
            decompressWorkers = (safeCores - 1).coerceIn(2, 8),
            diskWriteWorkers = 12,
            memoryBudgetBytes = (safeHeap / 4).coerceIn(64L * 1024 * 1024, 160L * 1024 * 1024),
            openFileChannelCache = 64,
            requestTimeoutMs = 15_000L,
            hedgeDelayMs = 2_500L,
            workerPacingMs = 0L,
            boostThreadPriority = false
        )
        SteamDownloadEffort.MAX -> SteamEffortProfile(
            maxConcurrentRequests = 256,
            activeHostWindow = 16,
            connectionStripes = 8,
            decompressWorkers = (safeCores * 2).coerceIn(4, 16),
            diskWriteWorkers = 24,
            memoryBudgetBytes = ((safeHeap * 65L) / 100L).coerceIn(192L * 1024 * 1024, 512L * 1024 * 1024),
            openFileChannelCache = 128,
            requestTimeoutMs = 10_000L,
            hedgeDelayMs = 1_200L,
            workerPacingMs = 0L,
            boostThreadPriority = true
        )
    }
}
