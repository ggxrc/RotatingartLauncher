package com.app.ralaunch.feature.olympus.vm

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.app.ralaunch.R
import com.app.ralaunch.core.di.contract.IGameRepositoryServiceV3
import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.feature.olympus.model.EverestVersion
import com.app.ralaunch.feature.olympus.model.GameBananaCategory
import com.app.ralaunch.feature.olympus.model.GameBananaFile
import com.app.ralaunch.feature.olympus.model.GameBananaMod
import com.app.ralaunch.feature.olympus.model.GameBananaSort
import com.app.ralaunch.feature.olympus.model.InstalledMod
import com.app.ralaunch.feature.olympus.model.ModPreset
import com.app.ralaunch.feature.olympus.model.OlympusTaskProgress
import com.app.ralaunch.feature.olympus.service.EverestModsService
import com.app.ralaunch.feature.olympus.service.ModDependencyGraph
import com.app.ralaunch.feature.olympus.service.ModPresetPlanner
import com.app.ralaunch.feature.olympus.service.ModPresetsService
import com.app.ralaunch.feature.olympus.service.PresetApplyPlan
import com.app.ralaunch.feature.olympus.service.EverestVersionService
import com.app.ralaunch.feature.olympus.service.OlympusApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

enum class OlympusTab { HOME, MODS, BROWSE, EVEREST }

enum class CascadeKind { ENABLE, DISABLE, DELETE }

/**
 * A toggle/delete that also affects other mods through the dependency graph.
 * Nothing is applied until the user confirms, like the official Olympus.
 * [affected] lists the other mods that will change together with [mod].
 */
data class CascadeConfirmation(
    val kind: CascadeKind,
    val mod: InstalledMod,
    val affected: List<InstalledMod>
)

/**
 * Applying a mod preset, with the computed plan for the confirmation summary.
 * Nothing is written until the user confirms.
 */
data class PresetApplyConfirmation(
    val preset: ModPreset,
    val plan: PresetApplyPlan
)

data class OlympusUiState(
    val storageId: String = "",
    val gameName: String = "",
    val iconPath: String? = null,
    val gameDir: String? = null,
    val modsDir: String? = null,
    val tab: OlympusTab = OlympusTab.HOME,
    // Everest
    val installedEverest: Int? = null,
    val everestVersions: List<EverestVersion> = emptyList(),
    val everestBranch: String = "stable",
    val isLoadingVersions: Boolean = false,
    val versionsError: String? = null,
    // Installed mods
    val installedMods: List<InstalledMod> = emptyList(),
    val isLoadingMods: Boolean = false,
    val isCheckingUpdates: Boolean = false,
    val updatesChecked: Boolean = false,
    // Browser
    val query: String = "",
    val sort: GameBananaSort = GameBananaSort.LIKES,
    val categories: List<GameBananaCategory> = emptyList(),
    val categoryId: String? = null,
    val browseMods: List<GameBananaMod> = emptyList(),
    val browsePage: Int = 1,
    val isLoadingBrowse: Boolean = false,
    val canLoadMore: Boolean = true,
    val browseError: String? = null,
    val selectedMod: GameBananaMod? = null,
    // Pending dependency cascade confirmation (toggle / delete)
    val pendingCascade: CascadeConfirmation? = null,
    // Mod presets (saved modpacks) and a pending apply confirmation
    val presets: List<ModPreset> = emptyList(),
    val pendingPresetApply: PresetApplyConfirmation? = null,
    // Blocking task (download / install / update)
    val task: OlympusTaskProgress? = null
) {
    val latestStable: EverestVersion?
        get() = everestVersions.firstOrNull { it.branch == "stable" }

    val everestUpdateAvailable: Boolean
        get() = installedEverest != null && (latestStable?.version ?: 0) > installedEverest

    val updatableMods: List<InstalledMod>
        get() = installedMods.filter { it.update != null }

    val visibleVersions: List<EverestVersion>
        get() = everestVersions.filter { everestBranch == "all" || it.branch == everestBranch }

    /** Names of the modules already installed, to flag GameBanana mods as installed. */
    val installedNames: Set<String>
        get() = installedMods.flatMap { it.providedNames }.toSet()

    val installedFileNames: Set<String>
        get() = installedMods.map { it.fileName.lowercase() }.toSet()
}

