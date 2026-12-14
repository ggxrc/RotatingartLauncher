package com.app.ralaunch.feature.steam

import com.app.ralaunch.feature.steam.data.SteamDownloadParallelism
import org.junit.Assert.assertEquals
import org.junit.Test

class SteamDownloadParallelismTest {

    @Test
    fun `512MB heap caps downloads and serializes decompress to avoid flatMapMerge buffer bloat`() {
        val p = SteamDownloadParallelism.forDevice(cores = 8, maxHeapBytes = 512L * 1024 * 1024)
        assertEquals(SteamDownloadParallelism(4, 1, 1), p)
    }

    @Test
    fun `larger heaps use JavaSteam library defaults, never back to 24 downloads`() {
        for (heap in listOf(1024L, 2048L)) {
            val p = SteamDownloadParallelism.forDevice(cores = 8, maxHeapBytes = heap * 1024 * 1024)
            assertEquals(SteamDownloadParallelism(8, 8, 1), p)
        }
    }

    @Test
    fun `decompress never exceeds cores`() {
        val p = SteamDownloadParallelism.forDevice(cores = 2, maxHeapBytes = 2L * 1024 * 1024 * 1024)
        assertEquals(2, p.maxDecompress)
    }
}
