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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
    @Volatile private var runFailure: String? = null

    /** Serializa download e update: o DepotDownloader não pode rodar duas vezes. */
    private val downloadMutex = Mutex()

    fun cancel() {
        if (runFailure == null) runFailure = CANCELLED_MESSAGE
        runCatching { downloader?.close() }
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

            val failure = runDepotDownload(client, game, targetDir, branch) { status, percent ->
                _state.value = SteamDownloadState.Running(status, percent)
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
            val failure = runDepotDownload(client, game, installDir, branch, onProgress)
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
     * (o `close()` libera o `awaitCompletion`) e o run falha com mensagem
     * clara em vez de ficar em 0% para sempre.
     */
    private suspend fun runDepotDownload(
        client: `in`.dragonbra.javasteam.steam.steamclient.SteamClient,
        game: SteamGame,
        targetDir: File,
        branch: String,
        onProgress: (String, Float) -> Unit = { _, _ -> }
    ): String? {
        runFailure = null
        val lastActivity = AtomicLong(System.currentTimeMillis())
        // O listener roda nas threads do DepotDownloader, não na do run:
        // status/percentual precisam ser atômicos como lastActivity.
        val lastStatus = AtomicReference("")
        val lastPercent = AtomicReference(0f)
        val markActivity = { lastActivity.set(System.currentTimeMillis()) }

        val listener = object : IDownloadListener {
            override fun onStatusUpdate(message: String) {
                markActivity()
                lastStatus.set(message)
                onProgress(message, lastPercent.get())
            }

            override fun onChunkCompleted(depotId: Int, depotPercentComplete: Float, compressedBytes: Long, uncompressedBytes: Long) {
                markActivity()
                lastPercent.set(depotPercentComplete.coerceIn(0f, 1f))
                onProgress(lastStatus.get(), lastPercent.get())
            }

            override fun onDownloadFailed(item: DownloadItem, error: Throwable) {
                markActivity()
                AppLog.e(TAG, "Depot 下载失败 / Depot download failed", error)
                if (runFailure == null) runFailure = error.message ?: error.javaClass.simpleName
            }
        }

        return coroutineScope {
            var dd: DepotDownloader? = null
            var stalled = false
            val watchdog = launch {
                while (isActive) {
                    delay(SteamDownloadWatchdog.CHECK_INTERVAL_MS)
                    if (SteamDownloadWatchdog.isStalled(lastActivity.get(), System.currentTimeMillis())) {
                        stalled = true
                        if (runFailure == null) runFailure = STALL_MESSAGE
                        AppLog.w(TAG, "Steam download ${game.displayName} stalled with no progress for ${SteamDownloadWatchdog.STALL_TIMEOUT_MS / 1000}s; closing downloader")
                        runCatching { dd?.close() }
                        break
                    }
                }
            }
            try {
                // Paralelismo limitado pelo heap: com 24 downloads + 8 descompressões o
                // download do Terraria estourou o heap de 512MB do aparelho (OOM no
                // VZipUtil, chunks baixados esperando descompressão/escrita no FUSE).
                // Ver SteamDownloadParallelism.
                val parallelism = SteamDownloadParallelism.forDevice(
                    cores = Runtime.getRuntime().availableProcessors(),
                    maxHeapBytes = Runtime.getRuntime().maxMemory()
                )
                AppLog.i(TAG, "Steam download parallelism: $parallelism")
                if (parallelism.maxDecompress == 1) {
                    installSharedVZipWindowBuffer()
                }
                DepotDownloader(
                    client, session.licenses, false, false,
                    parallelism.maxDownloads, parallelism.maxDecompress, parallelism.maxFileWrites
                ).use { d ->
                    dd = d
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
                            verify = true
                        )
                    )
                    d.finishAdding()
                    d.awaitCompletion()
                    d.removeListener(listener)
                }
            } catch (e: CancellationException) {
                // Se o watchdog ou o cancelamento do usuário fechou o
                // downloader, o run termina como falha visível (runFailure
                // já está setado). Só propaga cancelamento externo — e, nesse
                // caso, o estado fica como estava, pois a tela está sumindo.
                if (runFailure == null) throw e
                AppLog.w(TAG, "Steam download ${game.displayName} ended by watchdog/cancel: $runFailure")
            } catch (e: OutOfMemoryError) {
                // OOM não pode matar o processo em silêncio: fecha o downloader
                // (o use{} acima) e devolve falha visível, retomável depois.
                AppLog.e(TAG, "Steam download out of memory", e)
                if (runFailure == null) runFailure = OOM_MESSAGE
            } catch (e: Exception) {
                AppLog.e(TAG, "Steam 下载异常 / Steam download error", e)
                if (runFailure == null) runFailure = e.message ?: e.javaClass.simpleName
            } finally {
                watchdog.cancel()
                dd = null
            }
            if (stalled && runFailure == null) runFailure = STALL_MESSAGE
            runFailure
        }
    }

    private companion object {
        const val TAG = "SteamGameDownloader"
        const val CANCELLED_MESSAGE = "Download cancelado"
        const val OOM_MESSAGE =
            "Download ran out of memory. Close other apps and try again; progress already downloaded is kept."
        const val STALL_MESSAGE =
            "Download stalled with no progress for 2 minutes. Check your connection and try again."

        @Volatile private var vzipPoolPatched = false
        private val sharedVZipWindowBuffer by lazy { ByteArray(1 shl 23) } // 8MB único quando maxDecompress == 1

        /**
         * JavaSteam `VZipUtil.windowBufferPool` é um `ThreadLocal<ByteArray(8MB)>`.
         * Como `DepotDownloader` roda `files.chunked(50)` em `Dispatchers.IO` e
         * `processFileDecompress` em `Dispatchers.Default` (que compartilham o mesmo
         * `CoroutineScheduler` de até 64 threads), cada worker que descomprime um
         * chunk acaba fixando 8MB permanentes no `ThreadLocal` (~450MB+ no Terraria).
         * Quando `maxDecompress == 1` e `downloadMutex` serializa os downloads,
         * apenas 1 thread usa o buffer por vez — um único buffer compartilhado de
         * 8MB evita o OOM em heaps de 512MB.
         */
        fun installSharedVZipWindowBuffer() {
            if (vzipPoolPatched) return
            runCatching {
                val field = `in`.dragonbra.javasteam.util.VZipUtil::class.java
                    .getDeclaredField("windowBufferPool")
                field.isAccessible = true
                field.set(null, object : ThreadLocal<ByteArray>() {
                    override fun get(): ByteArray = sharedVZipWindowBuffer
                    override fun initialValue(): ByteArray = sharedVZipWindowBuffer
                })
                vzipPoolPatched = true
                AppLog.i(TAG, "Installed shared 8MB VZipUtil windowBufferPool for low-heap download")
            }.onFailure { error ->
                AppLog.w(TAG, "Failed to install shared VZipUtil windowBufferPool: ${error.message}")
            }
        }
    }
}

