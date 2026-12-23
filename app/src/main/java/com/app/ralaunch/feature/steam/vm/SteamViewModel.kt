package com.app.ralaunch.feature.steam.vm

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.app.ralaunch.R
import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.core.platform.AppConstants
import com.app.ralaunch.feature.gog.domain.ModLoaderVersionFetcher
import com.app.ralaunch.feature.installer.EverestBuild
import com.app.ralaunch.feature.installer.EverestVersionRecord
import com.app.ralaunch.feature.steam.data.SteamAutoSyncCoordinator
import com.app.ralaunch.feature.steam.data.SteamGameDownloader
import com.app.ralaunch.feature.steam.data.SteamSession
import com.app.ralaunch.feature.steam.model.CompletedDownload
import com.app.ralaunch.feature.steam.model.SteamCloudDirection
import com.app.ralaunch.feature.steam.model.SteamCloudResult
import com.app.ralaunch.feature.steam.model.SteamDownloadEffort
import com.app.ralaunch.feature.steam.model.SteamDownloadOutcome
import com.app.ralaunch.feature.steam.model.SteamDownloadState
import com.app.ralaunch.feature.steam.model.SteamGame
import com.app.ralaunch.feature.steam.model.SteamLoginState
import com.app.ralaunch.feature.steam.model.outcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipFile
import kotlin.coroutines.coroutineContext

data class SteamUiState(
    val login: SteamLoginState = SteamLoginState.LoggedOut,
    val download: SteamDownloadState = SteamDownloadState.Idle,
    val effort: SteamDownloadEffort = SteamDownloadEffort.NORMAL,
    val cloudBusy: Boolean = false,
    val cloudConflictLocalNewer: Boolean? = null,
    /** Jogo da sincronização em andamento ou do conflito pendente */
    val cloudGame: SteamGame? = null,
    /** Download concluído aguardando importação (a navegação não depende só do efeito). */
    val completedDownload: CompletedDownload? = null,
    /** Status do passo pós-download (ex.: baixar o Everest) — a UI fica visível. */
    val importStatus: String? = null
)

sealed class SteamUiEffect {
    data class ShowToast(val message: String) : SteamUiEffect()
    data class NavigateToImport(
        val gamePath: String,
        val modLoaderPath: String?,
        val gameName: String,
        val everestBuild: EverestBuild? = null
    ) : SteamUiEffect()
}

