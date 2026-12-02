package com.app.ralaunch.feature.steam.data

import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.feature.steam.model.SteamCeleste
import com.app.ralaunch.feature.steam.model.SteamDownloadState
import `in`.dragonbra.javasteam.depotdownloader.DepotDownloader
import `in`.dragonbra.javasteam.depotdownloader.IDownloadListener
import `in`.dragonbra.javasteam.depotdownloader.data.AppItem
import `in`.dragonbra.javasteam.depotdownloader.data.DownloadItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 通过 JavaSteam DepotDownloader 下载 Celeste（Windows 构建，公开分支）到 [targetDir]。
 * 下载结果是一个目录，由 CelesteInstallPlugin 直接安装（不再打包成 zip）。
 */
class SteamGameDownloader(private val session: SteamSession) {

    private val _state = MutableStateFlow<SteamDownloadState>(SteamDownloadState.Idle)
    val state: StateFlow<SteamDownloadState> = _state.asStateFlow()

    @Volatile private var downloader: DepotDownloader? = null

    fun cancel() {
        runCatching { downloader?.close() }
        _state.value = SteamDownloadState.Idle
    }

    suspend fun downloadCeleste(targetDir: File, branch: String = "public") = withContext(Dispatchers.IO) {
        val client = session.client
        if (client == null || !session.isLoggedIn) {
            _state.value = SteamDownloadState.Failed("Not logged in to Steam")
            return@withContext
        }
        // 账号必须拥有 Celeste，否则 DepotDownloader 会失败且报错不直观
        if (session.licenses.isEmpty()) {
            _state.value = SteamDownloadState.Failed("No licenses loaded yet, try again")
            return@withContext
        }

        targetDir.mkdirs()
        _state.value = SteamDownloadState.Running("Preparing", 0f)

        val listener = object : IDownloadListener {
            override fun onStatusUpdate(message: String) {
                val cur = _state.value as? SteamDownloadState.Running
                _state.value = SteamDownloadState.Running(message, cur?.percent ?: 0f)
            }

            override fun onChunkCompleted(depotId: Int, depotPercentComplete: Float, compressedBytes: Long, uncompressedBytes: Long) {
                val cur = _state.value as? SteamDownloadState.Running
                _state.value = SteamDownloadState.Running(cur?.status ?: "", depotPercentComplete.coerceIn(0f, 1f))
            }

            override fun onDownloadFailed(item: DownloadItem, error: Throwable) {
                AppLog.e(TAG, "Depot 下载失败 / Depot download failed", error)
                _state.value = SteamDownloadState.Failed(error.message ?: error.javaClass.simpleName)
            }
        }

        try {
            DepotDownloader(client, session.licenses, false, false, 8).use { dd ->
                downloader = dd
                dd.addListener(listener)
                dd.add(
                    AppItem(
                        appId = SteamCeleste.APP_ID,
                        installToGameNameDirectory = false,
                        installDirectory = targetDir.absolutePath,
                        branch = branch,
                        os = "windows",
                        osArch = "64",
                        language = "english",
                        verify = true
                    )
                )
                dd.finishAdding()
                dd.awaitCompletion()
                dd.removeListener(listener)
            }
            if (_state.value !is SteamDownloadState.Failed) {
                // DepotDownloader 的缓存目录不属于游戏文件
                File(targetDir, DepotDownloader.CONFIG_DIR).deleteRecursively()
                val ok = File(targetDir, "Celeste.exe").isFile
                _state.value = if (ok) SteamDownloadState.Done(targetDir.absolutePath)
                else SteamDownloadState.Failed("Celeste.exe not found after download (does this account own Celeste?)")
            }
        } catch (e: Exception) {
            AppLog.e(TAG, "Steam 下载异常 / Steam download error", e)
            if (_state.value !is SteamDownloadState.Failed) {
                _state.value = SteamDownloadState.Failed(e.message ?: e.javaClass.simpleName)
            }
        } finally {
            downloader = null
        }
    }

    private companion object {
        const val TAG = "SteamGameDownloader"
    }
}
