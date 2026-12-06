package com.app.ralaunch.feature.steam

import com.app.ralaunch.feature.steam.data.SteamDownloadWatchdog
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SteamDownloadWatchdogTest {

    @Test
    fun `no stall while callbacks keep arriving`() {
        assertFalse(SteamDownloadWatchdog.isStalled(lastActivityMs = 1_000L, nowMs = 2_000L))
        assertFalse(SteamDownloadWatchdog.isStalled(lastActivityMs = 0L, nowMs = SteamDownloadWatchdog.STALL_TIMEOUT_MS))
    }

    @Test
    fun `stalls after the timeout with no activity`() {
        assertTrue(
            SteamDownloadWatchdog.isStalled(
                lastActivityMs = 0L,
                nowMs = SteamDownloadWatchdog.STALL_TIMEOUT_MS + 1L
            )
        )
        assertTrue(
            SteamDownloadWatchdog.isStalled(
                lastActivityMs = 10_000L,
                nowMs = 10_000L + SteamDownloadWatchdog.STALL_TIMEOUT_MS + 60_000L
            )
        )
    }

    @Test
    fun `custom timeout is honored`() {
        assertFalse(SteamDownloadWatchdog.isStalled(lastActivityMs = 0L, nowMs = 5_000L, timeoutMs = 10_000L))
        assertTrue(SteamDownloadWatchdog.isStalled(lastActivityMs = 0L, nowMs = 10_001L, timeoutMs = 10_000L))
    }
}
