package com.app.ralaunch.feature.steam.data

import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.feature.steam.model.SteamGame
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
 * Baixa um [SteamGame] (depot da plataforma do jogo, branch público) para [targetDir] com o DepotDownloader do JavaSteam.
 * O resultado é um diretório, instalado direto pelo plugin do jogo (CelesteInstallPlugin / TerrariaInstallPlugin).
 */
class SteamGameDownloader(private val session: SteamSession) {

    private val _state = MutableStateFlow<SteamDownloadState>(SteamDownloadState.Idle)
    val state: StateFlow<SteamDownloadState> = _state.asStateFlow()

    @Volatile private var downloader: DepotDownloader? = null

    fun cancel() {
        runCatching { downloader?.close() }
        _state.value = SteamDownloadState.Idle
    }

    suspend fun download(game: SteamGame, targetDir: File, branch: String = "public") = withContext(Dispatchers.IO) {
        val client = session.client
        if (client == null || !session.isLoggedIn) {
            _state.value = SteamDownloadState.Failed("Not logged in to Steam")
            return@withContext
        }
        // A conta precisa ter o jogo; sem licenças o DepotDownloader falha com erro pouco claro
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
            // Os defaults (8 downloads, 1 escritor de arquivo) deixam o download lento: o destino é
            // armazenamento compartilhado (FUSE), onde a escrita serial vira o gargalo.
            val cores = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
            DepotDownloader(
                client, session.licenses, false, false,
                MAX_DOWNLOADS, cores, MAX_FILE_WRITES
            ).use { dd ->
                downloader = dd
                dd.addListener(listener)
                dd.add(
                    AppItem(
                        appId = game.appId,
                        installToGameNameDirectory = false,
                        installDirectory = targetDir.absolutePath,
                        branch = branch,
                        os = game.depotOs,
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
                val ok = File(targetDir, game.launchFile).isFile
                _state.value = if (ok) SteamDownloadState.Done(targetDir.absolutePath)
                else SteamDownloadState.Failed("${game.launchFile} not found after download (does this account own ${game.displayName}?)")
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
        const val MAX_DOWNLOADS = 24
        const val MAX_FILE_WRITES = 4
    }
}
