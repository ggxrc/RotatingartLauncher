package com.app.ralaunch.feature.steam

import com.app.ralaunch.feature.steam.data.download.requireCompleteDepot
import org.junit.Test
import java.io.IOException

class SteamDepotCompletionTest {
    @Test
    fun `all files and bytes allow completion`() {
        requireCompleteDepot(105602, 100, 100, 1000L, 1000L)
    }

    @Test(expected = IOException::class)
    fun `missing bytes prevent completion even if every file exists`() {
        requireCompleteDepot(105602, 100, 100, 100L, 1000L)
    }

    @Test(expected = IOException::class)
    fun `missing files prevent completion even if all bytes were written`() {
        requireCompleteDepot(105602, 99, 100, 1000L, 1000L)
    }
}
