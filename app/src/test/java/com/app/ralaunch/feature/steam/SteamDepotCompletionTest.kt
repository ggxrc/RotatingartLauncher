package com.app.ralaunch.feature.steam

import `in`.dragonbra.javasteam.depotdownloader.DepotDownloader
import `in`.dragonbra.javasteam.depotdownloader.IDownloadListener
import `in`.dragonbra.javasteam.depotdownloader.data.AppItem
import `in`.dragonbra.javasteam.depotdownloader.data.DownloadItem
import `in`.dragonbra.javasteam.steam.steamclient.SteamClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

class SteamDepotCompletionTest {
    @Test
    fun `closing an empty queue completes the future`() {
        DepotDownloader(SteamClient(), emptyList()).use { downloader ->
            downloader.finishAdding()
            downloader.getCompletion().get(5, TimeUnit.SECONDS)
            assertTrue(downloader.getCompletion().isDone)
        }
    }

    @Test
    fun `processing failure reaches the caller without waiting for the watchdog`() {
        DepotDownloader(SteamClient(), emptyList()).use { downloader ->
            downloader.addListener(object : IDownloadListener {
                override fun onDownloadStarted(item: DownloadItem) {
                    throw IllegalStateException("Synthetic processing failure")
                }
            })
            downloader.add(AppItem(appId = 105600))
            downloader.finishAdding()
            try {
                downloader.getCompletion().get(5, TimeUnit.SECONDS)
                fail("Expected exceptional completion")
            } catch (error: ExecutionException) {
                assertEquals("Synthetic processing failure", error.cause?.message)
            }
        }
    }

    @Test
    fun `cancel releases the waiting caller`() {
        DepotDownloader(SteamClient(), emptyList()).use { downloader ->
            downloader.cancelDownload()
            assertTrue(downloader.getCompletion().isCompletedExceptionally)
        }
    }
}
