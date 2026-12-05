package com.app.ralaunch.feature.olympus.service

import com.app.ralaunch.feature.olympus.model.InstalledMod

/**
 * Pure dependency graph over the installed Everest mods, mirroring how Olympus
 * reasons about the mod list: a mod file provides one or more module names
 * (its everest.yaml entries) and requires other module names through
 * `Dependencies`. `OptionalDependencies` never take part in cascades, and
 * names provided by Everest itself are always satisfied.
 *
 * The unit of enable/disable is the file, so every query answers in files.
 */
class ModDependencyGraph(private val mods: List<InstalledMod>) {

    private val byFileName: Map<String, InstalledMod> = mods.associateBy { it.fileName }

    /** Module name -> files providing it (usually one, duplicates tolerated). */
    private val providers: Map<String, List<InstalledMod>> =
        mods.flatMap { mod -> mod.providedNames.map { name -> name to mod } }
            .groupBy({ it.first }, { it.second })

    /** Required dependency names of [mod], excluding built-ins and names it provides itself. */
    fun dependencyNames(mod: InstalledMod): Set<String> =
        mod.modules.flatMap { it.dependencies }
            .map { it.name }
            .filter { it !in BUILT_IN && it !in mod.providedNames }
            .toSet()

    /**
     * Files that must also be disabled when [fileName] is disabled: enabled mods
     * that transitively require a module name no remaining enabled file provides.
     * A name still provided by another enabled file does not cascade.
     */
    fun transitiveDependents(fileName: String): Set<InstalledMod> {
        val root = byFileName[fileName] ?: return emptySet()
        val goingDown = linkedSetOf(root.fileName)
        val dependents = linkedSetOf<InstalledMod>()
        var changed = true
        while (changed) {
            changed = false
            // Names that stop being provided once everything in goingDown is off.
            val lostNames = goingDown
                .flatMap { byFileName[it]?.providedNames.orEmpty() }
                .filter { name ->
                    providers[name].orEmpty().none { it.enabled && it.fileName !in goingDown }
                }
                .toSet()
            for (mod in mods) {
                if (!mod.enabled || mod.fileName in goingDown) continue
                if (dependencyNames(mod).any { it in lostNames }) {
                    goingDown += mod.fileName
                    dependents += mod
                    changed = true
                }
            }
        }
        return dependents
    }

    /**
     * Files providing the transitive required dependencies of [fileName] that are
     * present in the list. Absent dependencies are not included (the game
     * downloads those itself); see [missingDependencyNames].
     */
    fun transitiveDependencies(fileName: String): Set<InstalledMod> {
        val root = byFileName[fileName] ?: return emptySet()
        val result = linkedSetOf<InstalledMod>()
        val visitedNames = mutableSetOf<String>()
        val pending = ArrayDeque(dependencyNames(root))
        while (pending.isNotEmpty()) {
            val name = pending.removeFirst()
            if (!visitedNames.add(name)) continue
            for (provider in providers[name].orEmpty()) {
                if (provider.fileName == root.fileName) continue
                if (result.add(provider)) pending.addAll(dependencyNames(provider))
            }
        }
        return result
    }

    /** Transitive required dependency names with no provider in the list. */
    fun missingDependencyNames(fileName: String): Set<String> {
        val root = byFileName[fileName] ?: return emptySet()
        val missing = linkedSetOf<String>()
        val visitedNames = mutableSetOf<String>()
        val pending = ArrayDeque(dependencyNames(root))
        while (pending.isNotEmpty()) {
            val name = pending.removeFirst()
            if (!visitedNames.add(name)) continue
            val present = providers[name].orEmpty()
            if (present.isEmpty()) {
                missing += name
            } else {
                present.forEach { pending.addAll(dependencyNames(it)) }
            }
        }
        return missing
    }

    companion object {
        /** Names provided by Everest itself, never cascaded. */
        val BUILT_IN = setOf("Everest", "EverestCore", "Celeste")
    }
}
