package com.app.ralaunch.feature.olympus.model

import kotlinx.serialization.Serializable

/**
 * Models for the Olympus integration (Celeste/Everest mod manager).
 *
 * Mirrors the data Olympus (https://github.com/EverestAPI/Olympus) works with:
 * Everest builds from the Everest updater, GameBanana mods from the maddie480 mirror API,
 * installed mods from the game's `Mods` folder, and entries of the Everest update database.
 */

/** One Everest build as returned by the Everest versions API. */
data class EverestVersion(
    val version: Int,
    val branch: String,
    val date: String,
    val author: String,
    val description: String,
    val mainDownload: String,
    val mainFileSize: Long,
    val isNative: Boolean
)

/** A downloadable file of a GameBanana mod. */
data class GameBananaFile(
    val name: String,
    val url: String,
    val mirrorName: String?,
    val description: String,
    val size: Long,
    val downloads: Int,
    val hasEverestYaml: Boolean,
    val isLatestVersion: Boolean,
    val createdDate: Long
)

/** A mod listed on GameBanana (through the maddie480 proxy). */
data class GameBananaMod(
    val name: String,
    val author: String,
    val pageUrl: String,
    val category: String,
    val description: String,
    val text: String,
    val likes: Int,
    val views: Int,
    val downloads: Int,
    val updatedDate: Long,
    val screenshots: List<String>,
    val files: List<GameBananaFile>
)

/** A GameBanana category usable as a filter for [GameBananaMod] lists. */
data class GameBananaCategory(
    val id: String?,
    val name: String,
    val count: Int
)

/** Sort orders supported by the GameBanana list API. */
enum class GameBananaSort(val apiValue: String) {
    LATEST("latest"),
    LIKES("likes"),
    VIEWS("views"),
    DOWNLOADS("downloads")
}

/** A dependency declared in a mod's everest.yaml. */
data class ModDependency(
    val name: String,
    val version: String
)

/** Metadata of one module declared in an everest.yaml file. */
data class EverestModule(
    val name: String,
    val version: String,
    val dependencies: List<ModDependency>,
    val optionalDependencies: List<ModDependency>
)

/** An entry of the Everest update database (everest_update.yaml). */
data class ModUpdateEntry(
    val name: String,
    val version: String,
    val url: String,
    val mirrorName: String?,
    val size: Long,
    val xxHash: List<String>,
    val gameBananaId: Int?
)

/** A mod installed in the game's `Mods` folder (zip archive or directory). */
data class InstalledMod(
    val fileName: String,
    val path: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val enabled: Boolean,
    val modules: List<EverestModule>,
    val update: ModUpdateEntry? = null
) {
    /** Display name: the first module name, falling back to the file name. */
    val displayName: String
        get() = modules.firstOrNull()?.name ?: fileName

    val version: String?
        get() = modules.firstOrNull()?.version

    /** Everest itself, Celeste and the core module are provided by the loader. */
    val providedNames: Set<String>
        get() = modules.map { it.name }.toSet()
}

/** Progress of a long-running Olympus task (download, install, update). */
data class OlympusTaskProgress(
    val title: String,
    val detail: String = "",
    /** 0..1, or null when indeterminate. */
    val fraction: Float? = null,
    /** Whether the user may cancel at this point (not while MiniInstaller patches the game). */
    val cancellable: Boolean = true
)

/**
 * A saved modpack: the exact set of mods that should be enabled. Applying a
 * preset disables everything not in it, including mods installed after the
 * preset was created. Persisted in `Mods/mod-presets.json`, next to the mods
 * themselves (like the official Olympus' modpresets.txt and blacklist.txt).
 */
@Serializable
data class ModPreset(
    val id: String,
    val name: String,
    val enabledMods: List<PresetMod>,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

/** One mod of a [ModPreset], identified by file (the blacklist unit). */
@Serializable
data class PresetMod(
    val fileName: String,
    /** Module names from everest.yaml; fallback match if the file is renamed by an update. */
    val moduleNames: List<String> = emptyList(),
    /** Version when the preset was captured. Informational only, never a requirement. */
    val version: String? = null
)
