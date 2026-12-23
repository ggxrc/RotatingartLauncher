package com.app.ralaunch.feature.steam

import com.app.ralaunch.core.di.service.SettingsJson
import com.app.ralaunch.core.model.AppSettings
import com.app.ralaunch.feature.steam.model.SteamDownloadEffort
import com.app.ralaunch.feature.steam.model.resolveProfile
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SteamDownloadEffortTest {

    @Test
    fun `fromKey falls back to NORMAL for unknown or null values`() {
        assertEquals(SteamDownloadEffort.NORMAL, SteamDownloadEffort.fromKey(null))
        assertEquals(SteamDownloadEffort.NORMAL, SteamDownloadEffort.fromKey("unknown"))
        assertEquals(SteamDownloadEffort.SLOW, SteamDownloadEffort.fromKey("slow"))
        assertEquals(SteamDownloadEffort.NORMAL, SteamDownloadEffort.fromKey("normal"))
        assertEquals(SteamDownloadEffort.FAST, SteamDownloadEffort.fromKey("fast"))
        assertEquals(SteamDownloadEffort.MAX, SteamDownloadEffort.fromKey("max"))
    }

    @Test
    fun `profiles scale strictly monotonically across the 4 tiers`() {
        val heap = 512L * 1024 * 1024
        val profiles = SteamDownloadEffort.entries.map { it.resolveProfile(cores = 8, maxHeapBytes = heap) }

        for (i in 0 until profiles.size - 1) {
            assertTrue("concurrency must increase", profiles[i].maxConcurrentRequests < profiles[i + 1].maxConcurrentRequests)
            assertTrue("host window must increase", profiles[i].activeHostWindow < profiles[i + 1].activeHostWindow)
            assertTrue("stripes must increase", profiles[i].connectionStripes < profiles[i + 1].connectionStripes)
            assertTrue("decompress workers must increase", profiles[i].decompressWorkers < profiles[i + 1].decompressWorkers)
            assertTrue("disk writers must increase", profiles[i].diskWriteWorkers < profiles[i + 1].diskWriteWorkers)
            assertTrue("memory budget must increase", profiles[i].memoryBudgetBytes < profiles[i + 1].memoryBudgetBytes)
            assertTrue("fd cache must increase", profiles[i].openFileChannelCache < profiles[i + 1].openFileChannelCache)
            assertTrue("timeout must tighten", profiles[i].requestTimeoutMs > profiles[i + 1].requestTimeoutMs)
        }
    }

    @Test
    fun `max tier configures aggressive ceiling`() {
        val max = SteamDownloadEffort.MAX.resolveProfile(cores = 8, maxHeapBytes = 512L * 1024 * 1024)
        assertEquals(256, max.maxConcurrentRequests)
        assertEquals(16, max.activeHostWindow)
        assertEquals(8, max.connectionStripes)
        assertEquals(16, max.decompressWorkers)
        assertEquals(24, max.diskWriteWorkers)
        assertEquals(128, max.openFileChannelCache)
        assertEquals(10_000L, max.requestTimeoutMs)
        assertEquals(1_200L, max.hedgeDelayMs)
        assertTrue(max.boostThreadPriority)
        assertFalse(SteamDownloadEffort.FAST.resolveProfile(8, 512L * 1024 * 1024).boostThreadPriority)
    }

    @Test
    fun `settings json stays backward compatible and persists effort`() {
        val legacy = SettingsJson.decodeFromString<AppSettings>("{}")
        assertEquals("normal", legacy.steamDownloadEffort)

        val updated = legacy.copy(steamDownloadEffort = SteamDownloadEffort.MAX.key)
        val roundTripped = SettingsJson.decodeFromString<AppSettings>(SettingsJson.encodeToString(updated))
        assertEquals("max", roundTripped.steamDownloadEffort)
    }
}
