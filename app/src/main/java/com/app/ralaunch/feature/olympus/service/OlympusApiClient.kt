package com.app.ralaunch.feature.olympus.service

import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.feature.olympus.model.EverestVersion
import com.app.ralaunch.feature.olympus.model.GameBananaCategory
import com.app.ralaunch.feature.olympus.model.GameBananaFile
import com.app.ralaunch.feature.olympus.model.GameBananaMod
import com.app.ralaunch.feature.olympus.model.GameBananaSort
import com.app.ralaunch.feature.olympus.model.ModUpdateEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.coroutineContext

/**
 * HTTP client for the public services Olympus itself talks to:
 * - Everest updater (`everestupdater.txt` -> everest-versions)
 * - maddie480's GameBanana proxy (list / search / categories)
 * - the Everest update database (`everest_update.yaml`)
 * - GameBanana downloads with the 0x0a.de mirror as fallback
 */
class OlympusApiClient {

    companion object {
        private const val TAG = "OlympusApiClient"
        private const val USER_AGENT = "RotatingArtLauncher-Olympus/1.0"
        private const val EVEREST_UPDATER_URL = "https://everestapi.github.io/everestupdater.txt"
        private const val EVEREST_VERSIONS_FALLBACK = "https://maddie480.ovh/celeste/everest-versions"
        private const val MADDIE_BASE = "https://maddie480.ovh/celeste"
        private const val UPDATE_DATABASE_URL = "$MADDIE_BASE/everest_update.yaml"
        private const val UPDATE_DATABASE_MIRROR = "https://everestapi.github.io/updatermirror/everest_update.yaml"
        private const val BANANA_MIRROR = "https://celestemodupdater.0x0a.de/banana-mirror/"
        private const val CONNECT_TIMEOUT_MS = 20_000
        private const val READ_TIMEOUT_MS = 60_000
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    // ==================== Everest ====================

    suspend fun fetchEverestVersions(): List<EverestVersion> = withContext(Dispatchers.IO) {
        val base = runCatching { getText(EVEREST_UPDATER_URL).trim() }
            .getOrNull()
            // Só aceita base https: uma base http cairia no open() e quebraria
            // a listagem inteira, em vez de usar o fallback https abaixo.
            ?.takeIf { it.startsWith("https://") }
            ?: EVEREST_VERSIONS_FALLBACK
        val separator = if (base.contains('?')) "&" else "?"
        val body = getText("$base${separator}supportsNativeBuilds=true")
        json.parseToJsonElement(body).jsonArray.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val version = obj.int("version") ?: return@mapNotNull null
            val download = obj.string("mainDownload") ?: return@mapNotNull null
            EverestVersion(
                version = version,
                branch = obj.string("branch") ?: "",
                date = obj.string("date") ?: "",
                author = obj.string("author") ?: "",
                description = obj.string("description") ?: "",
                mainDownload = download,
                mainFileSize = obj.long("mainFileSize") ?: 0L,
                isNative = obj.bool("isNative") ?: false
            )
        }.sortedByDescending { it.version }
    }

    // ==================== GameBanana ====================

    suspend fun fetchMods(
        sort: GameBananaSort,
        categoryId: String?,
        page: Int
    ): List<GameBananaMod> = withContext(Dispatchers.IO) {
        val url = buildString {
            append("$MADDIE_BASE/gamebanana-list?sort=").append(sort.apiValue)
            if (!categoryId.isNullOrBlank()) append("&category=").append(encode(categoryId))
            append("&page=").append(page).append("&full=true")
        }
        parseMods(getText(url))
    }

    suspend fun searchMods(query: String): List<GameBananaMod> = withContext(Dispatchers.IO) {
        parseMods(getText("$MADDIE_BASE/gamebanana-search?q=${encode(query)}&full=true"))
    }

    suspend fun fetchCategories(): List<GameBananaCategory> = withContext(Dispatchers.IO) {
        val root = EverestYaml.load(getText("$MADDIE_BASE/gamebanana-categories?version=3"))
        (root as? List<*>).orEmpty().mapNotNull { item ->
            val map = item as? Map<*, *> ?: return@mapNotNull null
            val name = map["formatted"]?.toString() ?: return@mapNotNull null
            GameBananaCategory(
                id = map["categoryid"]?.toString(),
                name = name,
                count = map["count"]?.toString()?.toIntOrNull() ?: 0
            )
        }
    }

