package com.app.ralaunch.feature.main.data

import com.app.ralaunch.core.logging.AppLog
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Tempo de jogo por jogo: total local acumulado, última sessão e nº de
 * sessões, mais o total vindo da Steam (playtime_forever) quando a conta
 * está conectada — tudo em `playtime.json` (JSON, como o resto do app).
 * A sessão em curso fica em `playtime_session.json` até o launcher
 * voltar ao foreground — sobrevive se o launcher morrer depois do launch.
 *
 * O número exibido é o maior entre local e Steam: a presença do RAL também
 * alimenta o contador da Steam, então somar os dois contaria as sessões do
 * Android em dobro.
 *
 * Usa kotlinx.serialization como o resto da persistência do app
 * (GameRepository/Settings): org.json do android.jar é stub na JVM e
 * quebra os testes unitários.
 *
 * Tudo aqui é fail-open: qualquer erro de IO/JSON só loga e devolve vazio,
 * nunca quebra a lista de jogos nem o launch.
 *
 * shortcut: a sessão termina quando o launcher volta ao foreground, não
 * quando o processo do jogo morre; se o usuário demorar para reabrir o
 * launcher depois de fechar o jogo, o tempo conta a mais. Sessões acima de
 * 24h são descartadas como obsoletas. Upgrade quando houver um sinal
 * confiável de fim do processo do jogo no lado do launcher.
 */
class PlaytimeStore(private val filesDir: File) {

    @Serializable
    data class Entry(
        val totalMs: Long = 0L,
        val lastPlayedAtMs: Long = 0L,
        val sessions: Int = 0,
        /** Total da conta Steam (playtime_forever), sincronizado junto com os saves. */
        val steamTotalMs: Long = 0L,
        val steamLastPlayedAtMs: Long = 0L
    ) {
        val displayedTotalMs: Long get() = maxOf(totalMs, steamTotalMs)
        val displayedLastPlayedAtMs: Long get() = maxOf(lastPlayedAtMs, steamLastPlayedAtMs)
    }

    data class FinishedSession(val gameId: String, val entry: Entry)

    @Serializable
    private data class SessionMarker(val gameId: String = "", val startedAtMs: Long = -1L)

    private val json = Json { ignoreUnknownKeys = true }

    private val storeFile: File get() = File(filesDir, STORE_FILE_NAME)
    private val sessionFile: File get() = File(filesDir, SESSION_FILE_NAME)

    /**
     * beginSession roda na Main e endSession em Dispatchers.IO: sem essa
     * trava, um endSession poderia ler o marcador de uma sessão nova e
     * apagá-lo no meio da escrita do beginSession.
     */
    private val sessionLock = Any()

    /** Marca o início de uma sessão. Uma sessão anterior pendente é descartada. */
    fun beginSession(gameId: String, startedAtMs: Long = System.currentTimeMillis()) {
        if (gameId.isBlank() || startedAtMs < 0) return
        synchronized(sessionLock) {
            runCatching {
                writeAtomically(sessionFile, json.encodeToString(SessionMarker(gameId, startedAtMs)))
            }.onFailure { AppLog.w(TAG, "Failed to start playtime session", it) }
        }
    }

    /**
     * Fecha a sessão em curso e acumula o tempo no total do jogo.
     * Retorna a sessão registrada, ou null quando não havia sessão, ela era
     * inválida (duração <= 0 ou acima de 24h) ou a escrita falhou.
     *
     * [startedBeforeMs] limita o fechamento às sessões iniciadas antes
     * desse instante: o AppResumed dispara o fechamento em IO e o usuário
     * pode lançar outro jogo antes dele rodar — sem o corte, a sessão nova
     * seria consumida como se tivesse terminado, com duração ~0. Sessão mais
     * nova que o corte é deixada intacta para o próximo fechamento.
     */
    fun endSession(
        endedAtMs: Long = System.currentTimeMillis(),
        startedBeforeMs: Long = Long.MAX_VALUE
    ): FinishedSession? {
        synchronized(sessionLock) {
            return endSessionLocked(endedAtMs, startedBeforeMs)
        }
    }

