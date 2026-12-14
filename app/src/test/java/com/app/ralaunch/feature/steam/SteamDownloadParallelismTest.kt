package com.app.ralaunch.feature.steam

import com.app.ralaunch.feature.steam.data.SteamDownloadParallelism
import org.junit.Assert.assertEquals
import org.junit.Test

class SteamDownloadParallelismTest {

    @Test
    fun `512MB heap uses JavaSteam library defaults`() {
        // The 2026-12-13 Terraria OOMs were the logger flooding the heap,
        // not parallelism: 24/8/4, 4/4/2, 2/2/1 and 1/1/1 all died the
        // same way until the log feedback loop was fixed (01c7aed2).
        val p = SteamDownloadParallelism.forDevice(cores = 8, maxHeapBytes = 512L * 1024 * 1024)
        assertEquals(SteamDownloadParallelism(8, 8, 1), p)
    }

    @Test
    fun `any heap uses JavaSteam library defaults, never back to 24 downloads`() {
        for (heap in listOf(512L, 1024L, 2048L)) {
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
