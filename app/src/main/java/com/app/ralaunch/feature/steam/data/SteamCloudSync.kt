package com.app.ralaunch.feature.steam.data

import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.feature.steam.model.SteamCloudDirection
import com.app.ralaunch.feature.steam.model.SteamCloudResult
import com.app.ralaunch.feature.steam.model.SteamGame
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.steam.handlers.steamcloud.SteamCloud
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.future.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Date
import java.util.zip.ZipInputStream

/**
 * Steam Cloud 存档同步（三方比较：本地 / 云端 / 上次同步快照）。
 *
 * Caminhos na nuvem: Celeste usa `%GameInstall%Saves/0.celeste`; Terraria usa
 * `players/Nome.plr` e `worlds/Mundo.wld`, sem prefixo de raiz. O prefixo `%Root%` é removido e
 * [SteamGame.cloudToLocal] leva o resto para [saveRoot] (`$XDG_DATA_HOME/<jogo>`).
 *
 * Só sincroniza o que [SteamGame.isSave] aceita, e o caminho tem de ficar dentro de [saveRoot].
 * 覆盖本地文件前会先备份到 `<saveRoot>/SteamSyncBackup/<时间戳>/`。
 */
class SteamCloudSync(
    private val cloud: SteamCloud,
    private val game: SteamGame,
    private val clientId: Long,
    private val machineName: String,
    private val saveRoot: File,
    private val stateFile: File
) {
    private val appId = game.appId
    private data class Remote(val full: String, val rel: String, val sha: String, val timestamp: Date)
    private data class Local(val rel: String, val file: File, val sha: String)

    private val mutex = Mutex()

    suspend fun sync(direction: SteamCloudDirection = SteamCloudDirection.AUTO): SteamCloudResult =
        mutex.withLock { withContext(Dispatchers.IO) { runCatching { doSync(direction) }.getOrElse(::failure) } }

    private fun failure(e: Throwable): SteamCloudResult {
        AppLog.e(TAG, "Steam Cloud 同步失败 / Sync failed", e)
        return SteamCloudResult.Failed(e.message ?: e.javaClass.simpleName)
    }

    private suspend fun doSync(direction: SteamCloudDirection): SteamCloudResult {
        val change = cloud.getAppFileListChange(appId, 0L).await()
        val remote = change.files
            .filterNot { it.persistState.name.contains("Deleted", ignoreCase = true) }
            .map { info ->
                val full = change.pathPrefixes.getOrElse(info.pathPrefixIndex) { game.cloudPrefix } + info.filename
                Remote(full, game.cloudToLocal(stripRoot(full)), info.shaFile.hex(), info.timestamp)
            }
            .filter { game.isSave(it.rel) && resolveSafe(it.rel) != null }
            .associateBy { it.rel }

        val local = scanLocal().associateBy { it.rel }
        val base = loadBase()

        val toDownload = mutableListOf<Remote>()
        val toUpload = mutableListOf<Local>()
        var conflict = false

        for (rel in remote.keys + local.keys) {
            val r = remote[rel]
            val l = local[rel]
            val b = base[rel]
            when {
                r != null && l != null && r.sha == l.sha -> Unit
                r != null && l == null -> toDownload += r
                r == null && l != null -> toUpload += l
                r != null && l != null -> {
                    val remoteChanged = r.sha != b
                    val localChanged = l.sha != b
                    when {
                        remoteChanged && !localChanged -> toDownload += r
                        localChanged && !remoteChanged -> toUpload += l
                        else -> when (direction) {
                            SteamCloudDirection.PREFER_LOCAL -> toUpload += l
                            SteamCloudDirection.PREFER_REMOTE -> toDownload += r
                            SteamCloudDirection.AUTO -> conflict = true
                        }
                    }
                }
            }
        }

        if (conflict) {
            val newestLocal = local.values.maxOfOrNull { it.file.lastModified() } ?: 0L
            val newestRemote = remote.values.maxOfOrNull { it.timestamp.time } ?: 0L
            return SteamCloudResult.Conflict(localNewer = newestLocal >= newestRemote)
        }

        // 先下载（失败不影响云端），再上传
        val backupDir = File(saveRoot, "SteamSyncBackup/${System.currentTimeMillis()}")
        // Em paralelo: cada arquivo custa um RPC + uma requisição HTTP, e o Terraria tem um .map
        // por mundo e personagem; em série a sincronia levava minutos.
        parallel(toDownload) { download(it, backupDir) }
        val uploaded = if (toUpload.isNotEmpty()) upload(toUpload, remote) else 0

        // Sem reler/re-hashear todos os saves: o estado final já é conhecido
        val newBase = local.mapValuesTo(HashMap()) { it.value.sha }
        toDownload.forEach { newBase[it.rel] = it.sha }
        saveBase(newBase)
        return SteamCloudResult.Success(toDownload.size, uploaded)
    }

    // ---------------------------------------------------------------- download

    private suspend fun download(remote: Remote, backupDir: File) {
        val info = cloud.clientFileDownload(appId, remote.full).await()
        require(info.urlHost.isNotEmpty()) { "Steam returned no download URL for ${remote.full}" }

        val target = resolveSafe(remote.rel) ?: error("Unsafe path: ${remote.rel}")
        val tmp = File(target.parentFile!!.also { it.mkdirs() }, target.name + ".steamtmp")

        val scheme = if (info.useHttps) "https" else "http"
        val conn = URL("$scheme://${info.urlHost}${info.urlPath}").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            info.requestHeaders.forEach { conn.setRequestProperty(it.name, it.value) }
            conn.setRequestProperty("User-Agent", USER_AGENT)
            check(conn.responseCode in 200..299) { "HTTP ${conn.responseCode} downloading ${remote.rel}" }
            conn.inputStream.use { raw ->
                // fileSize != rawFileSize: 内容是只含一个条目的 zip
                if (info.fileSize != info.rawFileSize) {
                    ZipInputStream(raw).use { zip ->
                        checkNotNull(zip.nextEntry) { "Empty zip for ${remote.rel}" }
                        tmp.outputStream().use { zip.copyTo(it) }
                    }
                } else {
                    tmp.outputStream().use { raw.copyTo(it) }
                }
            }
        } finally {
            conn.disconnect()
        }

        if (sha1(tmp) != remote.sha) {
            tmp.delete()
            error("Checksum mismatch after downloading ${remote.rel}")
        }
        if (target.exists()) {
            target.copyTo(File(backupDir, remote.rel).also { it.parentFile?.mkdirs() }, overwrite = true)
        }
        tmp.setLastModified(remote.timestamp.time)
        check(tmp.renameTo(target) || tmp.copyTo(target, overwrite = true).exists()) { "Cannot write ${target.path}" }
        tmp.delete()
    }

    // ------------------------------------------------------------------ upload

    private suspend fun upload(files: List<Local>, remote: Map<String, Remote>): Int {
        require(clientId != 0L) { "Missing Steam client id; log in with password again" }

        fun fullName(f: Local) = remote[f.rel]?.full ?: (game.cloudPrefix + game.localToCloud(f.rel))

        val batch = cloud.beginAppUploadBatch(
            appId, machineName, files.map(::fullName), emptyList(), clientId, 0L
        ).await()

        val results = parallel(files) { f ->
            try {
                uploadOne(f, fullName(f), batch.batchID)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e(TAG, "上传失败 / Upload failed: ${f.rel}", e)
                false
            }
        }
        val uploaded = results.count { it }
        val ok = uploaded == files.size
        cloud.completeAppUploadBatch(appId, batch.batchID, if (ok) EResult.OK else EResult.Fail).await()
        check(ok) { "Some files failed to upload" }
        return uploaded
    }

    private suspend fun uploadOne(f: Local, fullName: String, batchId: Long) {
        val size = f.file.length().toInt()
        val sha = f.sha.unhex()
        val begin = cloud.beginFileUpload(
            appId = appId, fileSize = size, rawFileSize = size, fileSha = sha,
            timestamp = Date(f.file.lastModified()), filename = fullName,
            canEncrypt = false, uploadBatchId = batchId
        ).await()

        var success = true
        try {
            // blockRequests 为空表示云端已有相同内容
            for (block in begin.blockRequests) {
                val scheme = if (block.useHttps) "https" else "http"
                val conn = URL("$scheme://${block.urlHost}${block.urlPath}").openConnection() as HttpURLConnection
                try {
                    conn.requestMethod = "PUT"
                    conn.doOutput = true
                    conn.connectTimeout = TIMEOUT_MS
                    conn.readTimeout = TIMEOUT_MS
                    block.requestHeaders.forEach { conn.setRequestProperty(it.name, it.value) }
                    conn.setRequestProperty("User-Agent", USER_AGENT)
                    conn.setFixedLengthStreamingMode(block.blockLength)
                    f.file.inputStream().use { input ->
                        input.skip(block.blockOffset)
                        val buf = ByteArray(block.blockLength)
                        var read = 0
                        while (read < buf.size) {
                            val n = input.read(buf, read, buf.size - read)
                            if (n < 0) break
                            read += n
                        }
                        conn.outputStream.use { it.write(buf, 0, read) }
                    }
                    check(conn.responseCode in 200..299) { "HTTP ${conn.responseCode} uploading ${f.rel}" }
                } finally {
                    conn.disconnect()
                }
            }
        } catch (e: Exception) {
            success = false
            throw e
        } finally {
            cloud.commitFileUpload(success, appId, sha, fullName).await()
        }
    }

    // ------------------------------------------------------------------ helpers

    private suspend fun <T, R> parallel(items: List<T>, block: suspend (T) -> R): List<R> {
        if (items.isEmpty()) return emptyList()
        val permits = Semaphore(PARALLEL_TRANSFERS)
        return coroutineScope { items.map { async { permits.withPermit { block(it) } } }.awaitAll() }
    }

    private fun scanLocal(): List<Local> {
        val rootPath = saveRoot.canonicalFile.toPath()
        return game.localSaveDirs.map { File(saveRoot, it) }.filter { it.isDirectory }.flatMap { dir ->
            dir.walkTopDown().filter { it.isFile }.mapNotNull { f ->
                val rel = rootPath.relativize(f.canonicalFile.toPath()).toString().replace(File.separatorChar, '/')
                if (game.isSave(rel)) Local(rel, f, sha1(f)) else null
            }.toList()
        }
    }

    /** 路径必须留在 [saveRoot] 内，防止云端文件名包含 `..`。 */
    private fun resolveSafe(rel: String): File? {
        val f = File(saveRoot, rel).canonicalFile
        return f.takeIf { it.path.startsWith(saveRoot.canonicalPath + File.separator) }
    }

    private fun stripRoot(full: String) = full.replaceFirst(Regex("^%[^%]+%"), "").trimStart('/')

    private fun loadBase(): Map<String, String> = try {
        if (!stateFile.isFile) emptyMap() else {
            val files = JSONObject(stateFile.readText()).getJSONObject("files")
            files.keys().asSequence().associateWith { files.getString(it) }
        }
    } catch (e: Exception) {
        emptyMap()
    }

    private fun saveBase(files: Map<String, String>) {
        stateFile.parentFile?.mkdirs()
        stateFile.writeText(JSONObject().put("version", 1).put("files", JSONObject(files)).toString())
    }

    private fun sha1(file: File): String {
        val md = MessageDigest.getInstance("SHA-1")
        file.inputStream().use { s ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().hex()
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
    private fun String.unhex() = ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private companion object {
        const val TAG = "SteamCloudSync"
        const val TIMEOUT_MS = 30_000
        const val PARALLEL_TRANSFERS = 6
        const val USER_AGENT = "Valve/Steam HTTP Client 1.0"
    }
}