    private fun parseMods(body: String): List<GameBananaMod> =
        json.parseToJsonElement(body).jsonArray.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val files = (obj["Files"] as? JsonArray).orEmpty().mapNotNull { fileElement ->
                val file = fileElement as? JsonObject ?: return@mapNotNull null
                GameBananaFile(
                    name = file.string("Name") ?: return@mapNotNull null,
                    url = file.string("URL") ?: return@mapNotNull null,
                    mirrorName = file.string("MirrorName"),
                    description = file.string("Description") ?: "",
                    size = file.long("Size") ?: 0L,
                    downloads = file.int("Downloads") ?: 0,
                    hasEverestYaml = file.bool("HasEverestYaml") ?: false,
                    isLatestVersion = file.bool("IsLatestVersion") ?: false,
                    createdDate = file.long("CreatedDate") ?: 0L
                )
            }
            val category = (obj["Category"] as? JsonObject)?.string("Name")
                ?: obj.string("CategoryName") ?: ""
            val mirrored = (obj["MirroredScreenshots"] as? JsonArray).orEmpty()
                .mapNotNull { it.jsonPrimitive.contentOrNull }
            val original = (obj["Screenshots"] as? JsonArray).orEmpty()
                .mapNotNull { it.jsonPrimitive.contentOrNull }
            GameBananaMod(
                name = obj.string("Name") ?: return@mapNotNull null,
                author = obj.string("Author") ?: "",
                pageUrl = obj.string("PageURL") ?: "",
                category = category,
                description = obj.string("Description") ?: "",
                text = obj.string("Text") ?: "",
                likes = obj.int("Likes") ?: 0,
                views = obj.int("Views") ?: 0,
                downloads = obj.int("Downloads") ?: 0,
                updatedDate = obj.long("UpdatedDate") ?: 0L,
                screenshots = original.ifEmpty { mirrored },
                files = files
            )
        }

    // ==================== Update database ====================

    suspend fun fetchUpdateDatabase(): Map<String, ModUpdateEntry> = withContext(Dispatchers.IO) {
        val body = runCatching { getText(UPDATE_DATABASE_URL) }
            .getOrElse {
                AppLog.w(TAG, "Primary update database failed, trying mirror: ${it.message}")
                getText(UPDATE_DATABASE_MIRROR)
            }
        val root = EverestYaml.load(body) as? Map<*, *> ?: return@withContext emptyMap()
        root.entries.mapNotNull { (key, value) ->
            val name = key?.toString() ?: return@mapNotNull null
            val map = value as? Map<*, *> ?: return@mapNotNull null
            val url = map["URL"]?.toString() ?: return@mapNotNull null
            name to ModUpdateEntry(
                name = name,
                version = map["Version"]?.toString() ?: "0.0.0",
                url = url,
                mirrorName = map["MirrorName"]?.toString(),
                size = map["Size"]?.toString()?.toLongOrNull() ?: 0L,
                xxHash = (map["xxHash"] as? List<*>).orEmpty().map { it.toString() },
                gameBananaId = map["GameBananaId"]?.toString()?.toIntOrNull()
            )
        }.toMap()
    }

    // ==================== Downloads ====================

    /** Candidate URLs for a GameBanana file: the original first, then the mirror. */
    fun downloadUrlsFor(url: String, mirrorName: String?): List<String> = buildList {
        add(url)
        val mirrorId = mirrorName?.takeIf { it.isNotBlank() }
            ?: url.substringAfterLast("/mmdl/", "").takeIf { it.isNotBlank() && it.all(Char::isDigit) }
        if (mirrorId != null) add("$BANANA_MIRROR$mirrorId.zip")
    }

    /**
     * Downloads the first URL that works into [destination] (written via a `.part` file).
     * [onProgress] receives (downloadedBytes, totalBytes or -1).
     */
    suspend fun download(
        urls: List<String>,
        destination: File,
        onProgress: (Long, Long) -> Unit
    ) = withContext(Dispatchers.IO) {
        var lastError: Exception? = null
        for (url in urls) {
            try {
                downloadSingle(url, destination, onProgress)
                return@withContext
            } catch (e: IOException) {
                AppLog.w(TAG, "Download failed from $url: ${e.message}")
                lastError = e
            }
        }
        throw lastError ?: IOException("No download URL")
    }

    private suspend fun downloadSingle(url: String, destination: File, onProgress: (Long, Long) -> Unit) {
        val connection = open(url)
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("HTTP $code for $url")
            val total = connection.contentLengthLong
            destination.parentFile?.mkdirs()
            val part = File(destination.parentFile, destination.name + ".part")
            part.delete()
            var downloaded = 0L
            var lastReport = 0L
            connection.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (downloaded - lastReport >= 256 * 1024) {
                            lastReport = downloaded
                            onProgress(downloaded, total)
                        }
                    }
                }
            }
            if (total > 0 && downloaded != total) {
                part.delete()
                throw IOException("Incomplete download ($downloaded / $total bytes)")
            }
            onProgress(downloaded, total)
            if (destination.exists() && !destination.delete()) {
                throw IOException("Cannot replace ${destination.name}")
            }
            if (!part.renameTo(destination)) {
                part.copyTo(destination, overwrite = true)
                part.delete()
            }
        } finally {
            connection.disconnect()
        }
    }

    // ==================== HTTP helpers ====================

    private fun getText(url: String): String {
        val connection = open(url)
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("HTTP $code for $url")
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    /** Opens a connection following redirects across hosts (GameBanana and Azure redirect to CDNs). */
    private fun open(url: String): HttpURLConnection {
        var current = url
        repeat(8) {
            // O zip do Everest vira patch executável: nunca aceitar downgrade
            // para http, nem na URL inicial nem em nenhum redirect.
            if (URL(current).protocol != "https") {
                throw IOException("Refusing non-HTTPS URL: $current")
            }
            val connection = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", USER_AGENT)
            }
            val code = connection.responseCode
            if (code in 300..399) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) throw IOException("Redirect without Location from $current")
                current = URL(URL(current), location).toString()
            } else {
                return connection
            }
        }
        throw IOException("Too many redirects for $url")
    }

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.let { it.longOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toLong() }

    private fun JsonObject.int(key: String): Int? = long(key)?.toInt()

    private fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull
}
