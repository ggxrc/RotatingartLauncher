package com.app.ralaunch.feature.game

import com.app.ralaunch.feature.game.ui.sdl2.EverestLoadingStatus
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
    fun `garbage and partial writes parse to null`() {
        assertNull(EverestLoadingStatus.parse(""))
        assertNull(EverestLoadingStatus.parse("not json"))
        assertNull(EverestLoadingStatus.parse("""{"cur"""))
    }
}
