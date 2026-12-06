package com.app.ralaunch.feature.steam

import com.app.ralaunch.feature.steam.model.SteamDownloadOutcome
import com.app.ralaunch.feature.steam.model.SteamDownloadState
import com.app.ralaunch.feature.steam.model.outcome
import org.junit.Assert.assertEquals
import org.junit.Test

class SteamDownloadOutcomeTest {

    @Test
    fun `Done navigates to import`() {
        assertEquals(
            SteamDownloadOutcome.NAVIGATE,
            SteamDownloadState.Done("/Downloads/Steam/Celeste").outcome()
        )
    }

    @Test
    fun `Failed shows the error`() {
        assertEquals(
            SteamDownloadOutcome.SHOW_ERROR,
            SteamDownloadState.Failed("No licenses loaded yet, try again").outcome()
        )
    }

    @Test
    fun `Idle never dies silently`() {
        assertEquals(
            SteamDownloadOutcome.MARK_INTERRUPTED,
            SteamDownloadState.Idle.outcome()
        )
    }

    @Test
    fun `Running is not a terminal state`() {
        assertEquals(
            SteamDownloadOutcome.MARK_INTERRUPTED,
            SteamDownloadState.Running("Preparing", 0f).outcome()
        )
    }
}
