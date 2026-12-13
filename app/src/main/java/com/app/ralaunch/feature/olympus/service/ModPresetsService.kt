package com.app.ralaunch.feature.olympus.service

import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.feature.olympus.model.ModPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * CRUD for mod presets in `Mods/mod-presets.json`, next to the mods and the
 * blacklist: presets survive reinstalling the app and follow the real Mods
 * folder (XDG or game folder) automatically. The listing in
 * [EverestModsService.listInstalledMods] ignores non-zip files, so the JSON
 * never shows up as a mod.
 *
 * Stateless like [EverestModsService]: every call takes the mods folder.
 * A missing or corrupt file reads as an empty list, never a crash.
 */
class ModPresetsService {

    @Serializable
    private data class PresetsFile(
        val version: Int = 1,
        val presets: List<ModPreset> = emptyList()
    )

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    suspend fun listPresets(modsDir: File): List<ModPreset> = withContext(Dispatchers.IO) {
        read(modsDir)
    }

    /** Inserts or replaces [preset] by id. */
    suspend fun savePreset(modsDir: File, preset: ModPreset) = withContext(Dispatchers.IO) {
        val presets = read(modsDir).toMutableList()
        val index = presets.indexOfFirst { it.id == preset.id }
        if (index >= 0) presets[index] = preset else presets += preset
        write(modsDir, presets)
    }

    suspend fun deletePreset(modsDir: File, id: String) = withContext(Dispatchers.IO) {
        write(modsDir, read(modsDir).filter { it.id != id })
    }

    private fun read(modsDir: File): List<ModPreset> {
        val file = File(modsDir, PRESETS_FILE_NAME)
        if (!file.isFile) return emptyList()
        return runCatching {
            json.decodeFromString<PresetsFile>(file.readText(Charsets.UTF_8)).presets
        }.onFailure { AppLog.w(TAG, "Discarding unreadable mod presets file", it) }
            .getOrDefault(emptyList())
    }

    private fun write(modsDir: File, presets: List<ModPreset>) {
        modsDir.mkdirs()
        val file = File(modsDir, PRESETS_FILE_NAME)
        val text = json.encodeToString(PresetsFile(presets = presets))
        // Atomic replace, same pattern as PlaytimeStore: a crash mid-write
        // must not leave a truncated presets file behind.
        val temp = File(modsDir, "$PRESETS_FILE_NAME.tmp")
        temp.writeText(text, Charsets.UTF_8)
        if (!temp.renameTo(file)) {
            file.writeText(text, Charsets.UTF_8)
            temp.delete()
        }
    }

    companion object {
        private const val TAG = "ModPresetsService"
        const val PRESETS_FILE_NAME = "mod-presets.json"
    }
}
