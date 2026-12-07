package com.app.ralaunch.feature.main.data

import com.app.ralaunch.core.logging.AppLog
import org.json.JSONObject
import java.io.File

/**
 * Tempo de jogo por jogo, só local (sem rede, sem Steam): total acumulado,
 * última sessão e nº de sessões, em `playtime.json` (JSON, como o resto do
 * app). A sessão em curso fica em `playtime_session.json` até o launcher
 * voltar ao foreground — sobrevive se o launcher morrer depois do launch.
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

    data class Entry(val totalMs: Long, val lastPlayedAtMs: Long, val sessions: Int)
    data class FinishedSession(val gameId: String, val entry: Entry)

    private val storeFile: File get() = File(filesDir, STORE_FILE_NAME)
    private val sessionFile: File get() = File(filesDir, SESSION_FILE_NAME)

    /** Marca o início de uma sessão. Uma sessão anterior pendente é descartada. */
    fun beginSession(gameId: String, startedAtMs: Long = System.currentTimeMillis()) {
        if (gameId.isBlank() || startedAtMs < 0) return
        runCatching {
            val json = JSONObject()
                .put("gameId", gameId)
                .put("startedAtMs", startedAtMs)
            writeAtomically(sessionFile, json.toString())
        }.onFailure { AppLog.w(TAG, "Failed to start playtime session", it) }
    }

    /**
     * Fecha a sessão em curso e acumula o tempo no total do jogo.
     * Retorna a sessão registrada, ou null quando não havia sessão, ela era
     * inválida (duração <= 0 ou acima de 24h) ou a escrita falhou.
     */
    fun endSession(endedAtMs: Long = System.currentTimeMillis()): FinishedSession? {
        if (!sessionFile.isFile) return null
        val session = readSession()
        // Consome de uma vez: uma sessão nunca é registrada duas vezes.
        sessionFile.delete()
        val (gameId, startedAtMs) = session ?: return null
        val durationMs = endedAtMs - startedAtMs
        if (gameId.isBlank() || durationMs <= 0 || durationMs > MAX_SESSION_MS) {
            AppLog.w(TAG, "Discarding playtime session for $gameId (durationMs=$durationMs)")
            return null
        }
        val store = snapshot().toMutableMap()
        val previous = store[gameId]
        val entry = Entry(
            totalMs = (previous?.totalMs ?: 0L) + durationMs,
            lastPlayedAtMs = endedAtMs,
            sessions = (previous?.sessions ?: 0) + 1
        )
        store[gameId] = entry
        return if (writeStore(store)) FinishedSession(gameId, entry) else null
    }

    fun entryFor(gameId: String): Entry? = snapshot()[gameId]

    fun snapshot(): Map<String, Entry> {
        val file = storeFile
        if (!file.isFile) return emptyMap()
        return runCatching {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            buildMap {
                for (gameId in json.keys()) {
                    val entryJson = json.optJSONObject(gameId) ?: continue
                    val entry = Entry(
                        totalMs = entryJson.optLong("totalMs", 0L),
                        lastPlayedAtMs = entryJson.optLong("lastPlayedAtMs", 0L),
                        sessions = entryJson.optInt("sessions", 0)
                    )
                    if (entry.totalMs > 0 && entry.lastPlayedAtMs > 0) put(gameId, entry)
                }
            }
        }.onFailure { AppLog.w(TAG, "Discarding unreadable playtime store", it) }
            .getOrDefault(emptyMap())
    }

    // ------------------------------------------------------------------ internals

    private fun readSession(): Pair<String, Long>? {
        val file = sessionFile
        if (!file.isFile) return null
        return runCatching {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            json.optString("gameId") to json.optLong("startedAtMs", -1L)
        }.onFailure { AppLog.w(TAG, "Discarding unreadable playtime session", it) }
            .getOrNull()
    }

    private fun writeStore(store: Map<String, Entry>): Boolean {
        val json = JSONObject()
        for ((gameId, entry) in store) {
            json.put(
                gameId,
                JSONObject()
                    .put("totalMs", entry.totalMs)
                    .put("lastPlayedAtMs", entry.lastPlayedAtMs)
                    .put("sessions", entry.sessions)
            )
        }
        return runCatching { writeAtomically(storeFile, json.toString()) }
            .onFailure { AppLog.w(TAG, "Failed to write playtime store", it) }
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