    private fun endSessionLocked(endedAtMs: Long, startedBeforeMs: Long): FinishedSession? {
        if (!sessionFile.isFile) return null
        val session = readSession()
        // Consome de uma vez: uma sessão nunca é registrada duas vezes.
        // Sessão mais nova que o corte não é tocada (nem apagada).
        val (gameId, startedAtMs) = session ?: run { sessionFile.delete(); return null }
        if (startedAtMs >= startedBeforeMs) return null
        sessionFile.delete()
        val durationMs = endedAtMs - startedAtMs
        if (gameId.isBlank() || durationMs <= 0 || durationMs > MAX_SESSION_MS) {
            AppLog.w(TAG, "Discarding playtime session for $gameId (durationMs=$durationMs)")
            return null
        }
        val store = loadStore().toMutableMap()
        val previous = store[gameId]
        val entry = (previous ?: Entry()).copy(
            totalMs = (previous?.totalMs ?: 0L) + durationMs,
            lastPlayedAtMs = endedAtMs,
            sessions = (previous?.sessions ?: 0) + 1
        )
        store[gameId] = entry
        return if (writeStore(store)) FinishedSession(gameId, entry) else null
    }

    fun entryFor(gameId: String): Entry? = snapshot()[gameId]

    /**
     * Grava o total vindo da Steam para [gameId]. Nunca diminui: uma resposta
     * velha/atrasada não pode apagar tempo já sincronizado.
     */
    fun updateSteamPlaytime(gameId: String, steamTotalMs: Long, steamLastPlayedAtMs: Long) {
        if (gameId.isBlank() || steamTotalMs < 0) return
        synchronized(sessionLock) {
            val store = loadStore().toMutableMap()
            val previous = store[gameId] ?: Entry()
            val updated = previous.copy(
                steamTotalMs = maxOf(previous.steamTotalMs, steamTotalMs),
                steamLastPlayedAtMs = maxOf(previous.steamLastPlayedAtMs, steamLastPlayedAtMs)
            )
            if (updated == previous) return
            store[gameId] = updated
            writeStore(store)
        }
    }

    fun snapshot(): Map<String, Entry> =
        loadStore().filterValues { it.displayedTotalMs > 0 && it.displayedLastPlayedAtMs > 0 }

    /** Store completo, sem filtro de exibição — base de toda escrita. */
    private fun loadStore(): Map<String, Entry> {
        val file = storeFile
        if (!file.isFile) return emptyMap()
        return runCatching {
            json.decodeFromString<Map<String, Entry>>(file.readText(Charsets.UTF_8))
        }.onFailure { AppLog.w(TAG, "Discarding unreadable playtime store", it) }
            .getOrDefault(emptyMap())
    }

    // ------------------------------------------------------------------ internals

    private fun readSession(): Pair<String, Long>? {
        val file = sessionFile
        if (!file.isFile) return null
        return runCatching {
            json.decodeFromString<SessionMarker>(file.readText(Charsets.UTF_8))
                .let { it.gameId to it.startedAtMs }
        }.onFailure { AppLog.w(TAG, "Discarding unreadable playtime session", it) }
            .getOrNull()
    }

    private fun writeStore(store: Map<String, Entry>): Boolean {
        return runCatching {
            writeAtomically(storeFile, json.encodeToString(store))
        }.onFailure { AppLog.w(TAG, "Failed to write playtime store", it) }
            .isSuccess
    }

    /** Escrita atômica (tmp + rename), mesmo padrão do GameExitMonitor. */
    private fun writeAtomically(target: File, text: String) {
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.writeText(text, Charsets.UTF_8)
        if (!temp.renameTo(target)) {
            target.writeText(text, Charsets.UTF_8)
            temp.delete()
        }
    }

    companion object {
        private const val TAG = "PlaytimeStore"
        private const val STORE_FILE_NAME = "playtime.json"
        private const val SESSION_FILE_NAME = "playtime_session.json"

        /** Sessão mais longa que isso é tratada como obsoleta e descartada. */
        internal const val MAX_SESSION_MS = 24 * 60 * 60 * 1000L
    }
}
