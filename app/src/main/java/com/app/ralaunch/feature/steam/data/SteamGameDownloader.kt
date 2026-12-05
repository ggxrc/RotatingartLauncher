package com.app.ralaunch.feature.steam.data

import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.feature.steam.model.SteamGame
import com.app.ralaunch.feature.steam.model.SteamDownloadState
import com.app.ralaunch.feature.steam.model.SteamUpdateResult
import `in`.dragonbra.javasteam.depotdownloader.DepotDownloader
import `in`.dragonbra.javasteam.depotdownloader.IDownloadListener
import `in`.dragonbra.javasteam.depotdownloader.data.AppItem
import `in`.dragonbra.javasteam.depotdownloader.data.DownloadItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Baixa um [SteamGame] (depot da plataforma do jogo, branch público) com o DepotDownloader do JavaSteam.
 * O resultado é um diretório, instalado direto pelo plugin do jogo (CelesteInstallPlugin / TerrariaInstallPlugin).
 *
 * O `.DepotDownloader` (manifests em cache + `depot.config` com os manifest IDs
 * instalados) é mantido de propósito: a importação o copia junto para o
 * diretório do jogo instalado, e é ele que permite a atualização incremental
 * pré-lançamento ([updateInPlace]) sem baixar o jogo inteiro de novo.
 */
class SteamGameDownloader(private val session: SteamSession) {

    private val _state = MutableStateFlow<SteamDownloadState>(SteamDownloadState.Idle)
    val state: StateFlow<SteamDownloadState> = _state.asStateFlow()

    @Volatile private var downloader: DepotDownloader? = null

    /** Serializa download e update: o DepotDownloader não pode rodar duas vezes. */
    private val downloadMutex = Mutex()

    fun cancel() {
        runCatching { downloader?.close() }
        _state.value = SteamDownloadState.Idle
    }

    suspend fun download(game: SteamGame, targetDir: File, branch: String = "public") = withContext(Dispatchers.IO) {
        downloadMutex.withLock {
            val client = session.client
            if (client == null || !session.isLoggedIn) {
                _state.value = SteamDownloadState.Failed("Not logged in to Steam")
                return@withLock
            }
            // A conta precisa ter o jogo; sem licenças o DepotDownloader falha com erro pouco claro
            if (session.licenses.isEmpty()) {
                _state.value = SteamDownloadState.Failed("No licenses loaded yet, try again")
                return@withLock
            }

            targetDir.mkdirs()
            _state.value = SteamDownloadState.Running("Preparing", 0f)

            runDepotDownload(client, game, targetDir, branch)
            if (_state.value !is SteamDownloadState.Failed) {
                val ok = File(targetDir, game.launchFile).isFile
                _state.value = if (ok) SteamDownloadState.Done(targetDir.absolutePath)
                else SteamDownloadState.Failed("${game.launchFile} not found after download (does this account own ${game.displayName}?)")
            }
        }
    }

    /**
     * Atualização incremental no diretório já instalado, como a Steam oficial
     * antes de abrir o jogo: reexecuta o DepotDownloader no mesmo diretório e
     * baixa só os chunks alterados (o manifest em cache decide o que mudou).
     *
     * Só roda quando o diretório tem registro de manifests da Steam
     * ([SteamManifestIds.hasSteamManifestRecord]): uma cópia importada/GOG
     * nunca é sobrescrita pelo depot da Steam. Arquivos que nunca estiveram
     * em um manifest (Everest, mods) não são tocados pelo downloader.
     *
     * @param onProgress status e progresso (0..1) para a UI de lançamento.
     */
    suspend fun updateInPlace(
        game: SteamGame,
        installDir: File,
        branch: String = "public",
        onProgress: (String, Float) -> Unit = { _, _ -> }
    ): SteamUpdateResult = withContext(Dispatchers.IO) {
        downloadMutex.withLock {
            if (!installDir.isDirectory || !File(installDir, game.launchFile).isFile) {
                return@withLock SteamUpdateResult.Skipped("game not installed at ${installDir.absolutePath}")
            }
            if (!SteamManifestIds.hasSteamManifestRecord(installDir)) {
                return@withLock SteamUpdateResult.Skipped("no Steam manifest record in ${installDir.absolutePath}")
            }
            val client = session.client
            if (client == null || !session.isLoggedIn) {
                return@withLock SteamUpdateResult.Failed("Not logged in to Steam")
            }
            if (session.licenses.isEmpty()) {
                return@withLock SteamUpdateResult.Failed("No licenses loaded yet, try again")
            }

            val before = SteamManifestIds.readInstalledManifestIds(installDir)
            val exeBefore = SteamManifestIds.fileSignature(File(installDir, game.launchFile))
            _state.value = SteamDownloadState.Running("Checking for updates", 0f)
            onProgress("Checking for updates", 0f)
            runDepotDownload(client, game, installDir, branch, onProgress)
            if (_state.value is SteamDownloadState.Failed) {
                val message = (_state.value as SteamDownloadState.Failed).message
                return@withLock SteamUpdateResult.Failed(message)
            }
            _state.value = SteamDownloadState.Idle
            val after = SteamManifestIds.readInstalledManifestIds(installDir)
            if (SteamManifestIds.manifestsChanged(before, after)) {
                val exeAfter = SteamManifestIds.fileSignature(File(installDir, game.launchFile))
                SteamUpdateResult.Updated(
                    exeChanged = SteamManifestIds.signaturesChanged(exeBefore, exeAfter)
                )
            } else SteamUpdateResult.UpToDate
        }
    }

    /**
     * Execução única do DepotDownloader em [targetDir]. Não apaga o
     * `.DepotDownloader`: ele guarda os manifests e o `depot.config`.
     * Atualiza [_state] e repassa o progresso para [onProgress].
     */
    private suspend fun runDepotDownload(
        client: `in`.dragonbra.javasteam.steam.steamclient.SteamClient,
        game: SteamGame,
        targetDir: File,
        branch: String,
        onProgress: (String, Float) -> Unit = { _, _ -> }
    ) {
        val listener = object : IDownloadListener {
            override fun onStatusUpdate(message: String) {
                val cur = _state.value as? SteamDownloadState.Running
                val percent = cur?.percent ?: 0f
                _state.value = SteamDownloadState.Running(message, percent)
                onProgress(message, percent)
            }

            override fun onChunkCompleted(depotId: Int, depotPercentComplete: Float, compressedBytes: Long, uncompressedBytes: Long) {
                val cur = _state.value as? SteamDownloadState.Running
                val percent = depotPercentComplete.coerceIn(0f, 1f)
                _state.value = SteamDownloadState.Running(cur?.status ?: "", percent)
                onProgress(cur?.status ?: "", percent)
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
