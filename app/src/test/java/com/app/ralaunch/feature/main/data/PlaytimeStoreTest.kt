package com.app.ralaunch.feature.main.data

import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.core.logging.contract.Logger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PlaytimeStoreTest {

    @get:Rule
    val tempDir = TemporaryFolder()

    // AppLog cai no android.util.Log (stub na JVM) sem logger instalado:
    // os caminhos de descarte do store logam, então instala um no-op aqui.
    @Before
    fun setUp() {
        AppLog.install(NoOpLogger())
    }

    @After
    fun tearDown() {
        AppLog.reset()
    }

    private class NoOpLogger : Logger {
        override fun v(tag: String, message: String): Int = 0
        override fun v(tag: String, message: String, throwable: Throwable?): Int = 0
        override fun d(tag: String, message: String): Int = 0
        override fun d(tag: String, message: String, throwable: Throwable?): Int = 0
        override fun i(tag: String, message: String): Int = 0
        override fun i(tag: String, message: String, throwable: Throwable?): Int = 0
        override fun w(tag: String, message: String): Int = 0
        override fun w(tag: String, message: String, throwable: Throwable?): Int = 0
        override fun e(tag: String, message: String): Int = 0
        override fun e(tag: String, message: String, throwable: Throwable?): Int = 0
    }

    private fun store() = PlaytimeStore(tempDir.root)

    @Test
    fun `endSession without begin returns null`() {
        assertNull(store().endSession(1_000L))
    }

    @Test
    fun `records a session and accumulates totals`() {
        val playtime = store()
        playtime.beginSession("celeste_a1b2c3d4", startedAtMs = 1_000L)

        val finished = playtime.endSession(endedAtMs = 1_000L + 90 * 60_000L)

        assertEquals("celeste_a1b2c3d4", finished?.gameId)
        assertEquals(90 * 60_000L, finished?.entry?.totalMs)
        assertEquals(1_000L + 90 * 60_000L, finished?.entry?.lastPlayedAtMs)
        assertEquals(1, finished?.entry?.sessions)
        assertEquals(90 * 60_000L, playtime.entryFor("celeste_a1b2c3d4")?.totalMs)
    }

    @Test
    fun `accumulates across sessions`() {
        val playtime = store()
        playtime.beginSession("celeste_a1b2c3d4", startedAtMs = 0L)
        playtime.endSession(endedAtMs = 30 * 60_000L)
        playtime.beginSession("celeste_a1b2c3d4", startedAtMs = 100_000L)
        val finished = playtime.endSession(endedAtMs = 100_000L + 15 * 60_000L)

        assertEquals(45 * 60_000L, finished?.entry?.totalMs)
        assertEquals(2, finished?.entry?.sessions)
        assertEquals(100_000L + 15 * 60_000L, finished?.entry?.lastPlayedAtMs)
    }

    @Test
    fun `keeps games independent`() {
        val playtime = store()
        playtime.beginSession("celeste_a1b2c3d4", startedAtMs = 0L)
        playtime.endSession(endedAtMs = 10 * 60_000L)
        playtime.beginSession("terraria_x9y8z7w6", startedAtMs = 0L)
        playtime.endSession(endedAtMs = 5 * 60_000L)

        assertEquals(10 * 60_000L, playtime.entryFor("celeste_a1b2c3d4")?.totalMs)
        assertEquals(5 * 60_000L, playtime.entryFor("terraria_x9y8z7w6")?.totalMs)
        assertEquals(2, playtime.snapshot().size)
    }

    @Test
    fun `ignores sessions longer than 24h as stale`() {
        val playtime = store()
        playtime.beginSession("celeste_a1b2c3d4", startedAtMs = 0L)

        assertNull(playtime.endSession(endedAtMs = PlaytimeStore.MAX_SESSION_MS + 1L))
        assertTrue(playtime.snapshot().isEmpty())
        // A sessão obsoleta foi consumida: não contamina a próxima.
        playtime.beginSession("celeste_a1b2c3d4", startedAtMs = 0L)
        assertEquals(60_000L, playtime.endSession(endedAtMs = 60_000L)?.entry?.totalMs)
    }

    @Test
    fun `ignores non-positive duration`() {
        val playtime = store()
        playtime.beginSession("celeste_a1b2c3d4", startedAtMs = 60_000L)

        assertNull(playtime.endSession(endedAtMs = 60_000L))
        assertTrue(playtime.snapshot().isEmpty())
    }

    @Test
    fun `session is consumed once`() {
        val playtime = store()
        playtime.beginSession("celeste_a1b2c3d4", startedAtMs = 0L)

        playtime.endSession(endedAtMs = 60_000L)
        assertNull(playtime.endSession(endedAtMs = 120_000L))
        assertEquals(1, playtime.entryFor("celeste_a1b2c3d4")?.sessions)
    }

    @Test
    fun `begin overwrites a pending session`() {
        val playtime = store()
        playtime.beginSession("celeste_a1b2c3d4", startedAtMs = 0L)
        playtime.beginSession("terraria_x9y8z7w6", startedAtMs = 1_000L)

        val finished = playtime.endSession(endedAtMs = 1_000L + 60_000L)
        assertEquals("terraria_x9y8z7w6", finished?.gameId)
        assertNull(playtime.entryFor("celeste_a1b2c3d4"))
    }

    @Test
    fun `persists across instances`() {
        store().let { playtime ->
            playtime.beginSession("celeste_a1b2c3d4", startedAtMs = 0L)
            playtime.endSession(endedAtMs = 42 * 60_000L)
        }

        val reloaded = store()
        assertEquals(42 * 60_000L, reloaded.entryFor("celeste_a1b2c3d4")?.totalMs)
        assertEquals(1, reloaded.entryFor("celeste_a1b2c3d4")?.sessions)
    }

    @Test
    fun `corrupt store file is ignored, not fatal`() {
        File(tempDir.root, "playtime.json").writeText("not json {", Charsets.UTF_8)

        assertTrue(store().snapshot().isEmpty())
        assertNull(store().entryFor("celeste_a1b2c3d4"))
    }

    @Test
    fun `corrupt session file is consumed, not fatal`() {
        File(tempDir.root, "playtime_session.json").writeText("{broken", Charsets.UTF_8)

        val playtime = store()
        assertNull(playtime.endSession(endedAtMs = 60_000L))
        assertTrue(playtime.snapshot().isEmpty())
        // A próxima sessão funciona normalmente depois da corrupta.
        playtime.beginSession("celeste_a1b2c3d4", startedAtMs = 0L)
        assertEquals(60_000L, playtime.endSession(endedAtMs = 60_000L)?.entry?.totalMs)
    }

    @Test
    fun `endSession ignores session started after the cutoff`() {
        // O AppResumed dispara o fechamento em IO; se o usuário lançar outro
        // jogo antes dele rodar, a sessão nova não pode ser consumida.
        val playtime = store()
        playtime.beginSession("celeste_a1b2c3d4", startedAtMs = 1_000L)

        assertNull(playtime.endSession(endedAtMs = 2_000L, startedBeforeMs = 500L))

        // A sessão sobreviveu intacta e fecha normalmente depois.
        val finished = playtime.endSession(endedAtMs = 1_000L + 60_000L)
        assertEquals("celeste_a1b2c3d4", finished?.gameId)
        assertEquals(60_000L, finished?.entry?.totalMs)
    }

    @Test
    fun `steam playtime alone makes the entry visible`() {
        val playtime = store()
        playtime.updateSteamPlaytime("Celeste", steamTotalMs = 600 * 60_000L, steamLastPlayedAtMs = 5_000L)

        val entry = playtime.entryFor("Celeste")
        assertEquals(600 * 60_000L, entry?.steamTotalMs)
        assertEquals(600 * 60_000L, entry?.displayedTotalMs)
        assertEquals(5_000L, entry?.displayedLastPlayedAtMs)
    }

    @Test
    fun `steam playtime never decreases`() {
        val playtime = store()
        playtime.updateSteamPlaytime("Celeste", steamTotalMs = 600 * 60_000L, steamLastPlayedAtMs = 5_000L)
        playtime.updateSteamPlaytime("Celeste", steamTotalMs = 10 * 60_000L, steamLastPlayedAtMs = 1_000L)

        val entry = playtime.entryFor("Celeste")
        assertEquals(600 * 60_000L, entry?.steamTotalMs)
        assertEquals(5_000L, entry?.steamLastPlayedAtMs)
    }

    @Test
    fun `displayed playtime is the larger of local and steam`() {
        val playtime = store()
        playtime.beginSession("Celeste", startedAtMs = 0L)
        playtime.endSession(endedAtMs = 120 * 60_000L)
        playtime.updateSteamPlaytime("Celeste", steamTotalMs = 600 * 60_000L, steamLastPlayedAtMs = 1_000L)

        var entry = playtime.entryFor("Celeste")
        assertEquals(600 * 60_000L, entry?.displayedTotalMs)
        assertEquals(120 * 60_000L, entry?.displayedLastPlayedAtMs)

        // Sessão local nova preserva o total da Steam já sincronizado.
        playtime.beginSession("Celeste", startedAtMs = 200 * 60_000L)
        playtime.endSession(endedAtMs = 800 * 60_000L)

        entry = playtime.entryFor("Celeste")
        assertEquals(600 * 60_000L, entry?.steamTotalMs)
        assertEquals(720 * 60_000L, entry?.displayedTotalMs)
    }
}
