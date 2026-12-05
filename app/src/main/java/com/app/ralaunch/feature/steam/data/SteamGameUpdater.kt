package com.app.ralaunch.feature.steam.data

import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.feature.steam.model.SteamGame
import com.app.ralaunch.feature.steam.model.SteamUpdateResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Checagem/atualização pré-lançamento de um jogo da Steam, como a Steam
 * oficial faz antes de abrir o jogo.
 *
 * - Fail-open: sem sessão salva, sessão indisponível, falha de rede ou
 *   timeout, o resultado é [SteamUpdateResult.Failed] e o lançamento segue
 *   mesmo assim; nada aqui pode travar o jogo.
 * - O update em si é incremental ([SteamGameDownloader.updateInPlace]): com
 *   o manifest em dia, só a checagem de manifest roda (barata, sem baixar
 *   nada); com manifest novo, só os chunks alterados são baixados.
 */
class SteamGameUpdater(
    private val autoSync: SteamAutoSyncCoordinator,
    private val downloader: SteamGameDownloader
) {

    suspend fun checkAndUpdate(
        game: SteamGame,
        installDir: File,
        onProgress: (String, Float) -> Unit = { _, _ -> }
    ): SteamUpdateResult {
        if (!autoSync.hasSavedSession()) {
            return SteamUpdateResult.Skipped("no saved Steam session")
        }
        return try {
            withTimeoutOrNull(UPDATE_TIMEOUT_MS) {
                if (!autoSync.ensureLoggedIn()) {
                    return@withTimeoutOrNull SteamUpdateResult.Failed("Steam session unavailable")
                }
                downloader.updateInPlace(game, installDir, onProgress = onProgress)
            } ?: SteamUpdateResult.Failed("Steam update timed out")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "Steam pre-launch update failed: ${e.message}")
            SteamUpdateResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private companion object {
        const val TAG = "SteamGameUpdater"
        const val UPDATE_TIMEOUT_MS = 15 * 60_000L
    }
}
