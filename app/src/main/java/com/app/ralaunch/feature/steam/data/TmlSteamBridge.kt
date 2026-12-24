package com.app.ralaunch.feature.steam.data

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Process
import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.core.model.GameItem
import com.app.ralaunch.feature.main.data.PlaytimeStore
import com.app.ralaunch.feature.steam.model.SteamGame
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import org.json.JSONObject
import java.io.DataInputStream
import java.io.File
import java.util.UUID

/** One same-UID endpoint per tML launch. Only the launcher holds the logged-in Steam client. */
class TmlSteamBridge(
    private val session: SteamSession,
    private val workshop: SteamWorkshop,
    private val sync: SteamAutoSyncCoordinator,
    private val playtime: PlaytimeStore
) {
    private var server: LocalServerSocket? = null
    private var worker: Job? = null
    private var playing: Pair<String, Long>? = null

    suspend fun start(game: GameItem, scope: CoroutineScope): String? {
        if (game.gameId != "tModLoader" || !sync.hasSavedSession()) return null
        val exe = game.gameExePathFull?.let(::File) ?: return null
        if (!exe.name.equals("tModLoader.dll", true)) return null
        val dir = exe.parentFile ?: return null
        return try {
            val account = withTimeoutOrNull(15_000) {
                if (!sync.ensureLoggedIn()) return@withTimeoutOrNull null
                session.accountId.takeIf { it > 0 }
            } ?: return null
            val licensed = withContext(Dispatchers.IO) {
                val terraria = dir.resolve("../Terraria")
                val manifest = SteamManifestIds.readInstalledManifestIds(terraria)[105602]
                if (manifest == null || manifest == Long.MAX_VALUE || !terraria.resolve("Terraria.exe").isFile) {
                    false
                } else {
                    val owned = withTimeoutOrNull(10_000) { session.fetchSteamPlaytime() }.orEmpty()
                    owned[SteamWorkshop.APP_ID]?.let {
                        playtime.updateSteamPlaytime(game.id, it.totalMs, it.lastPlayedAtMs)
                    }
                    SteamGame.TERRARIA.appId in owned
                }
            }
            check(session.accountId == account && session.isLoggedIn)
            val name = "ral-tml-${UUID.randomUUID()}"
            val socket = LocalServerSocket(name)
            server = socket
            val limit = Semaphore(4)
            worker = scope.launch(Dispatchers.IO) {
                try {
                    while (isActive) {
                        limit.acquire()
                        val client = socket.accept()
                        if (client.peerCredentials.uid != Process.myUid()) {
                            limit.release()
                            client.close()
                            continue
                        }
                        launch {
                            try {
                                client.use { respond(it, account, dir, licensed) }
                            } catch (e: Exception) {
                                AppLog.w("TmlSteam", "Workshop request failed: ${e.javaClass.simpleName}")
                            } finally {
                                limit.release()
                            }
                        }
                    }
                } catch (e: java.io.IOException) {
                    if (isActive) AppLog.w("TmlSteam", "Workshop server stopped")
                } finally {
                    socket.close()
                }
            }
            if (licensed) {
                playing = game.id to account
                session.setPlaying(SteamWorkshop.APP_ID)
            }
            name
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("TmlSteam", "Launching offline: ${e.javaClass.simpleName}")
            null
        }
    }

    suspend fun stop() {
        worker?.cancel()
        worker = null
        server?.let { runCatching { it.close() } }
        server = null
        val (id, account) = playing ?: return
        playing = null
        if (session.accountId != account) return
        session.setPlaying(null)
        runCatching {
            val stats = session.fetchSteamPlaytime()[SteamWorkshop.APP_ID] ?: return
            if (session.accountId == account) withContext(Dispatchers.IO) {
                playtime.updateSteamPlaytime(id, stats.totalMs, stats.lastPlayedAtMs)
            }
        }
    }

    private suspend fun respond(client: LocalSocket, account: Long, dir: File, licensed: Boolean) {
        client.soTimeout = 5000
        val input = DataInputStream(client.inputStream)
        val size = input.readInt()
        require(size in 1..16384)
        val request = JSONObject(ByteArray(size).also(input::readFully).toString(Charsets.UTF_8))
        check(session.accountId == account && session.isLoggedIn)
        val op = request.getString("op")
        AppLog.d("TmlSteam", "Workshop request: $op")
        val result = withTimeout(if (op == "download") 1_800_000L else 30_000L) {
            val api = workshop.service(account)
            when (op) {
                "identity" -> (if (licensed) session.steamId64 else 0L).toString().toByteArray()
                "search" -> {
                    val tags = request.getJSONArray("tags")
                    workshop.query(api, request.getString("search"), request.getInt("page"), 50,
                        request.getInt("sort"), List(tags.length()) { tags.getString(it) },
                        request.optString("cursor"), request.optString("name"), request.optInt("days", 7)
                    ).toByteArray()
                }
                "details" -> {
                    val ids = request.getJSONArray("ids")
                    workshop.details(api, List(ids.length()) { ids.getLong(it) }).toByteArray()
                }
                "subscriptions" -> {
                    val ids = mutableSetOf<Long>()
                    var page = 1
                    do {
                        val response = workshop.subscriptions(api, page++)
                        val files = response.publishedfiledetailsList
                        files.filter { it.consumerAppid == SteamWorkshop.APP_ID }.forEach { ids.add(it.publishedfileid) }
                    } while (files.isNotEmpty() && ids.size < response.total && page <= 200)
                    ids.joinToString(",").toByteArray()
                }
                "download", "subscribe", "unsubscribe" -> {
                    val id = request.getLong("id")
                    val mod = workshop.resolveMod(id, account)
                    if (op == "download") {
                        val target = dir.resolve("steamapps/workshop/.ral_dl/$id")
                        require(target.canonicalFile.startsWith(dir.canonicalFile))
                        AppLog.i("TmlSteam", "Downloading Workshop item $id")
                        workshop.download(mod, target) {}
                        AppLog.i("TmlSteam", "Downloaded Workshop item $id")
                    } else {
                        workshop.subscribe(mod, op == "subscribe")
                    }
                    byteArrayOf()
                }
                else -> error("Unsupported Workshop operation")
            }
        }
        client.outputStream.write(1)
        client.outputStream.write(result)
    }

    companion object {
        const val EXTRA = "RAL_TML_WORKSHOP"

        // The game Activity can also be started by external callers. Validate the peer before trusting it.
        fun identity(name: String): Long? = runCatching {
            LocalSocket().use { client ->
                client.connect(LocalSocketAddress(name))
                check(client.peerCredentials.uid == Process.myUid())
                client.soTimeout = 3000
                val data = """{"op":"identity"}""".toByteArray()
                java.io.DataOutputStream(client.outputStream).apply { writeInt(data.size); write(data) }
                check(client.inputStream.read() == 1)
                client.inputStream.bufferedReader().readText().toLong()
            }
        }.getOrNull()
    }
}
