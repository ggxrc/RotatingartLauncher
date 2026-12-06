package com.app.ralaunch.feature.steam.data

/**
 * Watchdog do download da Steam: o [DepotDownloader] do JavaSteam não tem
 * timeout próprio — buscar manifesto/chave do depot/lista de CDN pode
 * travar sem nenhum callback e o progresso fica em 0% para sempre.
 *
 * A regra é pura para poder ser testada: travou quando não há nenhum
 * callback (status ou chunk) por mais de [STALL_TIMEOUT_MS].
 */
object SteamDownloadWatchdog {

    /** Sem nenhum callback do downloader por esse tempo, o download travou. */
    const val STALL_TIMEOUT_MS = 120_000L

    /** Intervalo entre as checagens do watchdog. */
    const val CHECK_INTERVAL_MS = 5_000L

    fun isStalled(lastActivityMs: Long, nowMs: Long, timeoutMs: Long = STALL_TIMEOUT_MS): Boolean =
        nowMs - lastActivityMs > timeoutMs
}