sealed interface OlympusEffect {
    data class Toast(val message: String) : OlympusEffect
    data class Play(val storageId: String) : OlympusEffect
    data class OpenUrl(val url: String) : OlympusEffect
}

class OlympusViewModel(
    private val appContext: Context,
    private val gameRepository: IGameRepositoryServiceV3,
    private val api: OlympusApiClient,
    private val modsService: EverestModsService,
    private val versionService: EverestVersionService,
    private val presetsService: ModPresetsService
) : ViewModel() {

    companion object {
        private const val TAG = "OlympusViewModel"
        private const val NO_MODS_PRESET_ID = "builtin-no-mods"
    }

    private val _state = MutableStateFlow(OlympusUiState())
    val state: StateFlow<OlympusUiState> = _state.asStateFlow()

    private val _effects = MutableSharedFlow<OlympusEffect>(extraBufferCapacity = 8)
    val effects: SharedFlow<OlympusEffect> = _effects.asSharedFlow()

    private var browseJob: Job? = null
    private var taskJob: Job? = null

    private val gameDir: File?
        get() = _state.value.gameDir?.let(::File)

    /** Everest's real Mods folder (XDG data folder when the install uses EverestXDGFlag). */
    private val modsDir: File?
        get() = _state.value.modsDir?.let(::File)

    fun bind(storageId: String) {
        if (_state.value.storageId == storageId) return
        _state.value = OlympusUiState(storageId = storageId)
        viewModelScope.launch {
            val game = gameRepository.getById(storageId)
            val dir = game?.storageRootPathFull
            if (game == null || dir == null) {
                toast(appContext.getString(R.string.main_game_not_found, storageId))
                return@launch
            }
            val mods = EverestModsService.resolveModsDir(File(dir), game.gameEnvVars["XDG_DATA_HOME"])
            AppLog.i(TAG, "Olympus for $storageId: game=$dir, mods=$mods")
            _state.update {
                it.copy(
                    gameName = game.displayedName,
                    iconPath = game.iconPathFull,
                    gameDir = dir,
                    modsDir = mods.absolutePath
                )
            }
            refreshInstalled()
            loadEverestVersions()
        }
    }

    fun selectTab(tab: OlympusTab) {
        _state.update { it.copy(tab = tab) }
        when (tab) {
            OlympusTab.BROWSE -> if (_state.value.browseMods.isEmpty()) {
                loadCategories()
                reloadBrowse()
            }
            OlympusTab.EVEREST -> if (_state.value.everestVersions.isEmpty()) loadEverestVersions()
            OlympusTab.MODS -> if (!_state.value.updatesChecked) checkModUpdates(force = false)
            OlympusTab.HOME -> Unit
        }
    }

    fun play() {
        if (_state.value.task != null) return
        _effects.tryEmit(OlympusEffect.Play(_state.value.storageId))
    }

    fun openUrl(url: String) {
        if (url.isNotBlank()) _effects.tryEmit(OlympusEffect.OpenUrl(url))
    }

    // ==================== Installed mods ====================

    fun refreshInstalled() {
        viewModelScope.launch {
            _state.update { it.copy(isLoadingMods = true) }
            reloadInstalled()
            _state.update { it.copy(isLoadingMods = false) }
        }
    }

    /**
     * Re-reads the Everest build and the Mods folder (they also change while the game runs),
     * keeping known updates only for mods whose version did not change since.
     */
    private suspend fun reloadInstalled() {
        val dir = gameDir ?: return
        val modsFolder = modsDir ?: return
        val installedEverest = runCatching { versionService.detectInstalledVersion(dir) }.getOrNull()
        val mods = runCatching { modsService.listInstalledMods(modsFolder) }
            .onFailure { AppLog.e(TAG, "List mods failed", it) }
            .getOrDefault(emptyList())
        val presets = runCatching { presetsService.listPresets(modsFolder) }
            .getOrDefault(emptyList())
        _state.update { state ->
            val previousUpdates = state.installedMods.associate { it.fileName to it.update }
            state.copy(
                installedEverest = installedEverest,
                presets = presets,
                installedMods = mods.map { mod ->
                    val update = previousUpdates[mod.fileName]
                    if (update != null && update.version != mod.version) mod.copy(update = update) else mod
                }
            )
        }
    }

    fun checkModUpdates(force: Boolean = true) {
        if (_state.value.isCheckingUpdates) return
        viewModelScope.launch {
            _state.update { it.copy(isCheckingUpdates = true) }
            try {
                val checked = modsService.checkUpdates(_state.value.installedMods, force)
                _state.update { it.copy(installedMods = checked, updatesChecked = true) }
                if (force) {
                    val count = checked.count { it.update != null }
                    toast(
                        if (count == 0) appContext.getString(R.string.olympus_mods_up_to_date)
                        else appContext.getString(R.string.olympus_mods_updates_found, count)
                    )
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                toast(appContext.getString(R.string.olympus_error_network, e.message ?: ""))
            } finally {
                _state.update { it.copy(isCheckingUpdates = false) }
            }
        }
    }

    /**
     * Toggles a mod, cascading through the dependency graph with confirmation:
     * disabling also disables enabled dependents; enabling also enables
     * dependencies that are present in the list but disabled. Dependencies
     * absent from the list never block (the game downloads them itself).
     */
    fun setModEnabled(mod: InstalledMod, enabled: Boolean) {
        val mods = _state.value.installedMods
        val graph = ModDependencyGraph(mods)
        val affected = if (enabled) {
            val enabledNames = mods.filter { it.enabled }.flatMap { it.providedNames }.toSet()
            graph.transitiveDependencies(mod.fileName)
                .filter { dep ->
                    !dep.enabled && dep.providedNames.any { it !in enabledNames }
                }
        } else {
            graph.transitiveDependents(mod.fileName)
        }.sortedBy { it.displayName.lowercase() }
        if (affected.isEmpty()) {
            applyEnabled(mod, enabled, emptyList())
        } else {
            _state.update {
                it.copy(
                    pendingCascade = CascadeConfirmation(
                        kind = if (enabled) CascadeKind.ENABLE else CascadeKind.DISABLE,
                        mod = mod,
                        affected = affected
                    )
                )
            }
        }
    }

    /** Asks to delete a mod; enabled dependents are disabled together on confirm. */
    fun requestDeleteMod(mod: InstalledMod) {
        val graph = ModDependencyGraph(_state.value.installedMods)
        val affected = graph.transitiveDependents(mod.fileName)
            .sortedBy { it.displayName.lowercase() }
        _state.update {
            it.copy(pendingCascade = CascadeConfirmation(CascadeKind.DELETE, mod, affected))
        }
    }

    fun cancelCascade() = _state.update { it.copy(pendingCascade = null) }

    fun confirmCascade() {
        val pending = _state.value.pendingCascade ?: return
        _state.update { it.copy(pendingCascade = null) }
        when (pending.kind) {
            CascadeKind.ENABLE -> applyEnabled(pending.mod, true, pending.affected)
            CascadeKind.DISABLE -> applyEnabled(pending.mod, false, pending.affected)
            CascadeKind.DELETE -> deleteMod(pending.mod, pending.affected)
        }
    }

    private fun applyEnabled(mod: InstalledMod, enabled: Boolean, affected: List<InstalledMod>) {
        val dir = modsDir ?: return
        val changes = (listOf(mod) + affected).associate { it.fileName to enabled }
        viewModelScope.launch {
            runCatching { modsService.setEnabledBatch(dir, changes) }
                .onFailure { toast(it.message ?: "") }
            _state.update { state ->
                state.copy(installedMods = state.installedMods.map {
                    if (it.fileName in changes) it.copy(enabled = enabled) else it
                })
            }
        }
    }

    fun setAllModsEnabled(enabled: Boolean) {
        val dir = modsDir ?: return
        viewModelScope.launch {
            val changes = _state.value.installedMods
                .filter { it.enabled != enabled }
                .associate { it.fileName to enabled }
            runCatching { modsService.setEnabledBatch(dir, changes) }
            refreshInstalled()
        }
    }

    // ==================== Mod presets ====================

    /** Saves the currently enabled set as a new preset named [name]. */
    fun createPreset(name: String) {
        val dir = modsDir ?: return
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        if (presetNameTaken(trimmed, excludingId = null)) {
            toast(appContext.getString(R.string.olympus_preset_name_taken, trimmed))
            return
        }
        val now = System.currentTimeMillis()
        val preset = ModPreset(
            id = UUID.randomUUID().toString(),
            name = trimmed,
            enabledMods = ModPresetPlanner.captureEnabled(_state.value.installedMods),
            createdAtMs = now,
            updatedAtMs = now
        )
        viewModelScope.launch {
            runCatching { presetsService.savePreset(dir, preset) }
                .onSuccess {
                    toast(appContext.getString(R.string.olympus_preset_saved, trimmed))
                    reloadInstalled()
                }
                .onFailure { toast(it.message ?: "") }
        }
    }

    /** Overwrites [preset]'s mod set with the currently enabled mods. */
    fun overwritePreset(preset: ModPreset) {
        val dir = modsDir ?: return
        val updated = preset.copy(
            enabledMods = ModPresetPlanner.captureEnabled(_state.value.installedMods),
            updatedAtMs = System.currentTimeMillis()
        )
        viewModelScope.launch {
            runCatching { presetsService.savePreset(dir, updated) }
                .onSuccess {
                    toast(appContext.getString(R.string.olympus_preset_saved, preset.name))
                    reloadInstalled()
                }
                .onFailure { toast(it.message ?: "") }
        }
    }

    fun renamePreset(preset: ModPreset, name: String) {
        val dir = modsDir ?: return
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed == preset.name) return
        if (presetNameTaken(trimmed, excludingId = preset.id)) {
            toast(appContext.getString(R.string.olympus_preset_name_taken, trimmed))
            return
        }
        val updated = preset.copy(name = trimmed, updatedAtMs = System.currentTimeMillis())
        viewModelScope.launch {
            runCatching { presetsService.savePreset(dir, updated) }
                .onSuccess { reloadInstalled() }
                .onFailure { toast(it.message ?: "") }
        }
    }

    fun deletePreset(preset: ModPreset) {
        val dir = modsDir ?: return
        viewModelScope.launch {
            runCatching { presetsService.deletePreset(dir, preset.id) }
                .onSuccess {
                    toast(appContext.getString(R.string.olympus_preset_deleted, preset.name))
                    reloadInstalled()
                }
                .onFailure { toast(it.message ?: "") }
        }
    }

    private fun presetNameTaken(name: String, excludingId: String?): Boolean =
        _state.value.presets.any { it.id != excludingId && it.name.equals(name, ignoreCase = true) }

    /**
     * Asks to apply [preset]: computes the plan and shows the confirmation
     * summary. An already-active preset just toasts.
     */
    fun requestApplyPreset(preset: ModPreset) {
        val plan = ModPresetPlanner.planApply(preset, _state.value.installedMods)
        if (plan.changes.isEmpty()) {
            toast(appContext.getString(R.string.olympus_preset_already_active, preset.name))
            return
        }
        _state.update { it.copy(pendingPresetApply = PresetApplyConfirmation(preset, plan)) }
    }

    /** The built-in "no mods" preset: vanilla, one tap away. */
    fun requestApplyNoMods() {
        requestApplyPreset(
            ModPreset(
                id = NO_MODS_PRESET_ID,
                name = appContext.getString(R.string.olympus_preset_none),
                enabledMods = emptyList(),
                createdAtMs = 0L,
                updatedAtMs = 0L
            )
        )
    }

    fun cancelPresetApply() = _state.update { it.copy(pendingPresetApply = null) }

    fun confirmPresetApply() {
        val pending = _state.value.pendingPresetApply ?: return
        val dir = modsDir ?: return
        _state.update { it.copy(pendingPresetApply = null) }
        viewModelScope.launch {
            runCatching { modsService.setEnabledBatch(dir, pending.plan.changes) }
                .onSuccess {
                    toast(
                        appContext.getString(
                            R.string.olympus_preset_applied,
                            pending.preset.name
                        )
                    )
                }
                .onFailure { toast(it.message ?: "") }
            refreshInstalled()
        }
    }

    private fun deleteMod(mod: InstalledMod, dependentsToDisable: List<InstalledMod>) {
        val dir = modsDir ?: return
        viewModelScope.launch {
            runCatching {
                if (dependentsToDisable.isNotEmpty()) {
                    modsService.setEnabledBatch(
                        dir,
                        dependentsToDisable.associate { it.fileName to false }
                    )
                }
                modsService.deleteMod(dir, mod.fileName)
            }
                .onSuccess { toast(appContext.getString(R.string.olympus_mod_deleted, mod.displayName)) }
                .onFailure { toast(it.message ?: "") }
            refreshInstalled()
        }
    }

    fun updateMods(mods: List<InstalledMod>) {
        val dir = modsDir ?: return
        if (mods.isEmpty()) return
        runTask(appContext.getString(R.string.olympus_task_updating_mods)) {
            mods.forEachIndexed { index, mod ->
                modsService.applyUpdate(dir, mod) { name, fraction ->
                    progress(
                        appContext.getString(R.string.olympus_task_updating_mods),
                        "${index + 1}/${mods.size} · $name",
                        fraction
                    )
                }
            }
            reloadInstalled()
            toast(appContext.getString(R.string.olympus_mods_updated, mods.size))
        }
    }

    // ==================== GameBanana browser ====================

    fun setQuery(query: String) = _state.update { it.copy(query = query) }

    fun setSort(sort: GameBananaSort) {
        _state.update { it.copy(sort = sort, query = "") }
        reloadBrowse()
    }

    fun setCategory(categoryId: String?) {
        _state.update { it.copy(categoryId = categoryId, query = "") }
        reloadBrowse()
    }

    fun search() = reloadBrowse()

    fun reloadBrowse() {
        _state.update { it.copy(browseMods = emptyList(), browsePage = 1, canLoadMore = true) }
        loadBrowsePage(1)
    }

    fun loadMore() {
        val state = _state.value
        if (state.isLoadingBrowse || !state.canLoadMore || state.query.isNotBlank()) return
        loadBrowsePage(state.browsePage + 1)
    }

    private fun loadBrowsePage(page: Int) {
        browseJob?.cancel()
        browseJob = viewModelScope.launch {
            _state.update { it.copy(isLoadingBrowse = true, browseError = null) }
            try {
                val state = _state.value
                val result = if (state.query.isNotBlank()) {
                    api.searchMods(state.query.trim())
                } else {
                    api.fetchMods(state.sort, state.categoryId, page)
                }
                _state.update {
                    it.copy(
                        browseMods = if (page == 1) result else it.browseMods + result,
                        browsePage = page,
                        canLoadMore = state.query.isBlank() && result.isNotEmpty(),
                        isLoadingBrowse = false
                    )
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                AppLog.w(TAG, "Browse failed: ${e.message}")
                _state.update {
                    it.copy(isLoadingBrowse = false, browseError = e.message ?: e.javaClass.simpleName)
                }
            }
        }
    }

    private fun loadCategories() {
        if (_state.value.categories.isNotEmpty()) return
        viewModelScope.launch {
            runCatching { api.fetchCategories() }
                .onSuccess { categories ->
                    // Hide "Obsolete"-typed buckets without an id except the "All" entry.
                    _state.update { it.copy(categories = categories.filter { c -> c.count > 0 }) }
                }
        }
    }

    fun showModDetails(mod: GameBananaMod?) = _state.update { it.copy(selectedMod = mod) }

    fun installFile(mod: GameBananaMod, file: GameBananaFile) {
        val dir = modsDir ?: return
        _state.update { it.copy(selectedMod = null) }
        val title = appContext.getString(R.string.olympus_task_installing, mod.name)
        runTask(title) {
            val dependencies = modsService.installMod(
                modsDir = dir,
                displayName = mod.name,
                fileName = file.name,
                urls = api.downloadUrlsFor(file.url, file.mirrorName)
            ) { name, fraction -> progress(title, name, fraction) }
            reloadInstalled()
            toast(
                if (dependencies.isEmpty()) appContext.getString(R.string.olympus_mod_installed, mod.name)
                else appContext.getString(
                    R.string.olympus_mod_installed_with_deps,
                    mod.name,
                    dependencies.joinToString()
                )
            )
        }
    }

    // ==================== Everest ====================

    fun setEverestBranch(branch: String) = _state.update { it.copy(everestBranch = branch) }

    fun loadEverestVersions() {
        if (_state.value.isLoadingVersions) return
        viewModelScope.launch {
            _state.update { it.copy(isLoadingVersions = true, versionsError = null) }
            try {
                val versions = versionService.fetchVersions()
                _state.update { it.copy(everestVersions = versions, isLoadingVersions = false) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _state.update {
                    it.copy(isLoadingVersions = false, versionsError = e.message ?: e.javaClass.simpleName)
                }
            }
        }
    }

    fun installEverest(version: EverestVersion) {
        val dir = gameDir ?: return
        val title = appContext.getString(R.string.olympus_task_installing_everest, version.version)
        runTask(title) {
            versionService.install(dir, version) { step, fraction ->
                val detail = when (step) {
                    "download" -> appContext.getString(R.string.olympus_step_download)
                    "extract" -> appContext.getString(R.string.olympus_step_extract)
                    "monomod" -> appContext.getString(R.string.olympus_step_monomod)
                    else -> appContext.getString(R.string.olympus_step_miniinstaller)
                }
                progress(title, detail, fraction, cancellable = step == "download")
            }
            reloadInstalled()
            toast(appContext.getString(R.string.olympus_everest_installed, version.version))
        }
    }

    // ==================== Helpers ====================

    private fun runTask(title: String, block: suspend () -> Unit) {
        if (taskJob?.isActive == true) return
        _state.update { it.copy(task = OlympusTaskProgress(title)) }
        taskJob = viewModelScope.launch {
            try {
                block()
            } catch (e: Exception) {
                if (e is CancellationException) {
                    toast(appContext.getString(R.string.olympus_task_cancelled))
                } else {
                    AppLog.e(TAG, "Task '$title' failed", e)
                    toast(appContext.getString(R.string.olympus_task_failed, e.message ?: e.javaClass.simpleName))
                }
            } finally {
                _state.update { it.copy(task = null) }
            }
        }
    }

    fun cancelTask() {
        taskJob?.cancel()
    }

    private fun progress(title: String, detail: String, fraction: Float?, cancellable: Boolean = true) {
        _state.update { it.copy(task = OlympusTaskProgress(title, detail, fraction, cancellable)) }
    }

    private fun toast(message: String) {
        _effects.tryEmit(OlympusEffect.Toast(message))
    }
}
