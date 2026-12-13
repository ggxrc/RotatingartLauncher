package com.app.ralaunch.feature.steam

import com.app.ralaunch.feature.steam.data.SteamDownloadParallelism
import org.junit.Assert.assertEquals
import org.junit.Test

class SteamDownloadParallelismTest {

    @Test
    fun `512MB heap stays well below the parallelism that OOMed`() {
        // Terraria download OOMed on a 512MB largeHeap with 24/8/4,
        // and again with 4/4/2 (2026-12-13): pipeline buffers retained
        // between stages need real headroom on small heaps.
        val p = SteamDownloadParallelism.forDevice(cores = 8, maxHeapBytes = 512L * 1024 * 1024)
        assertEquals(SteamDownloadParallelism(1, 1, 1), p)
    }

    @Test
    fun `1GB heap uses JavaSteam download default`() {
        val p = SteamDownloadParallelism.forDevice(cores = 8, maxHeapBytes = 1024L * 1024 * 1024)
        assertEquals(SteamDownloadParallelism(8, 6, 2), p)
    }

    @Test
    fun `large heap scales up but never back to 24 downloads`() {
        val p = SteamDownloadParallelism.forDevice(cores = 8, maxHeapBytes = 2L * 1024 * 1024 * 1024)
        assertEquals(SteamDownloadParallelism(16, 8, 4), p)
    }

    @Test
    fun `decompress never exceeds cores`() {
        val p = SteamDownloadParallelism.forDevice(cores = 2, maxHeapBytes = 2L * 1024 * 1024 * 1024)
        assertEquals(2, p.maxDecompress)
    }
}
