package com.app.ralaunch.feature.steam.vm

import android.content.Context
import android.os.Build
import android.os.Environment
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.app.ralaunch.R
import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.core.platform.runtime.GameLauncher
import com.app.ralaunch.feature.gog.domain.ModLoaderVersionFetcher
import com.app.ralaunch.feature.steam.data.SteamCloudSync
import com.app.ralaunch.feature.steam.data.SteamGameDownloader
import com.app.ralaunch.feature.steam.data.SteamSession
import com.app.ralaunch.feature.steam.data.SteamTokenStore
import com.app.ralaunch.feature.steam.model.SteamCloudDirection
import com.app.ralaunch.feature.steam.model.SteamCloudResult
import com.app.ralaunch.feature.steam.model.SteamDownloadState
import com.app.ralaunch.feature.steam.model.SteamGame
import com.app.ralaunch.feature.steam.model.SteamLoginState
import kotlinx.coroutines.Dispatchers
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

data class SteamUiState(
    val login: SteamLoginState = SteamLoginState.LoggedOut,
    val download: SteamDownloadState = SteamDownloadState.Idle,
    val cloudBusy: Boolean = false,
    val cloudConflictLocalNewer: Boolean? = null,
    /** Jogo da sincronização em andamento ou do conflito pendente */
    val cloudGame: SteamGame? = null
)

sealed class SteamUiEffect {
    data class ShowToast(val message: String) : SteamUiEffect()
    data class NavigateToImport(val gamePath: String, val modLoaderPath: String?, val gameName: String) : SteamUiEffect()
}

class SteamViewModel(
    private val appContext: Context,
    private val session: SteamSession,
    private val downloader: SteamGameDownloader,
    private val tokenStore: SteamTokenStore
) : ViewModel() {

    private val extra = MutableStateFlow(SteamUiState())

    val uiState: StateFlow<SteamUiState> =
        combine(session.state, downloader.state, extra) { login, dl, e ->
            e.copy(login = login, download = dl)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, SteamUiState())

    private val _effect = MutableSharedFlow<SteamUiEffect>()
    val effect: SharedFlow<SteamUiEffect> = _effect.asSharedFlow()

    fun resumeIfSaved() {
        if (session.isLoggedIn || !session.hasSavedSession()) return
        viewModelScope.launch { session.resume() }
    }

    fun login(username: String, password: String) {
        if (username.isBlank() || password.isEmpty()) return
        viewModelScope.launch { session.login(username, password) }
    }

    fun submitGuardCode(code: String) = session.submitGuardCode(code)
    fun cancelGuard() {
        session.cancelGuard()
        session.logout(forgetSession = false)
    }

    fun logout() {
        downloader.cancel()
        session.logout()
    }

    /**
     * Baixa [game] pela Steam e abre a importação. Para o Celeste baixa também o Everest
     * estável mais recente; o Terraria é instalado como vem do depot Linux.
     */
    fun download(game: SteamGame) {
        viewModelScope.launch(Dispatchers.IO) {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "Steam/${game.displayName}"
            )
            downloader.download(game, dir)
            val done = downloader.state.value as? SteamDownloadState.Done ?: return@launch

            val modLoaderPath = if (game == SteamGame.CELESTE) {
                try {
                    downloadLatestEverest(dir.parentFile!!)
                } catch (e: Exception) {
                    AppLog.w(TAG, "Everest 下载失败，仅安装原版 / Everest download failed: ${e.message}")
                    null
                }
            } else null
            _effect.emit(SteamUiEffect.NavigateToImport(done.directory, modLoaderPath, game.displayName))
        }
    }

    fun syncCloud(game: SteamGame, direction: SteamCloudDirection = SteamCloudDirection.AUTO) {
        val cloud = session.steamCloud
        if (cloud == null || !session.isLoggedIn) return
        extra.update { it.copy(cloudBusy = true, cloudConflictLocalNewer = null, cloudGame = game) }
        viewModelScope.launch {
            val sync = SteamCloudSync(
                cloud = cloud,
                game = game,
                clientId = tokenStore.load()?.clientId ?: 0L,
                machineName = Build.MODEL ?: "Android",
                saveRoot = saveRoot(game),
                stateFile = File(appContext.filesDir, cloudStateFileName(game))
            )
            when (val result = sync.sync(direction)) {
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

    /** Mesmo diretório de dados do GameLauncher: $XDG_DATA_HOME/<jogo>. */
    private fun saveRoot(game: SteamGame) = File(
        Environment.getExternalStorageDirectory(),
        "${GameLauncher.DEFAULT_DATA_DIR_NAME}/${game.saveDirName}"
    )

    /** Celeste mantém o nome antigo para não perder o snapshot da última sincronização. */
    private fun cloudStateFileName(game: SteamGame) =
        if (game == SteamGame.CELESTE) "steam_cloud_state.json"
        else "steam_cloud_state_${game.name.lowercase()}.json"

    private suspend fun downloadLatestEverest(dir: File): String? = withContext(Dispatchers.IO) {
        val version = ModLoaderVersionFetcher.fetchVersions("Everest", 1).firstOrNull() ?: return@withContext null
        val target = File(dir, version.fileName)
        val conn = URL(version.url).openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = true
            conn.connectTimeout = 30_000
            conn.readTimeout = 60_000
            conn.setRequestProperty("User-Agent", "Mozilla/5.0")
            check(conn.responseCode < 400) { "HTTP ${conn.responseCode}" }
            conn.inputStream.use { input -> target.outputStream().use { input.copyTo(it) } }
        } finally {
            conn.disconnect()
        }
        target.absolutePath
    }

    private companion object {
        const val TAG = "SteamViewModel"
    }
}
