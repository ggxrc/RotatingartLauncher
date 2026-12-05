package com.app.ralaunch.feature.steam

import com.app.ralaunch.feature.steam.data.SteamAutoSyncCoordinator
import com.app.ralaunch.feature.steam.model.SteamGame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SteamAutoSyncCoordinatorTest {

    @Test
    fun `maps known gameIds to steam games`() {
        assertEquals(SteamGame.CELESTE, SteamAutoSyncCoordinator.steamGameForGameId("Celeste"))
        assertEquals(SteamGame.CELESTE, SteamAutoSyncCoordinator.steamGameForGameId("Everest"))
        assertEquals(SteamGame.TERRARIA, SteamAutoSyncCoordinator.steamGameForGameId("Terraria"))
    }

    @Test
    fun `unmapped games have no steam sync or presence`() {
        assertNull(SteamAutoSyncCoordinator.steamGameForGameId("tModLoader"))
        assertNull(SteamAutoSyncCoordinator.steamGameForGameId("StardewValley"))
        assertNull(SteamAutoSyncCoordinator.steamGameForGameId("SMAPI"))
        assertNull(SteamAutoSyncCoordinator.steamGameForGameId(null))
        assertNull(SteamAutoSyncCoordinator.steamGameForGameId(""))
    }

    @Test
    fun `parses pending post game sync marker`() {
        assertEquals(
            SteamGame.CELESTE,
            SteamAutoSyncCoordinator.parsePendingGame(
                """{"game":"CELESTE","launchedAtMs":123}"""
            )
        )
        assertEquals(
            SteamGame.TERRARIA,
            SteamAutoSyncCoordinator.parsePendingGame(
                """{ "launchedAtMs" : 123, "game" : "TERRARIA" }"""
            )
        )
    }

    @Test
    fun `invalid pending marker is ignored`() {
        assertNull(SteamAutoSyncCoordinator.parsePendingGame(null))
        assertNull(SteamAutoSyncCoordinator.parsePendingGame(""))
        assertNull(SteamAutoSyncCoordinator.parsePendingGame("not json"))
        assertNull(SteamAutoSyncCoordinator.parsePendingGame("""{"game":"UNKNOWN"}"""))
    }
}
