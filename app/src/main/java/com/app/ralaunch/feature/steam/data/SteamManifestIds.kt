package com.app.ralaunch.feature.steam.data

import com.app.ralaunch.core.logging.AppLog
import java.io.File

/**
 * Leitura pura do registro de manifests instalados que o DepotDownloader
 * (JavaSteam 1.8.0) mantém em `<installDir>/.DepotDownloader/depot.config`:
 * `{"installedManifestIDs":{"<depotId>":<manifestId>, ...}}`.
 *
 * O spike contra os sources do JavaSteam 1.8.0 (Maven Central) confirmou:
 * - Reexecutar o DepotDownloader no mesmo diretório é incremental: com o
 *   manifest antigo em disco, arquivos cujo hash de manifest não mudou são
 *   pulados sem leitura; só os chunks alterados são baixados.
 * - Arquivos que nunca estiveram em um manifest (arquivos do Everest, mods)
 *   não são tocados; só arquivos removidos do manifest são apagados.
 * - O DepotDownloader corrigido respeita `DownloadItem.verify`: downloads
 *   iniciados pela tela Steam verificam arquivos existentes; atualizações
 *   pré-lançamento continuam usando a checagem incremental por manifest.
 * - Sem o `.DepotDownloader` não há como saber o que está instalado: é o
 *   marcador que distingue uma cópia instalada pela Steam de uma cópia
 *   importada/GOG, que nunca deve ser sobrescrita pelo depot da Steam.
 */
object SteamManifestIds {

    /** Nome do diretório de estado do DepotDownloader dentro do jogo instalado. */
    const val CONFIG_DIR = ".DepotDownloader"

    private const val CONFIG_FILE = "depot.config"
    private const val KEY_IDS = "installedManifestIDs"

    /** Lê `<installDir>/.DepotDownloader/depot.config`; vazio quando ausente/inválido. */
    fun readInstalledManifestIds(installDir: File): Map<Int, Long> {
        val file = File(File(installDir, CONFIG_DIR), CONFIG_FILE)
        if (!file.isFile) return emptyMap()
        return runCatching { parse(file.readText()) }.getOrElse {
            AppLog.w(TAG, "Failed to parse $file: ${it.message}")
            emptyMap()
        }
    }

    /** True quando o diretório tem registro de manifests da Steam (instalação via Steam). */
    fun hasSteamManifestRecord(installDir: File): Boolean =
        readInstalledManifestIds(installDir).isNotEmpty()

    /**
     * Extrai `installedManifestIDs` de um JSON; vazio quando ausente/inválido.
     * Parse manual com regex (sem org.json): no unit test o `android.jar` é
     * só stub e `JSONObject` estoura "Stub!", como nos testes da onda 1.
     */
    fun parse(json: String?): Map<Int, Long> {
        if (json.isNullOrBlank()) return emptyMap()
        val section = Regex("\"$KEY_IDS\"\\s*:\\s*\\{([^}]*)}").find(json)
            ?.groupValues?.getOrNull(1) ?: return emptyMap()
        val out = mutableMapOf<Int, Long>()
        Regex("\"(\\d+)\"\\s*:\\s*(\\d+)").findAll(section).forEach { match ->
            val depotId = match.groupValues[1].toIntOrNull() ?: return@forEach
            val manifestId = match.groupValues[2].toLongOrNull() ?: return@forEach
            out[depotId] = manifestId
        }
        return out
    }

    /** True quando algum manifest instalado mudou entre as duas leituras. */
    fun manifestsChanged(before: Map<Int, Long>, after: Map<Int, Long>): Boolean =
        before != after

    /**
     * Assinatura barata de um arquivo (tamanho + mtime): diz se o
     * DepotDownloader o reescreveu durante o update. Arquivos cujo manifest
     * não mudou não são reescritos, então a assinatura não muda.
     */
    fun fileSignature(file: File): Pair<Long, Long>? =
        if (file.isFile) file.length() to file.lastModified() else null

    fun signaturesChanged(before: Pair<Long, Long>?, after: Pair<Long, Long>?): Boolean =
        before != after

    private const val TAG = "SteamManifestIds"
}
