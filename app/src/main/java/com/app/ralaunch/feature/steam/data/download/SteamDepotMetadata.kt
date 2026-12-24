package com.app.ralaunch.feature.steam.data.download

import `in`.dragonbra.javasteam.enums.EAccountType
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.steam.cdn.Server
import `in`.dragonbra.javasteam.steam.handlers.steamapps.License
import `in`.dragonbra.javasteam.steam.handlers.steamapps.PICSProductInfo
import `in`.dragonbra.javasteam.steam.handlers.steamapps.PICSRequest
import `in`.dragonbra.javasteam.steam.handlers.steamapps.SteamApps
import `in`.dragonbra.javasteam.steam.handlers.steamcontent.SteamContent
import `in`.dragonbra.javasteam.steam.handlers.steamuser.SteamUser
import `in`.dragonbra.javasteam.steam.steamclient.SteamClient
import `in`.dragonbra.javasteam.types.DepotManifest
import `in`.dragonbra.javasteam.types.KeyValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream

@Serializable
private data class DepotConfigJson(
    val installedManifestIDs: Map<Int, Long> = emptyMap()
)

internal data class ResolvedDepot(
    val depotId: Int,
    val containingAppId: Int,
    val manifestId: Long,
    val branch: String,
    val depotKey: ByteArray
)

/**
 * Resolves Steam app/depot metadata, CDN servers, CDN auth tokens, decryption keys,
 * and manifests directly through JavaSteam's SteamClient handlers.
 * Keeps `.DepotDownloader/depot.config` JSON format 100% compatible with [SteamManifestIds].
 */
