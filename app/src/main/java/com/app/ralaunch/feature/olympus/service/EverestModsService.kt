package com.app.ralaunch.feature.olympus.service

import android.os.Environment
import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.core.platform.runtime.GameLauncher
import com.app.ralaunch.feature.olympus.model.EverestModule
import com.app.ralaunch.feature.olympus.model.InstalledMod
import com.app.ralaunch.feature.olympus.model.ModUpdateEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/**
 * Manages the Everest `Mods` folder of one Celeste install, like Olympus' "Manage installed mods":
 * listing (zip + folder mods with their everest.yaml), enabling/disabling through
 * `Mods/blacklist.txt`, deleting, installing with dependency resolution and updating from
 * the Everest update database.
 */
class EverestModsService(private val api: OlympusApiClient) {

    companion object {
        private const val TAG = "EverestModsService"
        private const val BLACKLIST = "blacklist.txt"

        /** Names provided by Everest itself, never downloaded as dependencies. */
        private val BUILT_IN = setOf("Everest", "EverestCore", "Celeste")
        private val YAML_NAMES = listOf("everest.yaml", "everest.yml")

        /**
         * The Mods folder Everest really loads for [gameDir]. With `EverestXDGFlag` (always written
         * by the launcher's Everest install) Everest keeps its data in `$XDG_DATA_HOME/Everest`, and
         * the launcher points XDG_DATA_HOME at its shared data folder (see GameLauncher) unless the
         * game's env vars override it.
         */
        fun resolveModsDir(gameDir: File, xdgDataHomeOverride: String? = null): File {
            if (!File(gameDir, "EverestXDGFlag").exists()) return File(gameDir, "Mods")
            val dataHome = xdgDataHomeOverride
                ?.takeIf { it.isNotBlank() && !it.contains('$') }
                ?.let(::File)
                ?: File(Environment.getExternalStorageDirectory(), GameLauncher.DEFAULT_DATA_DIR_NAME)
                    .takeIf { it.isDirectory || it.mkdirs() }
                ?: gameDir
            return File(File(dataHome, "Everest"), "Mods")
        }
    }

    @Volatile
    private var cachedDatabase: Pair<Long, Map<String, ModUpdateEntry>>? = null


    // ==================== Listing ====================

    suspend fun listInstalledMods(modsDir: File): List<InstalledMod> = withContext(Dispatchers.IO) {
        val mods = modsDir.apply { mkdirs() }
        val blacklist = readBlacklist(mods)
        mods.listFiles().orEmpty()
            .filter { file ->
                when {
                    file.name.startsWith(".") -> false
                    file.isDirectory -> file.name != "Cache"
                    else -> file.extension.equals("zip", ignoreCase = true)
                }
            }
            .map { file ->
                InstalledMod(
                    fileName = file.name,
                    path = file.absolutePath,
                    isDirectory = file.isDirectory,
                    sizeBytes = if (file.isDirectory) 0L else file.length(),
                    enabled = file.name !in blacklist,
                    modules = readModules(file)
                )
            }
            .sortedBy { it.displayName.lowercase() }
    }

    fun readModules(file: File): List<EverestModule> = try {
        if (file.isDirectory) {
            YAML_NAMES.map { File(file, it) }.firstOrNull { it.isFile }
                ?.let { EverestYaml.parseModules(it.readText()) }
                .orEmpty()
        } else {
            ZipFile(file).use { zip ->
                val entry = YAML_NAMES.firstNotNullOfOrNull { zip.getEntry(it) }
                entry?.let { zip.getInputStream(it).bufferedReader().use { r -> EverestYaml.parseModules(r.readText()) } }
                    .orEmpty()
            }
        }
    } catch (e: Exception) {
        AppLog.w(TAG, "Cannot read everest.yaml of ${file.name}: ${e.message}")
        emptyList()
    }

    // ==================== Enable / disable / delete ====================

    suspend fun setEnabled(modsDir: File, fileName: String, enabled: Boolean) =
        setEnabledBatch(modsDir, mapOf(fileName to enabled))

    /** Applies enable/disable for several files with a single blacklist rewrite. */
    suspend fun setEnabledBatch(modsDir: File, changes: Map<String, Boolean>) = withContext(Dispatchers.IO) {
        if (changes.isEmpty()) return@withContext
        val mods = modsDir.apply { mkdirs() }
        val file = File(mods, BLACKLIST)
        val lines = if (file.isFile) file.readLines().toMutableList() else mutableListOf(
            "# This is the blacklist. Lines starting with # are ignored.",
            "# Mods listed here are not loaded by Everest (managed by Olympus in RA Launcher)."
        )
        lines.removeAll { it.trim() in changes }
        changes.forEach { (fileName, enabled) -> if (!enabled) lines.add(fileName) }
        file.writeText(lines.joinToString("\n", postfix = "\n"))
    }

    suspend fun deleteMod(modsDir: File, fileName: String) = withContext(Dispatchers.IO) {
        val target = File(modsDir, fileName)
        require(target.canonicalFile.parentFile == modsDir.canonicalFile) { "Invalid mod path" }
        if (target.exists() && !target.deleteRecursively()) throw IOException("Cannot delete $fileName")
        setEnabled(modsDir, fileName, enabled = true) // drop stale blacklist entry
    }

    private fun readBlacklist(mods: File): Set<String> {
        val file = File(mods, BLACKLIST)
        if (!file.isFile) return emptySet()
        return file.readLines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toSet()
    }

    // ==================== Update database ====================

