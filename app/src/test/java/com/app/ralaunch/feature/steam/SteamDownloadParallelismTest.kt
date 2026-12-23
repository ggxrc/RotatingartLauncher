package com.app.ralaunch.feature.steam

import com.app.ralaunch.feature.steam.data.SteamDownloadParallelism
import org.junit.Assert.assertEquals
import org.junit.Test

class SteamDownloadParallelismTest {

    @Test
    fun `512MB heap uses high HTTP2 concurrency with byte-budgeted pipeline`() {
        val p = SteamDownloadParallelism.forDevice(cores = 8, maxHeapBytes = 512L * 1024 * 1024)
        assertEquals(SteamDownloadParallelism(48, 4, 8), p)
    }

    @Test
    fun `larger heaps use higher bounded parallelism`() {
        for (heap in listOf(1024L, 2048L)) {
            val p = SteamDownloadParallelism.forDevice(cores = 8, maxHeapBytes = heap * 1024 * 1024)
            assertEquals(SteamDownloadParallelism(64, 6, 8), p)
        }
    }

    @Test
    fun `decompress never exceeds cores`() {
        val low = SteamDownloadParallelism.forDevice(cores = 1, maxHeapBytes = 512L * 1024 * 1024)
        assertEquals(1, low.maxDecompress)
        val high = SteamDownloadParallelism.forDevice(cores = 2, maxHeapBytes = 2L * 1024 * 1024 * 1024)
        assertEquals(2, high.maxDecompress)
    }
}
