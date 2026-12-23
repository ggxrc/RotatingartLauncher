package com.app.ralaunch.feature.steam.data

import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.feature.steam.model.SteamGame
import com.app.ralaunch.feature.steam.model.SteamDownloadState
import com.app.ralaunch.feature.steam.model.SteamUpdateResult
import `in`.dragonbra.javasteam.depotdownloader.DepotDownloader
import `in`.dragonbra.javasteam.depotdownloader.IDownloadListener
import `in`.dragonbra.javasteam.depotdownloader.data.AppItem
import `in`.dragonbra.javasteam.depotdownloader.data.DownloadItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Baixa um [SteamGame] (depot da plataforma do jogo, branch público) com o DepotDownloader do JavaSteam.
 * O resultado é um diretório, instalado direto pelo plugin do jogo (CelesteInstallPlugin / TerrariaInstallPlugin).
 *
 * O `.DepotDownloader` (manifests em cache + `depot.config` com os manifest IDs
 * instalados) é mantido de propósito: a importação o copia junto para o
 * diretório do jogo instalado, e é ele que permite a atualização incremental
 * pré-lançamento ([updateInPlace]) sem baixar o jogo inteiro de novo.
 *
 * Contrato de estado (o bug do download 0% que some):
 * - Todo run termina num estado terminal visível (`Done` ou `Failed`) e com
 *   log; nunca some em silêncio. `runDepotDownload` devolve o erro em vez
 *   de falar via `_state`, e `updateInPlace` não toca no estado da UI de
 *   Downloads — só no `onProgress` do lançamento.
 * - Sem nenhum callback do DepotDownloader por [SteamDownloadWatchdog.STALL_TIMEOUT_MS],
 *   o watchdog fecha o downloader e o run falha com mensagem clara.
 */
class SteamGameDownloader(private val session: SteamSession) {

    private val _state = MutableStateFlow<SteamDownloadState>(SteamDownloadState.Idle)
    val state: StateFlow<SteamDownloadState> = _state.asStateFlow()

    @Volatile private var downloader: DepotDownloader? = null

    /**
     * Primeiro erro do run em andamento (listener, exceção ou watchdog).
     * `cancel()` escreve aqui de fora; o run lê no fim. É zerado no início
     * de cada run, com o mutex segurado.
     */
    private val runFailure = AtomicReference<String?>(null)

    /** Serializa download e update: o DepotDownloader não pode rodar duas vezes. */
    private val downloadMutex = Mutex()

    fun cancel() {
        runFailure.compareAndSet(null, CANCELLED_MESSAGE)
        runCatching { downloader?.cancelDownload() }
        if (_state.value is SteamDownloadState.Running) {
            _state.value = SteamDownloadState.Failed(CANCELLED_MESSAGE)
        } else if (_state.value !is SteamDownloadState.Failed) {
            _state.value = SteamDownloadState.Idle
        }
        AppLog.i(TAG, "Steam download cancelled")
    }

    /**
     * Marca falha quando um run terminou sem estado terminal (ex.: o estado
     * foi zerado por fora). Usado pelo ViewModel para o download nunca
     * morrer em silêncio.
     */
    fun failIfIdle(message: String) {
        if (_state.value is SteamDownloadState.Idle) {
            _state.value = SteamDownloadState.Failed(message)
            AppLog.w(TAG, "Steam download marked failed (was Idle): $message")
        }
    }

