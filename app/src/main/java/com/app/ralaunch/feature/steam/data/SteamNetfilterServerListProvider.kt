package com.app.ralaunch.feature.steam.data

import com.app.ralaunch.core.logging.AppLog
import `in`.dragonbra.javasteam.steam.discovery.IServerListProvider
import `in`.dragonbra.javasteam.steam.discovery.ServerRecord
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant

/**
 * Lista de CMs TCP (netfilter) da Steam.
 *
 * O discovery padrão do JavaSteam pede a lista sem `cmtype` e a Steam responde só com
 * endpoints websockets; o transporte WebSocket dele (Ktor CIO) não conecta no Android,
 * então todo login morria em disconnect antes do logon. Aqui pedimos explicitamente
 * `cmtype=netfilter` e conectamos via TCP clássico, com cache em disco para não
 * depender da Web API a cada login. fetchServerList roda na thread de conexão (IO).
 */
class SteamNetfilterServerListProvider(private val cacheFile: File) : IServerListProvider {

    override val lastServerListRefresh: Instant
        get() = if (cacheFile.exists()) {
            Instant.ofEpochMilli(cacheFile.lastModified())
        } else {
            Instant.MIN
        }

    @Synchronized
    override fun fetchServerList(): List<ServerRecord> {
        val cached = readCache()
        val cacheAgeMs = System.currentTimeMillis() - cacheFile.lastModified()
        if (cached.isNotEmpty() && cacheAgeMs < CACHE_TTL_MS) {
            return cached
        }
        val fetched = runCatching { fetchFromDirectory() }
            .onFailure { AppLog.w(TAG, "Falha ao buscar CMs netfilter: ${it.message}") }
            .getOrDefault(emptyList())
        if (fetched.isNotEmpty()) {
            writeCache(fetched)
            return fetched
        }
        return cached
    }

    override fun updateServerList(endpoints: List<ServerRecord>) {
        if (endpoints.isNotEmpty()) writeCache(endpoints)
    }

    private fun fetchFromDirectory(): List<ServerRecord> {
        val conn = URL(DIRECTORY_URL).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.setRequestProperty("Accept", "application/json")
            check(conn.responseCode == 200) { "HTTP ${conn.responseCode}" }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val list = JSONObject(body).getJSONObject("response").getJSONArray("serverlist")
            return buildList {
                for (i in 0 until list.length()) {
                    val entry = list.getJSONObject(i)
                    if (entry.optString("type") != "netfilter") continue
                    ServerRecord.tryCreateSocketServer(entry.getString("endpoint"))?.let(::add)
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun readCache(): List<ServerRecord> {
        if (!cacheFile.exists()) return emptyList()
        return runCatching {
            val array = JSONArray(cacheFile.readText())
            buildList {
                for (i in 0 until array.length()) {
                    ServerRecord.tryCreateSocketServer(array.getString(i))?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeCache(endpoints: List<ServerRecord>) {
        runCatching {
            val array = JSONArray()
            endpoints.forEach { array.put("${it.host}:${it.port}") }
            cacheFile.writeText(array.toString())
        }.onFailure { AppLog.w(TAG, "Falha ao gravar cache de CMs: ${it.message}") }
    }

    private companion object {
        const val TAG = "SteamServerList"
        const val DIRECTORY_URL =
            "https://api.steampowered.com/ISteamDirectory/GetCMListForConnect/v1/?cellid=0&cmtype=netfilter"
        const val TIMEOUT_MS = 10_000
        const val CACHE_TTL_MS = 24 * 60 * 60 * 1000L
    }
}
