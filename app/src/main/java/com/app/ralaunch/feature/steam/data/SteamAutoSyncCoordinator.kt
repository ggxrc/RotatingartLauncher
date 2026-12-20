package com.app.ralaunch.feature.steam.data

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Environment
import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.core.platform.runtime.GameLauncher
import com.app.ralaunch.feature.main.data.PlaytimeStore
import com.app.ralaunch.feature.steam.model.SteamCloudDirection
import com.app.ralaunch.feature.steam.model.SteamCloudResult
import com.app.ralaunch.feature.steam.model.SteamGame
import com.app.ralaunch.feature.steam.model.SteamLoginState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File

/**
 * Coordena o sync automático de saves e a presença "jogando" da Steam no
 * processo principal do launcher.
 *
 * - Um único [Mutex] serializa sync manual e automático.
 * - A sessão salva é retomada fora da tela Steam, com timeout curto e
 *   fail-open: Steam offline/expirada nunca trava o lançamento do jogo.
 * - Antes de lançar um jogo mapeado, grava uma pendência persistida em JSON;
 *   ela é consumida quando o launcher volta ao foreground e o processo
 *   `:game` não está mais vivo (também cobre a próxima abertura do app).
 */
class SteamAutoSyncCoordinator(
    context: Context,
    private val session: SteamSession,
    private val tokenStore: SteamTokenStore,
    private val playtimeStore: PlaytimeStore
) {
    private val appContext = context.applicationContext
    private val syncMutex = Mutex()
    private val pendingFile: File get() = File(appContext.filesDir, PENDING_FILE_NAME)

    fun hasSavedSession(): Boolean = session.hasSavedSession() || session.isLoggedIn

    /**
     * Estado de login observável fora das telas de Download — é o que a aba
     * Conexões em Configurações e o gate de Downloads observam.
     */
    val loginState: StateFlow<SteamLoginState> get() = session.state

    /** Retoma a sessão salva (fora da tela Steam) e diz se ficou logado. */
    suspend fun ensureLoggedIn(): Boolean = ensureSession() != null

    /**
     * Sincroniza [game]. Retorna null quando não há sessão Steam salva
     * (nada a fazer, sem erro). Conflito nunca é resolvido forçando um lado:
     * em [SteamCloudDirection.AUTO] ele volta como [SteamCloudResult.Conflict].
     */
    suspend fun syncNow(
        game: SteamGame,
        direction: SteamCloudDirection = SteamCloudDirection.AUTO,
        timeoutMs: Long = SYNC_TIMEOUT_MS
    ): SteamCloudResult? {
        if (!hasSavedSession()) return null
        return syncMutex.withLock {
            val cloud = ensureSession() ?: return@withLock SteamCloudResult.Failed(
                "Steam session unavailable"
            )
            val sync = SteamCloudSync(
                cloud = cloud,
                game = game,
                clientId = tokenStore.load()?.clientId ?: 0L,
                machineName = Build.MODEL ?: "Android",
                saveRoot = saveRoot(game),
                stateFile = File(appContext.filesDir, cloudStateFileName(game))
            )
            val result = withTimeoutOrNull(timeoutMs) { sync.sync(direction) }
                ?: SteamCloudResult.Failed("Steam sync timed out")
            // Tempo de jogo da conta desce junto com os saves; fail-open,
            // nunca muda o resultado do sync de saves.
            syncSteamPlaytime()
            result
        }
    }

    /**
     * Puxa o playtime_forever da conta e grava nos jogos mapeados.
     * Best-effort: qualquer falha só loga.
     */
    private suspend fun syncSteamPlaytime() {
        if (!session.isLoggedIn) return
        runCatching {
            val playtime = withTimeoutOrNull(PLAYTIME_SYNC_TIMEOUT_MS) {
                session.fetchSteamPlaytime()
            } ?: return
            var updated = 0
            for (game in SteamGame.entries) {
                val steam = playtime[game.appId] ?: continue
                for (gameId in gameIdsForSteamGame(game)) {
                    playtimeStore.updateSteamPlaytime(gameId, steam.totalMs, steam.lastPlayedAtMs)
                    updated++
                }
            }
            if (updated > 0) AppLog.i(TAG, "Steam playtime sincronizado ($updated jogos)")
        }.onFailure { AppLog.w(TAG, "Steam playtime sync failed: ${it.message}") }
    }

    /** Anuncia "jogando [game]" se a sessão estiver ativa; best-effort. */
    fun announcePlaying(game: SteamGame) {
        if (session.isLoggedIn) session.setPlaying(game.appId)
    }

    /** Limpa a presença "jogando"; best-effort. */
    fun clearPlaying() {
        if (session.isLoggedIn) session.setPlaying(null)
    }

    /** Grava a pendência de sync pós-jogo antes do lançamento. */
    fun markPendingPostGameSync(game: SteamGame) {
        runCatching {
            val json = JSONObject()
                .put("game", game.name)
                .put("launchedAtMs", System.currentTimeMillis())
            val target = pendingFile
            val temp = File(target.parentFile, "$PENDING_FILE_NAME.tmp")
            temp.writeText(json.toString(), Charsets.UTF_8)
            if (!temp.renameTo(target)) {
                target.writeText(json.toString(), Charsets.UTF_8)
                temp.delete()
            }
        }.onFailure { AppLog.w(TAG, "Failed to write pending Steam sync marker", it) }
    }

    fun pendingGame(): SteamGame? = parsePendingGame(
        runCatching { pendingFile.takeIf { it.isFile }?.readText(Charsets.UTF_8) }.getOrNull()
    )

    fun clearPending() {
        runCatching { pendingFile.delete() }
    }

    fun isGameProcessRunning(): Boolean {
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return false
        val gameProcessName = appContext.packageName + GAME_PROCESS_SUFFIX
        return am.runningAppProcesses?.any { it.processName == gameProcessName } == true
    }

    /**
     * Consome a pendência pós-jogo: limpa a presença e sincroniza de volta.
     * Retorna null quando não há pendência ou o jogo ainda está rodando.
     * Em conflito/falha a pendência é mantida para a próxima tentativa
     * (o usuário pode resolver manualmente na tela Steam).
     */
    suspend fun consumePendingPostGameSync(): SteamCloudResult? {
        val game = pendingGame() ?: return null
        if (isGameProcessRunning()) return null
        // Reconcilia presença presa antes do sync: o jogo já fechou.
        if (hasSavedSession()) {
            // Sem sessão, syncNow tentaria o mesmo login uma segunda vez.
            if (ensureSession() == null) return SteamCloudResult.Failed("Steam session unavailable")
            clearPlaying()
        }
        val result = syncNow(game) ?: run {
            // Sem sessão salva não há o que sincronizar; não prender a pendência.
            clearPending()
            return null
        }
        if (result is SteamCloudResult.Success) clearPending()
        return result
    }

    private suspend fun ensureSession() = withContext(Dispatchers.IO) {
        if (session.isLoggedIn) {
            session.steamCloud
        } else if (!session.hasSavedSession()) {
            null
        } else {
            try {
                withTimeoutOrNull(RESUME_TIMEOUT_MS) { session.resume() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w(TAG, "Steam resume failed: ${e.message}")
                null
            }
            if (session.isLoggedIn) session.steamCloud else null
        }
    }

    /** Mesmo diretório de dados do GameLauncher: $XDG_DATA_HOME/<jogo>. */
    private fun saveRoot(game: SteamGame) = File(
        Environment.getExternalStorageDirectory(),
        "${GameLauncher.DEFAULT_DATA_DIR_NAME}/${game.saveDirName}"
    )

    /** Celeste mantém o nome antigo para não perder o snapshot da última sincronização. */
    private fun cloudStateFileName(game: SteamGame) =
        if (game == SteamGame.CELESTE) "steam_cloud_state.json"
        else "steam_cloud_state_${game.name.lowercase()}.json"

    companion object {
        private const val TAG = "SteamAutoSync"
        private const val PENDING_FILE_NAME = "steam_pending_post_game_sync.json"
        private const val GAME_PROCESS_SUFFIX = ":game"
        const val RESUME_TIMEOUT_MS = 15_000L
        const val SYNC_TIMEOUT_MS = 60_000L
        const val PLAYTIME_SYNC_TIMEOUT_MS = 35_000L

        /** Mapeia o `gameId` da biblioteca para o jogo Steam, se houver. */
        fun steamGameForGameId(gameId: String?): SteamGame? = when (gameId) {
            "Celeste", "Everest" -> SteamGame.CELESTE
            "Terraria" -> SteamGame.TERRARIA
            else -> null
        }

        /** Inverso de [steamGameForGameId]: ids da biblioteca de cada jogo Steam. */
        fun gameIdsForSteamGame(game: SteamGame): List<String> = when (game) {
            SteamGame.CELESTE -> listOf("Celeste", "Everest")
            SteamGame.TERRARIA -> listOf("Terraria")
        }

        /** Lê o jogo da pendência persistida; null para conteúdo inválido/ausente. */
        fun parsePendingGame(raw: String?): SteamGame? {
            if (raw.isNullOrBlank()) return null
            val name = Regex("\"game\"\\s*:\\s*\"([A-Z_]+)\"").find(raw)?.groupValues?.get(1)
                ?: return null
            return SteamGame.entries.firstOrNull { it.name == name }
        }
    }
}
