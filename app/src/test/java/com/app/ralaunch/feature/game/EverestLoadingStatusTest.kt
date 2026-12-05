package com.app.ralaunch.feature.game

import com.app.ralaunch.feature.game.ui.sdl2.EverestLoadingStatus
import com.app.ralaunch.feature.game.ui.sdl2.EverestOverlayPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EverestLoadingStatusTest {

    @Test
    fun `parses exact progress written by the patch`() {
        val status = EverestLoadingStatus.parse(
            """{"current":37,"total":120,"mod":"CommunalHelper","done":false}"""
        )
        assertEquals(37, status?.current)
        assertEquals(120, status?.total)
        assertEquals("CommunalHelper", status?.mod)
        assertFalse(status!!.done)
        assertFalse(status.isComplete)
        assertEquals(37f / 120f, status.fraction!!, 0.0001f)
    }

    @Test
    fun `complete when done or current reaches total`() {
        assertTrue(
            EverestLoadingStatus.parse("""{"current":3,"total":3,"mod":"A","done":false}""")!!
                .isComplete
        )
        assertTrue(
            EverestLoadingStatus.parse("""{"current":0,"total":0,"mod":"","done":true}""")!!
                .isComplete
        )
    }

    @Test
    fun `unknown total has no fraction`() {
        val status = EverestLoadingStatus.parse(
            """{"current":5,"total":0,"mod":"A","done":false}"""
        )
        assertNull(status?.fraction)
        assertFalse(status!!.isComplete)
    }

    @Test
    fun `log completion markers are detected case-insensitively`() {
        assertTrue(EverestLoadingStatus.logIndicatesLoaded("[Info] Mods loaded in 42s"))
        assertTrue(EverestLoadingStatus.logIndicatesLoaded("Finished loading"))
        assertFalse(EverestLoadingStatus.logIndicatesLoaded("Loading mod CommunalHelper"))
        assertFalse(EverestLoadingStatus.logIndicatesLoaded(""))
    }

    @Test
    fun `overlay dismisses on done signal and on log evidence`() {
        val loading = EverestLoadingStatus(10, 200, "A", done = false)
        assertTrue(
            EverestOverlayPolicy.shouldDismiss(
                loading.copy(done = true), false, 0, 0, 1_000
            )
        )
        assertTrue(EverestOverlayPolicy.shouldDismiss(loading, true, 0, 0, 1_000))
        assertFalse(EverestOverlayPolicy.shouldDismiss(loading, false, 0, 0, 1_000))
    }

    @Test
    fun `unreached total does not trap the overlay after a short stall`() {
        // Total counts mods that never load: current stalls below total
        // once the game is actually open.
        val stalled = EverestLoadingStatus(80, 200, "A", done = false)
        assertFalse(
            EverestOverlayPolicy.shouldDismiss(stalled, false, 0, 100_000, 129_000)
        )
        assertTrue(
            EverestOverlayPolicy.shouldDismiss(stalled, false, 0, 100_000, 131_000)
        )
    }

    @Test
    fun `no progress at all dismisses after the bounded wait`() {
        assertFalse(EverestOverlayPolicy.shouldDismiss(null, false, 0, 0, 59_000))
        assertTrue(EverestOverlayPolicy.shouldDismiss(null, false, 0, 0, 61_000))
        val zero = EverestLoadingStatus(0, 0, "", done = false)
        assertTrue(EverestOverlayPolicy.shouldDismiss(zero, false, 0, 0, 61_000))
    }

    @Test
    fun `absolute cap dismisses even while progress keeps changing`() {
        val loading = EverestLoadingStatus(10, 200, "A", done = false)
        assertTrue(
            EverestOverlayPolicy.shouldDismiss(
                loading, false, 0, EverestOverlayPolicy.MAX_MS, EverestOverlayPolicy.MAX_MS + 1
            )
        )
    }

    @Test
    fun `garbage and partial writes parse to null`() {
        assertNull(EverestLoadingStatus.parse(""))
        assertNull(EverestLoadingStatus.parse("not json"))
        assertNull(EverestLoadingStatus.parse("""{"cur"""))
    }
}
