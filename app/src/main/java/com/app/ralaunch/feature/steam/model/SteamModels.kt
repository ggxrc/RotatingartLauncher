package com.app.ralaunch.feature.steam.model

import com.app.ralaunch.feature.installer.EverestBuild

/**
 * Steam Guard 挑战类型。
 * [DEVICE_CONFIRMATION]: aprovar o login no app Steam do celular; o código do autenticador
 * continua aceito como alternativa enquanto a aprovação é aguardada.
 */
enum class SteamGuardType { DEVICE_CONFIRMATION, DEVICE_CODE, EMAIL_CODE }

data class SteamGuardChallenge(val type: SteamGuardType, val emailHint: String?, val previousCodeWrong: Boolean)

sealed class SteamLoginState {
    data object LoggedOut : SteamLoginState()
    data object Connecting : SteamLoginState()
    data class NeedsGuard(val challenge: SteamGuardChallenge) : SteamLoginState()
    data class LoggedIn(val accountName: String) : SteamLoginState()
    data class Failed(val message: String) : SteamLoginState()
}

data class SteamDownloadMetrics(
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val completedFiles: Int = 0,
    val totalFiles: Int = 0,
    val bytesPerSecond: Long = 0L,
    val filesPerSecond: Float = 0f,
    val etaSeconds: Long? = null,
    val activeRequests: Int = 0,
    val activeHosts: Int = 0,
    val effort: SteamDownloadEffort = SteamDownloadEffort.NORMAL
)

sealed class SteamDownloadState {
    data object Idle : SteamDownloadState()
    data class Running(
        val status: String,
        val percent: Float,
        val metrics: SteamDownloadMetrics = SteamDownloadMetrics(),
        val gameName: String = ""
    ) : SteamDownloadState()
    data class Done(val directory: String) : SteamDownloadState()
    data class Failed(val message: String) : SteamDownloadState()
}

/** Download concluído aguardando importação (navegação por estado, não só por efeito). */
data class CompletedDownload(
    val directory: String,
    val modLoaderPath: String?,
    val gameName: String,
    /** Build do Everest baixada junto (null quando desconhecida ou sem mod loader). */
    val everestBuild: EverestBuild? = null
)

/**
 * O que o ViewModel faz com o estado terminal do download. Puro para poder
 * ser testado: nenhum terminal pode morrer em silêncio — `Done` navega,
 * `Failed` já é visível na UI, e qualquer outro estado é marcado como falha.
 */
enum class SteamDownloadOutcome { NAVIGATE, SHOW_ERROR, MARK_INTERRUPTED }

fun SteamDownloadState.outcome(): SteamDownloadOutcome = when (this) {
    is SteamDownloadState.Done -> SteamDownloadOutcome.NAVIGATE
    is SteamDownloadState.Failed -> SteamDownloadOutcome.SHOW_ERROR
    else -> SteamDownloadOutcome.MARK_INTERRUPTED
}

/** Resultado da checagem/atualização pré-lançamento de um jogo da Steam. */
sealed class SteamUpdateResult {
    /** O manifest instalado já é o mais recente; nada foi baixado. */
    data object UpToDate : SteamUpdateResult()

    /**
     * O manifest mudou e os chunks alterados foram baixados.
     * [exeChanged] diz se o executável do jogo foi reescrito: quando o
     * Everest tinha aplicado o patch no `Celeste.exe`, o update o reverte
     * para o original e o Everest precisa ser reinstalado.
     */
    data class Updated(val exeChanged: Boolean = false) : SteamUpdateResult()

    /** Falha (rede, sessão, timeout): o lançamento segue mesmo assim (fail-open). */
    data class Failed(val message: String) : SteamUpdateResult()

    /** Não é uma instalação Steam (sem registro de manifest, sem o executável, …). */
    data class Skipped(val reason: String) : SteamUpdateResult()
}

/** 云存档同步结果 */
sealed class SteamCloudResult {
    data class Success(val downloaded: Int, val uploaded: Int) : SteamCloudResult()
    /** 本地与云端均有改动，需要用户选择方向 */
    data class Conflict(val localNewer: Boolean) : SteamCloudResult()
    data class Failed(val message: String) : SteamCloudResult()
}

enum class SteamCloudDirection { AUTO, PREFER_LOCAL, PREFER_REMOTE }

/**
 * Jogos baixáveis pela Steam, com o depot a usar e como sincronizar os saves.
 *
 * @property depotOs plataforma do depot: Celeste usa o build Windows (FNA), Terraria o build
 *   Linux x64, que é o mesmo conteúdo do instalador GOG (.sh) que o app já sabe rodar.
 * @property launchFile arquivo que precisa existir depois do download.
 * @property saveDirName pasta do jogo em `$XDG_DATA_HOME`.
 * @property localSaveDirs subpastas de [saveDirName] que contêm saves.
 * @property cloudPrefix prefixo usado ao subir um arquivo que ainda não existe na nuvem.
 */
enum class SteamGame(
    val appId: Int,
    val displayName: String,
    val depotOs: String,
    val launchFile: String,
    val saveDirName: String,
    val localSaveDirs: List<String>,
    val cloudPrefix: String,
    private val saveExtensions: List<String>
) {
    CELESTE(
        appId = 504230,
        displayName = "Celeste",
        depotOs = "windows",
        launchFile = "Celeste.exe",
        saveDirName = "Celeste",
        localSaveDirs = listOf("Saves"),
        cloudPrefix = "%GameInstall%",
        saveExtensions = listOf(".celeste")
    ),
    TERRARIA(
        appId = 105600,
        displayName = "Terraria",
        depotOs = "linux",
        launchFile = "Terraria.exe",
        saveDirName = "Terraria",
        // Na nuvem o Terraria usa "players/" e "worlds/" (minúsculas, sem prefixo de raiz)
        localSaveDirs = listOf("Players", "Worlds"),
        cloudPrefix = "",
        saveExtensions = listOf(".plr", ".wld", ".map")
    );

    fun isSave(relativePath: String) = saveExtensions.any { relativePath.endsWith(it, ignoreCase = true) }

    /** Ajusta a caixa da primeira pasta do caminho da nuvem para a pasta local (`players/x` -> `Players/x`). */
    fun cloudToLocal(cloudRel: String): String {
        val first = cloudRel.substringBefore('/')
        val local = localSaveDirs.firstOrNull { it.equals(first, ignoreCase = true) } ?: return cloudRel
        return local + cloudRel.removePrefix(first)
    }

    /** Caminho na nuvem para um save local que ainda não existe lá. */
    fun localToCloud(localRel: String): String = when (this) {
        TERRARIA -> {
            val first = localRel.substringBefore('/')
            first.lowercase() + localRel.removePrefix(first)
        }
        else -> localRel
    }
}