class SteamViewModel(
    private val appContext: Context,
    private val session: SteamSession,
    private val downloader: SteamGameDownloader,
    private val autoSync: SteamAutoSyncCoordinator
) : ViewModel() {

    private val extra = MutableStateFlow(SteamUiState())
    private var downloadJob: Job? = null

    val uiState: StateFlow<SteamUiState> =
        combine(session.state, downloader.state, downloader.effort, extra) { login, dl, effort, e ->
            e.copy(login = login, download = dl, effort = effort)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, SteamUiState())

    private val _effect = MutableSharedFlow<SteamUiEffect>()
    val effect: SharedFlow<SteamUiEffect> = _effect.asSharedFlow()

    fun resumeIfSaved() {
        if (session.state.value !is SteamLoginState.LoggedOut || !session.hasSavedSession()) return
        viewModelScope.launch { session.resume() }
    }

    fun retryResume() {
        if (session.isLoggedIn || !session.hasSavedSession()) return
        viewModelScope.launch { session.resume() }
    }

    fun cancelLogin() {
        session.cancelGuard()
        session.logout(forgetSession = false)
    }

    /** True quando há uma sessão Steam salva ou ativa (o gate de Downloads usa). */
    fun hasSavedSession(): Boolean = autoSync.hasSavedSession()

    /** Estado de login observável (o gate de Downloads e Conexões usam). */
    val loginState get() = autoSync.loginState

    fun login(username: String, password: String) {
        if (username.isBlank() || password.isEmpty()) return
        viewModelScope.launch { session.login(username, password) }
    }

    fun submitGuardCode(code: String) = session.submitGuardCode(code)
    fun cancelGuard() = cancelLogin()

    fun logout() {
        downloader.cancel()
        downloadJob?.cancel()
        extra.update { it.copy(completedDownload = null, importStatus = null) }
        // Desconectar desliga o sync automático e a presença: a pendência
        // pós-jogo não pode sincronizar sem conta, e a presença morre com o logOff.
        autoSync.clearPending()
        autoSync.clearPlaying()
        session.logout()
    }

    /**
     * Baixa [game] pela Steam e abre a importação. Para o Celeste baixa também o Everest
     * estável mais recente; para o Terraria baixa também o tModLoader.
     *
     * Nenhum estado terminal morre em silêncio: `Done` guarda o download
     * concluído no estado (a UI mostra "concluído" + botão) e emite a
     * navegação; `Failed` já é visível na UI e é logado; qualquer outro
     * estado é marcado como falha com mensagem.
     */
    fun download(game: SteamGame) {
        if (downloadJob?.isActive == true) return
        downloadJob = viewModelScope.launch(Dispatchers.IO) {
            extra.update { it.copy(completedDownload = null, importStatus = null) }
            val stagingRoot = File(
                appContext.getExternalFilesDir(null) ?: appContext.filesDir,
                AppConstants.Dirs.STEAM_DOWNLOADS
            )
            val dir = File(stagingRoot, game.displayName)
            downloader.download(game, dir)
            when (downloader.state.value.outcome()) {
                SteamDownloadOutcome.NAVIGATE -> {
                    val done = downloader.state.value as SteamDownloadState.Done
                    val modLoaderName = if (game == SteamGame.CELESTE) "Everest" else "tModLoader"
                    val status = if (game == SteamGame.CELESTE) {
                        R.string.steam_downloading_everest
                    } else {
                        R.string.steam_downloading_tmodloader
                    }
                    extra.update { it.copy(importStatus = appContext.getString(status)) }
                    val modLoader = try {
                        downloadLatestModLoader(dir.parentFile!!, modLoaderName)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AppLog.w(TAG, "$modLoaderName download failed: ${e.message}")
                        if (game == SteamGame.TERRARIA) {
                            downloader.failAfterDownload("$modLoaderName: ${e.message}")
                            extra.update { it.copy(importStatus = null) }
                            return@launch
                        }
                        null
                    }
                    if (downloader.state.value !is SteamDownloadState.Done) {
                        extra.update { it.copy(importStatus = null) }
                        return@launch
                    }
                    val modLoaderPath = modLoader?.path
                    val everestBuild = modLoader?.build
                    val completed = CompletedDownload(done.directory, modLoaderPath, game.displayName, everestBuild)
                    extra.update { it.copy(importStatus = null, completedDownload = completed) }
                    AppLog.i(TAG, "Steam download ${game.displayName} complete: ${done.directory} $modLoaderName=${modLoaderPath != null} build=$everestBuild")
                    _effect.emit(SteamUiEffect.NavigateToImport(done.directory, modLoaderPath, game.displayName, everestBuild))
                }
                SteamDownloadOutcome.SHOW_ERROR -> {
                    val failed = downloader.state.value as SteamDownloadState.Failed
                    AppLog.e(TAG, "Steam download ${game.displayName} failed: ${failed.message}")
                }
                SteamDownloadOutcome.MARK_INTERRUPTED -> {
                    AppLog.w(TAG, "Steam download ${game.displayName} ended without a terminal state: ${downloader.state.value}")
                    downloader.failIfIdle(appContext.getString(R.string.steam_download_interrupted))
                }
            }
        }
    }

    /** Reabre a importação de um download já concluído (botão da UI de Done). */
    fun openCompletedDownload() {
        val completed = uiState.value.completedDownload ?: return
        if (!File(completed.directory).isDirectory) {
            extra.update { it.copy(completedDownload = null) }
            return
        }
        viewModelScope.launch {
            AppLog.i(TAG, "Reopening completed Steam download: ${completed.directory}")
            _effect.emit(SteamUiEffect.NavigateToImport(completed.directory, completed.modLoaderPath, completed.gameName, completed.everestBuild))
        }
    }

    /** Updates Steam download effort live (and persists to settings.json). */
    fun setDownloadEffort(effort: SteamDownloadEffort) = downloader.setEffort(effort)

    /** Cancela o download em andamento (botão da UI de Running). */
    fun cancelDownload() {
        AppLog.i(TAG, "Steam download cancel requested")
        downloader.cancel()
        downloadJob?.cancel()
        extra.update { it.copy(importStatus = null) }
    }

    fun syncCloud(game: SteamGame, direction: SteamCloudDirection = SteamCloudDirection.AUTO) {
        if (!autoSync.hasSavedSession()) return
        extra.update { it.copy(cloudBusy = true, cloudConflictLocalNewer = null, cloudGame = game) }
        viewModelScope.launch {
            // Mesmo coordenador do sync automático: mutex global compartilhado.
            when (val result = autoSync.syncNow(game, direction)) {
                is SteamCloudResult.Success -> {
                    toast(appContext.getString(R.string.steam_cloud_done, result.downloaded, result.uploaded))
                    extra.update { it.copy(cloudBusy = false, cloudGame = null) }
                }
                is SteamCloudResult.Conflict ->
                    extra.update { it.copy(cloudBusy = false, cloudConflictLocalNewer = result.localNewer) }
                is SteamCloudResult.Failed -> {
                    toast(appContext.getString(R.string.steam_cloud_failed, result.message))
                    extra.update { it.copy(cloudBusy = false, cloudGame = null) }
                }
                null -> extra.update { it.copy(cloudBusy = false, cloudGame = null) }
            }
        }
    }

    /** Resolve o conflito pendente na direção escolhida. */
    fun resolveConflict(direction: SteamCloudDirection) {
        val game = uiState.value.cloudGame ?: return
        syncCloud(game, direction)
    }

    fun dismissConflict() = extra.update { it.copy(cloudConflictLocalNewer = null, cloudGame = null) }

    private suspend fun toast(message: String) = _effect.emit(SteamUiEffect.ShowToast(message))


    /**
     * Baixa o mod loader estável mais recente para [dir].
     *
     * @return o arquivo baixado e a build identificada pela tag do release
     *   do Everest (`stable-1.6722.0` → build 6722), quando disponível.
     */
    private suspend fun downloadLatestModLoader(dir: File, name: String): DownloadedModLoader = withContext(Dispatchers.IO) {
        val version = checkNotNull(ModLoaderVersionFetcher.fetchVersions(name, 1).firstOrNull()) {
            "No stable release found"
        }
        val target = File(dir, version.fileName)
        val temporary = File(dir, "${version.fileName}.part")
        val conn = URL(version.url).openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = true
            conn.connectTimeout = 30_000
            conn.readTimeout = 60_000
            conn.setRequestProperty("User-Agent", "Mozilla/5.0")
            check(conn.responseCode < 400) { "HTTP ${conn.responseCode}" }
            conn.inputStream.use { input ->
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }
            ZipFile(temporary).use { zip ->
                check(zip.size() > 0) { "Empty archive" }
            }
            check(temporary.renameTo(target)) { "Could not save ${version.fileName}" }
        } finally {
            conn.disconnect()
            temporary.delete()
        }
        DownloadedModLoader(target.absolutePath, if (name == "Everest") EverestVersionRecord.parseTag(version.version) else null)
    }

    private data class DownloadedModLoader(val path: String, val build: EverestBuild?)

    private companion object {
        const val TAG = "SteamViewModel"
    }
}