    suspend fun download(game: SteamGame, targetDir: File, branch: String = "public") = withContext(Dispatchers.IO) {
        downloadMutex.withLock {
            val client = session.client
            if (client == null || !session.isLoggedIn) {
                _state.value = SteamDownloadState.Failed("Not logged in to Steam")
                AppLog.w(TAG, "Steam download ${game.displayName} refused: not logged in")
                return@withLock
            }
            // A conta precisa ter o jogo; sem licenças o DepotDownloader falha com erro pouco claro
            if (session.licenses.isEmpty()) {
                _state.value = SteamDownloadState.Failed("No licenses loaded yet, try again")
                AppLog.w(TAG, "Steam download ${game.displayName} refused: no licenses loaded yet")
                return@withLock
            }

            targetDir.mkdirs()
            _state.value = SteamDownloadState.Running("Preparing", 0f)

            val failure = runDepotDownload(client, game, targetDir, branch, verify = true) { status, percent ->
                if (runFailure.get() == null) _state.value = SteamDownloadState.Running(status, percent)
            }
            if (failure != null) {
                _state.value = SteamDownloadState.Failed(failure)
                AppLog.e(TAG, "Steam download ${game.displayName} failed: $failure")
                return@withLock
            }
            val ok = File(targetDir, game.launchFile).isFile
            _state.value = if (ok) SteamDownloadState.Done(targetDir.absolutePath)
            else SteamDownloadState.Failed("${game.launchFile} not found after download (does this account own ${game.displayName}?)")
            AppLog.i(TAG, "Steam download ${game.displayName} terminal: ${_state.value} dir=${targetDir.absolutePath}")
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
     * Não toca em [_state]: o progresso do update vai só para [onProgress]
     * (diálogo de lançamento); a UI de Downloads não é afetada.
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
            onProgress("Checking for updates", 0f)
            val failure = runDepotDownload(client, game, installDir, branch, verify = false, onProgress = onProgress)
            if (failure != null) {
                AppLog.w(TAG, "Steam update ${game.displayName} failed: $failure")
                return@withLock SteamUpdateResult.Failed(failure)
            }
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
     *
     * Devolve null no sucesso ou a mensagem do primeiro erro. O progresso
     * vai só para [onProgress]; este método nunca escreve em [_state].
     *
     * Watchdog: sem nenhum callback do listener por
     * [SteamDownloadWatchdog.STALL_TIMEOUT_MS], o downloader é fechado
     * (o `close()` libera a espera de conclusão) e o run falha com mensagem
     * clara em vez de ficar em 0% para sempre.
     */
    private suspend fun runDepotDownload(
        client: `in`.dragonbra.javasteam.steam.steamclient.SteamClient,
        game: SteamGame,
        targetDir: File,
        branch: String,
        verify: Boolean,
        onProgress: (String, Float) -> Unit = { _, _ -> }
    ): String? {
        runFailure.set(null)
        val lastActivity = AtomicLong(android.os.SystemClock.elapsedRealtime())
        // O listener roda nas threads do DepotDownloader, não na do run:
        // status/percentual precisam ser atômicos como lastActivity.
        val lastStatus = AtomicReference("")
        val lastPercent = AtomicReference(0f)
        val lastProgressEmit = AtomicLong(0L)
        val markActivity = { lastActivity.set(android.os.SystemClock.elapsedRealtime()) }
        val emitProgress = { force: Boolean, status: String, percent: Float ->
            val now = android.os.SystemClock.elapsedRealtime()
            val prev = lastProgressEmit.get()
            if (force || now - prev >= PROGRESS_EMIT_INTERVAL_MS) {
                if (force || lastProgressEmit.compareAndSet(prev, now)) {
                    onProgress(status, percent)
                }
            }
        }

        val listener = object : IDownloadListener {
            override fun onStatusUpdate(message: String) {
                markActivity()
                lastStatus.set(message)
                emitProgress(false, message, lastPercent.get())
            }

            override fun onChunkCompleted(depotId: Int, depotPercentComplete: Float, compressedBytes: Long, uncompressedBytes: Long) {
                markActivity()
                val pct = depotPercentComplete.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: lastPercent.get()
                lastPercent.set(pct)
                emitProgress(false, lastStatus.get(), pct)
            }

            override fun onFileCompleted(depotId: Int, fileName: String, depotPercentComplete: Float) {
                markActivity()
                val status = "Ready: ${File(fileName).name}"
                lastStatus.set(status)
                val pct = depotPercentComplete.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: lastPercent.get()
                lastPercent.set(pct)
                emitProgress(false, status, pct)
            }

            override fun onDownloadCompleted(item: DownloadItem) {
                markActivity()
                emitProgress(true, "Download complete", 1f)
            }

            override fun onDownloadFailed(item: DownloadItem, error: Throwable) {
                markActivity()
                AppLog.e(TAG, "Depot 下载失败 / Depot download failed", error)
                runFailure.compareAndSet(null, error.message ?: error.javaClass.simpleName)
            }
        }

        return coroutineScope {
            val watchdog = launch {
                while (isActive) {
                    delay(SteamDownloadWatchdog.CHECK_INTERVAL_MS)
                    if (SteamDownloadWatchdog.isStalled(lastActivity.get(), android.os.SystemClock.elapsedRealtime())) {
                        runFailure.compareAndSet(null, STALL_MESSAGE)
                        AppLog.w(TAG, "Steam download ${game.displayName} stalled with no progress for ${SteamDownloadWatchdog.STALL_TIMEOUT_MS / 1000}s; closing downloader")
                        runCatching { downloader?.cancelDownload() }
                        break
                    }
                }
            }
            try {
                // Limita os buffers de rede e de descompressão em aparelhos com heap pequeno.
                val parallelism = SteamDownloadParallelism.forDevice(
                    cores = Runtime.getRuntime().availableProcessors(),
                    maxHeapBytes = Runtime.getRuntime().maxMemory()
                )
                AppLog.i(TAG, "Steam download parallelism: $parallelism")
                DepotDownloader(
                    client, session.licenses, false, false,
                    parallelism.maxDownloads, parallelism.maxDecompress, parallelism.maxFileWrites
                ).use { d ->
                    downloader = d
                    if (runFailure.get() != null) return@use
                    d.addListener(listener)
                    d.add(
                        AppItem(
                            appId = game.appId,
                            installToGameNameDirectory = false,
                            installDirectory = targetDir.absolutePath,
                            branch = branch,
                            os = game.depotOs,
                            osArch = "64",
                            language = "english",
                            verify = verify
                        )
                    )
                    d.finishAdding()
                    runInterruptible { d.getCompletion().get() }
                    d.removeListener(listener)
                }
            } catch (e: CancellationException) {
                // Um cancelamento da coroutine chamadora deve continuar propagando.
                // Cancelamentos internos do downloader terminam em uma falha visível.
                ensureActive()
                runFailure.compareAndSet(null, e.message ?: CANCELLED_MESSAGE)
                AppLog.w(TAG, "Steam download ${game.displayName} cancelled: ${runFailure.get()}")
            } catch (e: OutOfMemoryError) {
                // OOM não pode matar o processo em silêncio: fecha o downloader
                // (o use{} acima) e devolve falha visível, retomável depois.
                AppLog.e(TAG, "Steam download out of memory", e)
                runFailure.compareAndSet(null, OOM_MESSAGE)
            } catch (e: Exception) {
                val cause = (e as? java.util.concurrent.ExecutionException)?.cause ?: e
                AppLog.e(TAG, "Steam download error", cause)
                runFailure.compareAndSet(
                    null,
                    if (cause is OutOfMemoryError) OOM_MESSAGE
                    else cause.message ?: cause.javaClass.simpleName
                )
            } finally {
                watchdog.cancel()
                downloader = null
            }
            runFailure.get()
        }
    }

    private companion object {
        const val TAG = "SteamGameDownloader"
        const val PROGRESS_EMIT_INTERVAL_MS = 150L
        const val CANCELLED_MESSAGE = "Download cancelado"
        const val OOM_MESSAGE =
            "Download ran out of memory. Close other apps and try again; progress already downloaded is kept."
        const val STALL_MESSAGE =
            "Download stalled with no progress for 2 minutes. Check your connection and try again."
    }
}

/**
 * Limita os workers do pipeline de download conforme o heap disponível.
 * A fila de chunks e os buffers intermediários são limitados no DepotDownloader.
 * Cada worker de descompressão pode reter um buffer VZip de 8 MB até o fim do download.
 */
internal data class SteamDownloadParallelism(
    val maxDownloads: Int,
    val maxDecompress: Int,
    val maxFileWrites: Int
) {
    companion object {
        private const val LOW_HEAP_THRESHOLD_BYTES = 512L * 1024 * 1024

        fun forDevice(cores: Int, maxHeapBytes: Long): SteamDownloadParallelism =
            if (maxHeapBytes in 1..LOW_HEAP_THRESHOLD_BYTES) {
                // Bounded queues allow higher network/write concurrency while capping
                // VZipUtil ThreadLocal buffers (8 MB each) to at most 16 MB on 512 MB heaps.
                SteamDownloadParallelism(8, cores.coerceIn(1, 2), 4)
            } else {
                SteamDownloadParallelism(12, cores.coerceIn(2, 4), 4)
            }
    }
}