internal class SteamDepotMetadata(
    private val steamClient: SteamClient,
    private val licenses: List<License>
) {
    private val steamApps = requireNotNull(steamClient.getHandler(SteamApps::class.java))
    private val steamContent = requireNotNull(steamClient.getHandler(SteamContent::class.java))
    private val steamUser = requireNotNull(steamClient.getHandler(SteamUser::class.java))

    private val appTokens = ConcurrentHashMap<Int, Long>()
    private val packageTokens = ConcurrentHashMap<Int, Long>()
    private val appInfo = ConcurrentHashMap<Int, PICSProductInfo>()
    private val packageInfo = ConcurrentHashMap<Int, PICSProductInfo>()
    private val depotKeys = ConcurrentHashMap<Int, ByteArray>()
    private val cdnAuthTokens = ConcurrentHashMap<Pair<Int, String>, CompletableDeferred<String?>>()
    private val packageMutex = Mutex()
    private val configLock = Any()

    init {
        licenses.forEach { license ->
            if (license.accessToken.toULong() > 0UL) {
                packageTokens[license.packageID] = license.accessToken
            }
        }
    }

    suspend fun fetchServers(scope: CoroutineScope, maxNumServers: Int = 64): List<Server> =
        steamContent.getServersForSteamPipe(
            cellId = steamClient.cellID ?: 0,
            maxNumServers = maxNumServers,
            parentScope = scope
        ).await()

    suspend fun resolveWorkshop(appId: Int, manifestId: Long): ResolvedDepot {
        require(manifestId != 0L && manifestId != INVALID_MANIFEST_ID)
        requestAppInfo(appId, force = false)
        val depot = getAppSection(appId, "depots")?.get("workshopdepot")?.value
            ?.toIntOrNull()?.takeIf { it > 0 } ?: appId
        val key = requestDepotKey(depot, appId) ?: throw IOException("Steam denied Workshop depot $depot")
        return ResolvedDepot(depot, appId, manifestId, "public", key)
    }

    suspend fun resolveDepots(
        appId: Int,
        branch: String,
        os: String,
        arch: String,
        language: String
    ): List<ResolvedDepot> {
        requestAppInfo(appId, force = false)

        if (!accountHasAccess(appId, appId)) {
            val steamId = steamUser.steamID
            if (steamId != null && steamId.accountType != EAccountType.AnonUser) {
                val free = runCatching { steamApps.requestFreeLicense(appId).await() }.getOrNull()
                if (free != null && free.grantedApps.contains(appId)) {
                    requestAppInfo(appId, force = true)
                } else {
                    throw IOException("App $appId is not available on this Steam account")
                }
            } else {
                throw IOException("App $appId is not available on this Steam account")
            }
        }

        val depotsSection = getAppSection(appId, "depots")
            ?: throw IOException("No depots metadata found for app $appId")

        val matchedDepotIds = mutableListOf<Int>()
        for (depotSection in depotsSection.children) {
            if (depotSection.children.isEmpty()) continue
            val depotId = depotSection.name?.toIntOrNull() ?: continue
            val cfg = depotSection["config"]
            if (cfg != KeyValue.INVALID) {
                val osList = cfg["oslist"].value
                if (!osList.isNullOrBlank() && os !in osList.split(",")) continue

                val depotArch = cfg["osarch"].value
                if (!depotArch.isNullOrBlank() && depotArch != arch) continue

                val depotLang = cfg["language"].value
                if (!depotLang.isNullOrBlank() && depotLang != language) continue

                if (cfg["lowviolence"].asBoolean()) continue
            }
            matchedDepotIds.add(depotId)
        }

        if (matchedDepotIds.isEmpty()) {
            throw IOException("No matching depots found for app $appId ($os/$arch/$language)")
        }

        val resolved = mutableListOf<ResolvedDepot>()
        for (depotId in matchedDepotIds) {
            if (!accountHasAccess(appId, depotId)) continue
            var targetBranch = branch
            var manifestId = getDepotManifestId(depotId, appId, targetBranch)
            if (manifestId == INVALID_MANIFEST_ID && !targetBranch.equals("public", ignoreCase = true)) {
                targetBranch = "public"
                manifestId = getDepotManifestId(depotId, appId, targetBranch)
            }
            if (manifestId == INVALID_MANIFEST_ID) continue

            val key = requestDepotKey(depotId, appId) ?: continue
            val proxyAppId = getDepotProxyAppId(depotId, appId)
            val common = getAppSection(appId, "common")
            val containingAppId = if (proxyAppId != INVALID_APP_ID && (common == null || !common["FreeToDownload"].asBoolean())) {
                proxyAppId
            } else {
                appId
            }
            resolved.add(ResolvedDepot(depotId, containingAppId, manifestId, targetBranch, key))
        }

        if (resolved.isEmpty()) {
            throw IOException("No downloadable depots available for app $appId on this account")
        }
        return resolved
    }

    suspend fun getOrRequestCdnAuthToken(
        appId: Int,
        depotId: Int,
        host: String,
        scope: CoroutineScope
    ): String? {
        val key = depotId to host
        val existing = cdnAuthTokens[key]
        if (existing != null) return existing.await()

        val deferred = CompletableDeferred<String?>()
        val raced = cdnAuthTokens.putIfAbsent(key, deferred)
        if (raced != null) return raced.await()

        try {
            val result = steamContent.getCDNAuthToken(appId, depotId, host, scope).await()
            val token = if (result.result == EResult.OK) result.token else null
            deferred.complete(token)
            return token
        } catch (e: CancellationException) {
            cdnAuthTokens.remove(key, deferred)
            deferred.cancel(e)
            throw e
        } catch (e: Exception) {
            cdnAuthTokens.remove(key, deferred)
            deferred.complete(null)
            return null
        }
    }

    fun getCachedCdnAuthToken(depotId: Int, host: String): String? {
        val deferred = cdnAuthTokens[depotId to host] ?: return null
        return if (deferred.isCompleted && !deferred.isCancelled) {
            runCatching { deferred.getCompleted() }.getOrNull()
        } else {
            null
        }
    }

    suspend fun loadOrDownloadManifest(
        depot: ResolvedDepot,
        configDir: File,
        serverPool: SteamCdnServerPool,
        httpPool: SteamCdnHttpPool,
        scope: CoroutineScope,
        onStatus: (String) -> Unit
    ): Pair<DepotManifest?, DepotManifest> = withContext(Dispatchers.IO) {
        configDir.mkdirs()
        val ids = loadInstalledManifestIds(configDir)
        val lastManifestId = ids[depot.depotId] ?: INVALID_MANIFEST_ID
        val oldManifest = if (lastManifestId != INVALID_MANIFEST_ID) {
            loadManifestFromDisk(configDir, depot.depotId, lastManifestId)
        } else {
            null
        }

        val newManifest: DepotManifest = if (lastManifestId == depot.manifestId && oldManifest != null) {
            oldManifest
        } else {
            loadManifestFromDisk(configDir, depot.depotId, depot.manifestId)
                ?: downloadManifest(depot, configDir, serverPool, httpPool, scope, onStatus)
        }
        oldManifest to newManifest
    }

    fun markDepotIncomplete(configDir: File, depotId: Int) {
        synchronized(configLock) {
            val ids = loadInstalledManifestIds(configDir)
            ids[depotId] = INVALID_MANIFEST_ID
            saveInstalledManifestIds(configDir, ids)
        }
    }

    fun markDepotInstalled(configDir: File, depotId: Int, manifestId: Long) {
        synchronized(configLock) {
            val ids = loadInstalledManifestIds(configDir)
            ids[depotId] = manifestId
            saveInstalledManifestIds(configDir, ids)
        }
    }

    private suspend fun downloadManifest(
        depot: ResolvedDepot,
        configDir: File,
        serverPool: SteamCdnServerPool,
        httpPool: SteamCdnHttpPool,
        scope: CoroutineScope,
        onStatus: (String) -> Unit
    ): DepotManifest {
        onStatus("Downloading manifest for depot ${depot.depotId}")
        var requestCode = 0UL
        var requestCodeExpiryMs = 0L
        var lastError: Throwable? = null

        for (attempt in 1..12) {
            kotlin.coroutines.coroutineContext.ensureActive()
            val nowMs = System.currentTimeMillis()
            if (requestCode == 0UL || nowMs >= requestCodeExpiryMs) {
                requestCode = steamContent.getManifestRequestCode(
                    depotId = depot.depotId,
                    appId = depot.containingAppId,
                    manifestId = depot.manifestId,
                    branch = depot.branch,
                    branchPasswordHash = null,
                    parentScope = scope
                ).await().toULong()
                requestCodeExpiryMs = nowMs + 5 * 60_000L
                if (requestCode == 0UL) {
                    throw IOException("Empty manifest request code for depot ${depot.depotId}")
                }
            }

            val host = serverPool.acquireHost(activeWindow = 4)
            val startMs = System.currentTimeMillis()
            try {
                val path = "depot/${depot.depotId}/manifest/${depot.manifestId}/5/$requestCode"
                val token = getCachedCdnAuthToken(depot.depotId, host.hostKey)
                val url = SteamCdnUrlBuilder.buildUrl(host.server, path, token, serverPool.proxyServer)
                val body = httpPool.fetchBytes(url, timeoutMs = 30_000L)
                val manifest = ZipInputStream(ByteArrayInputStream(body)).use { zip ->
                    zip.nextEntry ?: throw IOException("Manifest zip has no entry")
                    val raw = zip.readBytes()
                    DepotManifest.deserialize(ByteArrayInputStream(raw)).also {
                        it.decryptFilenames(depot.depotKey)
                    }
                }
                serverPool.recordSuccess(host, System.currentTimeMillis() - startMs)
                saveManifestToDisk(configDir, manifest)
                return manifest
            } catch (e: CancellationException) {
                serverPool.releaseNeutral(host)
                throw e
            } catch (e: SteamHttpException) {
                if (e.statusCode == 403) {
                    serverPool.releaseNeutral(host)
                    getOrRequestCdnAuthToken(depot.containingAppId, depot.depotId, host.hostKey, scope)
                    continue
                }
                serverPool.recordFailure(host, e.statusCode)
                lastError = e
                if (e.statusCode == 401 || e.statusCode == 404) break
            } catch (e: Exception) {
                serverPool.recordFailure(host, null)
                lastError = e
            }
            delay(200L * attempt.coerceAtMost(5))
        }
        throw IOException("Failed to download manifest ${depot.manifestId} for depot ${depot.depotId}: ${lastError?.message}", lastError)
    }

    private suspend fun requestAppInfo(appId: Int, force: Boolean) {
        if (!force && appInfo.containsKey(appId)) return
        val tokens = steamApps.picsGetAccessTokens(appId).await()
        tokens.appTokens.forEach { (id, token) -> appTokens[id] = token }
        val req = PICSRequest(appId).apply {
            appTokens[appId]?.let { accessToken = it }
        }
        val info = steamApps.picsGetProductInfo(req).await()
        info.results.forEach { res ->
            res.apps.forEach { (id, product) -> appInfo[id] = product }
        }
    }

    private suspend fun accountHasAccess(appId: Int, depotId: Int): Boolean {
        val steamId = steamUser.steamID ?: return false
        if (licenses.isEmpty() && steamId.accountType != EAccountType.AnonUser) return false

        val pkgIds = if (steamId.accountType == EAccountType.AnonUser) {
            listOf(17906)
        } else {
            licenses.map { it.packageID }.distinct()
        }
        requestPackageInfo(pkgIds)
        for (pkgId in pkgIds) {
            val pkg = packageInfo[pkgId] ?: continue
            if (pkg.keyValues["appids"].children.any { it.asInteger() == depotId }) return true
            if (pkg.keyValues["depotids"].children.any { it.asInteger() == depotId }) return true
        }
        val common = getAppSection(appId, "common")
        return common != null && common["FreeToDownload"].asBoolean()
    }

    private suspend fun requestPackageInfo(pkgIds: List<Int>) = packageMutex.withLock {
        val missing = pkgIds.filter { !packageInfo.containsKey(it) }
        if (missing.isEmpty()) return@withLock
        val requests = missing.map { id ->
            PICSRequest(id = id).apply {
                packageTokens[id]?.let { accessToken = it }
            }
        }
        val result = steamApps.picsGetProductInfo(emptyList(), requests).await()
        result.results.forEach { res ->
            res.packages.forEach { (id, product) -> packageInfo[id] = product }
        }
    }

    private suspend fun getDepotManifestId(depotId: Int, appId: Int, branch: String): Long {
        val depots = getAppSection(appId, "depots") ?: return INVALID_MANIFEST_ID
        val depotNode = depots[depotId.toString()]
        if (depotNode == KeyValue.INVALID) return INVALID_MANIFEST_ID
        if (depotNode["manifests"] == KeyValue.INVALID && depotNode["depotfromapp"] != KeyValue.INVALID) {
            val otherAppId = depotNode["depotfromapp"].asInteger()
            if (otherAppId == appId) return INVALID_MANIFEST_ID
            requestAppInfo(otherAppId, force = false)
            return getDepotManifestId(depotId, otherAppId, branch)
        }
        return depotNode["manifests"][branch]["gid"].value?.toLongOrNull() ?: INVALID_MANIFEST_ID
    }

    private suspend fun requestDepotKey(depotId: Int, appId: Int): ByteArray? {
        depotKeys[depotId]?.let { return it }
        val result = steamApps.getDepotDecryptionKey(depotId, appId).await()
        if (result.result != EResult.OK) return null
        val key = result.depotKey ?: return null
        depotKeys[depotId] = key
        return key
    }

    private fun getDepotProxyAppId(depotId: Int, appId: Int): Int {
        val depots = getAppSection(appId, "depots") ?: return INVALID_APP_ID
        val depotNode = depots[depotId.toString()]
        if (depotNode == KeyValue.INVALID || depotNode["depotfromapp"] == KeyValue.INVALID) return INVALID_APP_ID
        return depotNode["depotfromapp"].asInteger()
    }

    private fun getAppSection(appId: Int, section: String): KeyValue? {
        val app = appInfo[appId] ?: return null
        return app.keyValues.children.firstOrNull { it.name == section }
    }

    private fun loadManifestFromDisk(configDir: File, depotId: Int, manifestId: Long): DepotManifest? {
        val file = File(configDir, "${depotId}_${manifestId}.manifest")
        val shaFile = File(configDir, "${depotId}_${manifestId}.manifest.sha")
        if (!file.isFile || !shaFile.isFile) return null
        return runCatching {
            val expected = shaFile.readBytes()
            val actual = sha1File(file)
            if (expected.contentEquals(actual)) DepotManifest.loadFromFile(file.absolutePath) else null
        }.getOrNull()
    }

    private fun saveManifestToDisk(configDir: File, manifest: DepotManifest) {
        val target = File(configDir, "${manifest.depotID}_${manifest.manifestGID}.manifest")
        val shaTarget = File(configDir, "${manifest.depotID}_${manifest.manifestGID}.manifest.sha")
        val tmp = File(configDir, "${target.name}.tmp")
        manifest.saveToFile(tmp.absolutePath)
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        shaTarget.writeBytes(sha1File(target))
    }

    private fun sha1File(file: File): ByteArray {
        val digest = MessageDigest.getInstance("SHA-1")
        file.inputStream().use { input ->
            val buf = ByteArray(16_384)
            while (true) {
                val r = input.read(buf)
                if (r <= 0) break
                digest.update(buf, 0, r)
            }
        }
        return digest.digest()
    }

    companion object {
        const val INVALID_APP_ID = Int.MAX_VALUE
        const val INVALID_MANIFEST_ID = Long.MAX_VALUE
        const val CONFIG_DIR = ".DepotDownloader"
        private const val CONFIG_FILE = "depot.config"
        private val configJson = Json {
            prettyPrint = true
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun loadInstalledManifestIds(configDir: File): MutableMap<Int, Long> {
            val file = File(configDir, CONFIG_FILE)
            if (!file.isFile) return mutableMapOf()
            return runCatching {
                configJson.decodeFromString<DepotConfigJson>(file.readText()).installedManifestIDs.toMutableMap()
            }.getOrElse { mutableMapOf() }
        }

        fun saveInstalledManifestIds(configDir: File, ids: Map<Int, Long>) {
            configDir.mkdirs()
            val target = File(configDir, CONFIG_FILE)
            val tmp = File(configDir, "$CONFIG_FILE.tmp")
            tmp.writeText(configJson.encodeToString(DepotConfigJson(ids)))
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }
}
