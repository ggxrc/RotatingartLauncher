package com.app.ralaunch.feature.olympus.service

import com.app.ralaunch.feature.olympus.model.InstalledMod
import com.app.ralaunch.feature.olympus.model.ModPreset
import com.app.ralaunch.feature.olympus.model.PresetMod

/** What applying a [ModPreset] would do, computed before anything is written. */
data class PresetApplyPlan(
    /** fileName -> enabled, only for files whose state actually changes. */
    val changes: Map<String, Boolean>,
    /** Preset mods with no matching installed file; ignored on apply. */
    val missing: List<PresetMod>,
    /** Present dependency providers outside the preset that get enabled along. */
    val addedDependencies: List<InstalledMod>,
    /** Required dependency names with no provider installed; the game downloads those itself. */
    val missingDependencyNames: Set<String>
) {
    val enableCount: Int get() = changes.values.count { it }
    val disableCount: Int get() = changes.values.count { !it }
}

/**
 * Pure preset logic, mirroring [ModDependencyGraph]: capture the enabled set,
 * and plan an apply against the installed list. The unit is the file, like
 * the blacklist.
 */
object ModPresetPlanner {

    /** Snapshot of the currently enabled mods, for creating/updating a preset. */
    fun captureEnabled(installed: List<InstalledMod>): List<PresetMod> =
        installed.filter { it.enabled }.map { mod ->
            PresetMod(
                fileName = mod.fileName,
                moduleNames = mod.modules.map { it.name },
                version = mod.version
            )
        }

    /**
     * Plans applying [preset]: enabled set becomes exactly the preset mods
     * that are installed, plus present dependency providers they require.
     * Everything else is disabled, including mods installed after the preset
     * was created.
     */
    fun planApply(preset: ModPreset, installed: List<InstalledMod>): PresetApplyPlan {
        val byFileName = installed.associateBy { it.fileName }
        val target = linkedSetOf<InstalledMod>()
        val missing = mutableListOf<PresetMod>()
        for (presetMod in preset.enabledMods) {
            val match = byFileName[presetMod.fileName]
                ?: installed.firstOrNull { mod ->
                    presetMod.moduleNames.isNotEmpty() &&
                        mod.providedNames.containsAll(presetMod.moduleNames)
                }
            if (match == null) missing += presetMod else target += match
        }

        // Dependency closure: a required name not provided by the target set
        // pulls in one present provider (preferring one already enabled, so
        // duplicate providers don't both get switched on).
        val graph = ModDependencyGraph(installed)
        val finalEnabled = target.toMutableSet()
        val added = linkedSetOf<InstalledMod>()
        var changed = true
        while (changed) {
            changed = false
            val provided = finalEnabled.flatMap { it.providedNames }.toSet()
            for (mod in finalEnabled.toList()) {
                for (name in graph.dependencyNames(mod)) {
                    if (name in provided) continue
                    val provider = installed
                        .filter { name in it.providedNames }
                        .maxByOrNull { it.enabled }
                        ?: continue
                    if (finalEnabled.add(provider)) {
                        // Only providers actually switched on are reported;
                        // one already enabled just stays on for the preset.
                        if (!provider.enabled) added += provider
                        changed = true
                    }
                }
            }
        }

        val changes = installed
            .filter { (it in finalEnabled) != it.enabled }
            .associate { it.fileName to (it in finalEnabled) }
        val missingDependencyNames = finalEnabled
            .flatMap { graph.dependencyNames(it) }
            .filter { name -> installed.none { name in it.providedNames } }
            .toSet()

        return PresetApplyPlan(
            changes = changes,
            missing = missing,
            addedDependencies = added.sortedBy { it.displayName.lowercase() },
            missingDependencyNames = missingDependencyNames
        )
    }

    /**
     * A preset is active when applying it would change nothing. Derived from
     * the current state, never persisted, so a manual toggle un-activates it.
     */
    fun isActive(preset: ModPreset, installed: List<InstalledMod>): Boolean =
        planApply(preset, installed).changes.isEmpty()
}