    suspend fun updateDatabase(forceRefresh: Boolean = false): Map<String, ModUpdateEntry> {
        val cached = cachedDatabase
        if (!forceRefresh && cached != null && System.currentTimeMillis() - cached.first < 10 * 60_000) {
            return cached.second
        }
        val fresh = api.fetchUpdateDatabase()
        cachedDatabase = System.currentTimeMillis() to fresh
        return fresh
    }

    /** Returns [mods] with [InstalledMod.update] set where the database has a newer version. */
    suspend fun checkUpdates(mods: List<InstalledMod>, forceRefresh: Boolean): List<InstalledMod> {
        val database = updateDatabase(forceRefresh)
        return mods.map { mod ->
            if (mod.isDirectory) return@map mod // folder mods are dev copies, Olympus does not update them
            val module = mod.modules.firstOrNull() ?: return@map mod
            val entry = database[module.name] ?: return@map mod
            if (EverestVersions.compare(entry.version, module.version) > 0) mod.copy(update = entry) else mod
        }
    }

    suspend fun applyUpdate(
        modsDir: File,
        mod: InstalledMod,
        onProgress: (String, Float?) -> Unit
    ) {
        val entry = mod.update ?: return
        val target = File(modsDir, mod.fileName)
        downloadVerified(entry.name, api.downloadUrlsFor(entry.url, entry.mirrorName), target, onProgress)
        installMissingDependencies(modsDir, readModules(target), onProgress)
    }

    // ==================== Install ====================

    /**
     * Installs a mod archive downloaded from [urls] as `Mods/[fileName]` and then
     * downloads every missing or outdated dependency (recursively) from the update database.
     * @return names of the dependencies that were installed or updated.
     */
    suspend fun installMod(
        modsDir: File,
        displayName: String,
        fileName: String,
        urls: List<String>,
        onProgress: (String, Float?) -> Unit
    ): List<String> {
        val target = File(modsDir, sanitizeFileName(fileName))
        downloadVerified(displayName, urls, target, onProgress)
        val modules = readModules(target)
        if (modules.isNotEmpty()) {
            // Reinstalling a mod under a new file name would make Everest see it twice.
            removeOtherCopies(modsDir, target, modules.map { it.name }.toSet())
        }
        return installMissingDependencies(modsDir, modules, onProgress)
    }

    private suspend fun installMissingDependencies(
        modsDir: File,
        rootModules: List<EverestModule>,
        onProgress: (String, Float?) -> Unit
    ): List<String> {
        val installedNow = mutableListOf<String>()
        val pending = ArrayDeque(rootModules.flatMap { it.dependencies })
        val visited = mutableSetOf<String>()
        var database: Map<String, ModUpdateEntry>? = null

        while (pending.isNotEmpty()) {
            val dependency = pending.removeFirst()
            if (dependency.name in BUILT_IN || !visited.add(dependency.name)) continue

            val installed = withContext(Dispatchers.IO) { listInstalledMods(modsDir) }
            val existing = installed.firstOrNull { mod -> mod.modules.any { it.name == dependency.name } }
            val existingVersion = existing?.modules?.first { it.name == dependency.name }?.version
            if (existing != null) {
                if (!existing.enabled) setEnabled(modsDir, existing.fileName, true)
                if (existingVersion != null && EverestVersions.compare(existingVersion, dependency.version) >= 0) {
                    pending.addAll(existing.modules.flatMap { it.dependencies })
                    continue
                }
                if (existing.isDirectory) continue // never overwrite a folder mod
            }

            val db = database ?: updateDatabase().also { database = it }
            val entry = db[dependency.name]
            if (entry == null) {
                AppLog.w(TAG, "Dependency ${dependency.name} is not in the update database")
                continue
            }
            val target = existing?.let { File(it.path) }
                ?: File(modsDir, sanitizeFileName("${dependency.name}.zip"))
            downloadVerified(dependency.name, api.downloadUrlsFor(entry.url, entry.mirrorName), target, onProgress)
            installedNow += dependency.name
            pending.addAll(readModules(target).flatMap { it.dependencies })
        }
        return installedNow
    }

    private fun removeOtherCopies(modsDir: File, keep: File, names: Set<String>) {
        modsDir.listFiles().orEmpty()
            .filter { it != keep && it.isFile && it.extension.equals("zip", true) }
            .filter { other -> readModules(other).any { it.name in names } }
            .forEach { other ->
                AppLog.i(TAG, "Removing duplicate copy ${other.name} of ${names.joinToString()}")
                other.delete()
            }
    }

    private suspend fun downloadVerified(
        name: String,
        urls: List<String>,
        target: File,
        onProgress: (String, Float?) -> Unit
    ) {
        onProgress(name, null)
        val temp = File(target.parentFile, ".${target.name}.download")
        try {
            api.download(urls, temp) { done, total ->
                onProgress(name, if (total > 0) done.toFloat() / total else null)
            }
        } catch (e: Exception) {
            // Cancelled or failed: never leave partial files in the Mods folder.
            withContext(NonCancellable + Dispatchers.IO) {
                temp.delete()
                File(temp.parentFile, temp.name + ".part").delete()
            }
            throw e
        }
        withContext(Dispatchers.IO) {
            try {
                ZipFile(temp).close()
            } catch (e: Exception) {
                temp.delete()
                throw IOException("Downloaded file for $name is not a valid zip", e)
            }
            if (target.exists() && !target.delete()) throw IOException("Cannot replace ${target.name}")
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
        }
    }

    private fun sanitizeFileName(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "mod.zip" }
        return if (cleaned.endsWith(".zip", ignoreCase = true)) cleaned else "$cleaned.zip"
    }
}