/**
 * Paralelismo do pipeline de chunks do DepotDownloader (download →
 * descompressão → escrita): defaults da biblioteca JavaSteam,
 * 8 downloads / 8 descompressões / 1 escrita.
 *
 * Histórico (2026-12-13/14): o RAL configurava 24/8/4 e o download do
 * Terraria estourou o heap de 512MB; reduzir para 4/4/2, 2/2/1 e até
 * 1/1/1 morreu igual, sempre com ~30M baixados. A causa era o logger:
 * todo log do JavaSteam ia ao logcat e o LogcatReader relia o logcat do
 * próprio app, enchendo o heap de log (corrigido em 01c7aed2). Com o
 * logger corrigido, volta-se ao padrão da biblioteca — nem o exagero
 * 24/8/4 do RAL, nem o serializado lento. Descompressão limitada aos
 * núcleos disponíveis.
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
                // Em heaps <= 512MB, flatMapMerge(1) vira flattenConcat() e elimina
                // o buffer de 64 FileWriteItems entre descompressão e escrita FUSE;
                // 4 downloads reduz pela metade os buffers simultâneos do OkHttp.
                SteamDownloadParallelism(4, 1, 1)
            } else {
                SteamDownloadParallelism(8, cores.coerceIn(2, 8), 1)
            }
    }
}
