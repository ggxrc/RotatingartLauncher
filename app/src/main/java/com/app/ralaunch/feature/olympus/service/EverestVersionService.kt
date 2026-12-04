package com.app.ralaunch.feature.olympus.service

import android.content.Context
import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.core.platform.runtime.AssemblyPatcher
import com.app.ralaunch.core.platform.runtime.dotnet.IsolatedDotNetToolService
import com.app.ralaunch.feature.installer.GameExtractorUtils
import com.app.ralaunch.feature.olympus.model.EverestVersion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/**
 * Detects and changes the Everest build of a Celeste install, like Olympus' "Install Everest".
 *
 * Installing a build follows the launcher's Everest installer: extract the `main/` folder of the
 * build artifact over the game, refresh MonoMod and run MiniInstaller (with the launcher's
 * MiniInstaller patch) — in a separate process, see [IsolatedDotNetToolService].
 */
class EverestVersionService(
    private val context: Context,
    private val api: OlympusApiClient
) {

    companion object {
        private const val TAG = "EverestVersionService"
        private const val STATE_FILE = "ral-olympus.json"
        private const val MINIINSTALLER_PATCH_ID = "com.app.ralaunch.everest.miniinstaller.fix"
        private val LOG_VERSION_REGEX = Regex("""\[Everest: (\d+)(?:-([A-Za-z0-9]+))?""")
    }

    @Serializable
    private data class OlympusState(
        val everestVersion: Int? = null,
        val everestBranch: String? = null,
        val installedAt: Long = 0L
    )

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    suspend fun fetchVersions(): List<EverestVersion> =
        api.fetchEverestVersions().filter { it.isNative }

    /**
     * The installed Everest build number, from the build Olympus installed last or, if the game
     * ran since, from the version Everest logged in `log.txt`. Null when it cannot be told.
     */
    suspend fun detectInstalledVersion(gameDir: File): Int? = withContext(Dispatchers.IO) {
        val stateFile = File(gameDir, STATE_FILE)
        val state = stateFile.takeIf { it.isFile }
            ?.let { runCatching { json.decodeFromString<OlympusState>(it.readText()) }.getOrNull() }
        val logFile = File(gameDir, "log.txt")
        val logged = logFile.takeIf { it.isFile }?.let { file ->
            file.bufferedReader().useLines { lines ->
                lines.take(200).firstNotNullOfOrNull { LOG_VERSION_REGEX.find(it)?.groupValues?.get(1)?.toIntOrNull() }
            }
        }
        when {
            state?.everestVersion != null && (logged == null || stateFile.lastModified() >= logFile.lastModified()) ->
                state.everestVersion
            else -> logged ?: state?.everestVersion
        }
    }

    suspend fun install(
        gameDir: File,
        version: EverestVersion,
        onProgress: (String, Float?) -> Unit
    ) {
        val cacheDir = File(context.cacheDir, "olympus").apply { mkdirs() }
        val archive = File(cacheDir, "everest-${version.version}.zip")
        try {
            onProgress("download", null)
            api.download(listOf(version.mainDownload), archive) { done, total ->
                val size = if (total > 0) total else version.mainFileSize
                onProgress("download", if (size > 0) (done.toFloat() / size).coerceIn(0f, 1f) else null)
            }

            withContext(Dispatchers.IO) {
                ZipFile(archive).use { zip ->
                    if (zip.getEntry("main/everest-lib") == null && zip.getEntry("main/MiniInstaller.dll") == null) {
                        throw IOException("Downloaded Everest build is not a valid 'main' artifact")
                    }
                }
            }

            onProgress("extract", 0f)
            val extracted = GameExtractorUtils.extractZip(
                zipFile = archive,
                outputDir = gameDir,
                progressCallback = { _, progress -> onProgress("extract", progress) },
                sourcePrefix = "main"
            )
            if (extracted is GameExtractorUtils.ExtractResult.Error) throw IOException(extracted.message)

            onProgress("monomod", null)
            withContext(Dispatchers.IO) {
                if (!AssemblyPatcher.extractMonoMod(context) ||
                    AssemblyPatcher.applyMonoModPatches(context, gameDir.absolutePath, true) < 0
                ) {
                    AppLog.w(TAG, "MonoMod refresh failed; continuing with the build's MonoMod")
                }
            }

            onProgress("miniinstaller", null)
            val exitCode = IsolatedDotNetToolService.run(
                context = context,
                assemblyPath = File(gameDir, "MiniInstaller.dll").absolutePath,
                patchIds = listOf(MINIINSTALLER_PATCH_ID)
            )
            withContext(Dispatchers.IO) {
                // Same launch flags as the launcher's Everest installer.
                File(gameDir, "everest-launch.txt")
                    .writeText("# Splash screen disabled by Rotating Art Launcher\n--disable-splash\n")
                File(gameDir, "EverestXDGFlag").takeIf { !it.exists() }?.writeText("")
            }
            if (exitCode != 0) {
                throw IOException("MiniInstaller exit code $exitCode\n${miniInstallerLogTail(gameDir)}")
            }

            withContext(Dispatchers.IO) {
                File(gameDir, STATE_FILE).writeText(
                    json.encodeToString(
                        OlympusState.serializer(),
                        OlympusState(version.version, version.branch, System.currentTimeMillis())
                    )
                )
            }
        } finally {
            withContext(Dispatchers.IO) { archive.delete() }
        }
    }

    private fun miniInstallerLogTail(gameDir: File): String {
        val log = File(gameDir, "miniinstaller-log.txt").takeIf { it.isFile } ?: return ""
        return runCatching {
            val bytes = log.readBytes()
            // MiniInstaller writes UTF-16LE with BOM on some builds.
            val text = if (bytes.size > 1 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
                String(bytes, Charsets.UTF_16LE)
            } else String(bytes)
            text.lines().filter { it.isNotBlank() }.takeLast(8).joinToString("\n")
        }.getOrDefault("")
    }
}
