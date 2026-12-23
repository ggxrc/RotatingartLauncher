package com.app.ralaunch.feature.steam.data

import android.content.Context
import android.os.SystemClock
import com.app.ralaunch.core.di.contract.ISettingsRepositoryServiceV2
import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.feature.steam.data.download.SteamDepotEngine
import com.app.ralaunch.feature.steam.model.SteamDownloadEffort
import com.app.ralaunch.feature.steam.model.SteamDownloadMetrics
import com.app.ralaunch.feature.steam.model.SteamDownloadState
import com.app.ralaunch.feature.steam.model.SteamGame
import com.app.ralaunch.feature.steam.model.SteamUpdateResult
import com.app.ralaunch.feature.steam.service.SteamDownloadForegroundService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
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
 * Coordinates Steam game downloads and pre-launch incremental updates using the
 * from-scratch [SteamDepotEngine] with live-switchable [SteamDownloadEffort] tiers.
 *
 * Keeps `.DepotDownloader/depot.config` format identical so [SteamManifestIds]
 * and existing Steam installs continue working seamlessly.
 */
class SteamGameDownloader(
    private val appContext: Context,
    private val session: SteamSession,
    private val settingsRepository: ISettingsRepositoryServiceV2
) {
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<SteamDownloadState>(SteamDownloadState.Idle)
    val state: StateFlow<SteamDownloadState> = _state.asStateFlow()

    private val _effort = MutableStateFlow(
        SteamDownloadEffort.fromKey(settingsRepository.Settings.steamDownloadEffort)
    )
    val effort: StateFlow<SteamDownloadEffort> = _effort.asStateFlow()

    @Volatile private var activeJob: Job? = null
    private val runFailure = AtomicReference<String?>(null)
    private val downloadMutex = Mutex()

    /**
     * Switches effort level immediately (live-applied to any active download)
     * and persists the selection asynchronously to `settings.json`.
     */
    fun setEffort(newEffort: SteamDownloadEffort) {
        if (_effort.value == newEffort) return
        _effort.value = newEffort
        AppLog.i(TAG, "Steam download effort changed to ${newEffort.key}")
        persistScope.launch {
            runCatching {
                settingsRepository.update { steamDownloadEffort = newEffort.key }
            }.onFailure {
                AppLog.w(TAG, "Failed to persist steamDownloadEffort: ${it.message}")
            }
        }
    }

    fun cancel() {
        runFailure.compareAndSet(null, CANCELLED_MESSAGE)
        activeJob?.cancel(CancellationException(CANCELLED_MESSAGE))
        if (_state.value is SteamDownloadState.Running) {
            _state.value = SteamDownloadState.Failed(CANCELLED_MESSAGE)
        } else if (_state.value !is SteamDownloadState.Failed) {
            _state.value = SteamDownloadState.Idle
        }
        SteamDownloadForegroundService.stop(appContext)
        AppLog.i(TAG, "Steam download cancelled")
    }

    fun failIfIdle(message: String) {
        if (_state.value is SteamDownloadState.Idle) {
            _state.value = SteamDownloadState.Failed(message)
            AppLog.w(TAG, "Steam download marked failed (was Idle): $message")
        }
    }

    fun failAfterDownload(message: String) {
        if (_state.value is SteamDownloadState.Done) {
            _state.value = SteamDownloadState.Failed(message)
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
            if (session.licenses.isEmpty()) {
                _state.value = SteamDownloadState.Failed("No licenses loaded yet, try again")
                AppLog.w(TAG, "Steam download ${game.displayName} refused: no licenses loaded yet")
                return@withLock
            }

            targetDir.mkdirs()
            _state.value = SteamDownloadState.Running(
                status = "Preparing",
                percent = 0f,
                metrics = SteamDownloadMetrics(effort = _effort.value),
                gameName = game.displayName
            )
            SteamDownloadForegroundService.start(appContext, game.displayName)

            val failure = try {
                runEngine(
                    client = client,
                    game = game,
                    targetDir = targetDir,
                    branch = branch,
                    verify = true
                ) { status, percent, metrics ->
                    if (runFailure.get() == null) {
                        _state.value = SteamDownloadState.Running(
                            status = status,
                            percent = percent,
                            metrics = metrics,
                            gameName = game.displayName
                        )
                    }
                }
            } finally {
                SteamDownloadForegroundService.stop(appContext)
            }

            if (failure != null) {
                _state.value = SteamDownloadState.Failed(failure)
                AppLog.e(TAG, "Steam download ${game.displayName} failed: $failure")
                return@withLock
            }

            val ok = File(targetDir, game.launchFile).isFile
            _state.value = if (ok) {
                SteamDownloadState.Done(targetDir.absolutePath)
            } else {
                SteamDownloadState.Failed("${game.launchFile} not found after download (does this account own ${game.displayName}?)")
            }
            AppLog.i(TAG, "Steam download ${game.displayName} terminal: ${_state.value} dir=${targetDir.absolutePath}")
        }
    }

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
            val failure = runEngine(
                client = client,
                game = game,
                targetDir = installDir,
                branch = branch,
                verify = false
            ) { status, percent, _ ->
                onProgress(status, percent)
            }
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
            } else {
                SteamUpdateResult.UpToDate
            }
        }
    }

    private suspend fun runEngine(
        client: `in`.dragonbra.javasteam.steam.steamclient.SteamClient,
        game: SteamGame,
        targetDir: File,
        branch: String,
        verify: Boolean,
        onProgress: (String, Float, SteamDownloadMetrics) -> Unit
    ): String? {
        runFailure.set(null)
        val lastActivity = AtomicLong(SystemClock.elapsedRealtime())
        val markActivity = { lastActivity.set(SystemClock.elapsedRealtime()) }

        return coroutineScope {
            val engine = SteamDepotEngine(
                steamClient = client,
                licenses = session.licenses,
                effortFlow = _effort
            )
            AppLog.i(TAG, "Starting SteamDepotEngine for ${game.displayName} (effort=${_effort.value.key}, verify=$verify)")

            val job = launch(Dispatchers.IO) {
                try {
                    engine.downloadApp(
                        appId = game.appId,
                        targetDir = targetDir,
                        branch = branch,
                        os = game.depotOs,
                        arch = "64",
                        language = "english",
                        verify = verify,
                        gameName = game.displayName,
                        onActivity = markActivity,
                        onProgress = onProgress
                    )
                } catch (e: CancellationException) {
                    runFailure.compareAndSet(null, e.message ?: CANCELLED_MESSAGE)
                    throw e
                } catch (e: OutOfMemoryError) {
                    AppLog.e(TAG, "Steam download out of memory", e)
                    runFailure.compareAndSet(null, OOM_MESSAGE)
                } catch (t: Throwable) {
                    AppLog.e(TAG, "Steam download engine error", t)
                    runFailure.compareAndSet(null, t.message ?: t.javaClass.simpleName)
                }
            }
            activeJob = job

            val watchdog = launch {
                while (isActive && job.isActive) {
                    delay(SteamDownloadWatchdog.CHECK_INTERVAL_MS)
                    if (SteamDownloadWatchdog.isStalled(lastActivity.get(), SystemClock.elapsedRealtime())) {
                        runFailure.compareAndSet(null, STALL_MESSAGE)
                        AppLog.w(TAG, "Steam download ${game.displayName} stalled for ${SteamDownloadWatchdog.STALL_TIMEOUT_MS / 1000}s; cancelling")
                        job.cancel(CancellationException(STALL_MESSAGE))
                        break
                    }
                }
            }

            try {
                job.join()
            } catch (e: CancellationException) {
                job.cancel(e)
                ensureActive()
                runFailure.compareAndSet(null, e.message ?: CANCELLED_MESSAGE)
            } finally {
                watchdog.cancel()
                activeJob = null
            }

            if (job.isCancelled && runFailure.get() == null) {
                runFailure.compareAndSet(null, CANCELLED_MESSAGE)
            }
            runFailure.get()
        }
    }

    private companion object {
        const val TAG = "SteamGameDownloader"
        const val CANCELLED_MESSAGE = "Download cancelado"
        const val OOM_MESSAGE =
            "Download ran out of memory. Lower the download effort level and try again; downloaded files are kept."
        const val STALL_MESSAGE =
            "Download stalled with no progress for 2 minutes. Check your connection and try again."
    }
}
