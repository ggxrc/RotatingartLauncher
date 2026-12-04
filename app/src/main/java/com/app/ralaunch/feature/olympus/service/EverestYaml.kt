package com.app.ralaunch.feature.olympus.service

import com.app.ralaunch.feature.olympus.model.EverestModule
import com.app.ralaunch.feature.olympus.model.ModDependency
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings

/**
 * YAML helpers for Everest data: everest.yaml module manifests and the update database.
 */
internal object EverestYaml {

    private val settings: LoadSettings = LoadSettings.builder()
        // The update database is > 1 MB and keeps growing.
        .setCodePointLimit(64 * 1024 * 1024)
        .setAllowDuplicateKeys(true)
        .build()

    fun load(text: String): Any? = Load(settings).loadFromString(text.removePrefix("﻿"))

    /** Parses an everest.yaml document into its modules; malformed entries are skipped. */
    fun parseModules(text: String): List<EverestModule> {
        val root = runCatching { load(text) }.getOrNull()
        val items = when (root) {
            is List<*> -> root
            is Map<*, *> -> listOf(root)
            else -> emptyList()
        }
        return items.mapNotNull { item ->
            val map = item as? Map<*, *> ?: return@mapNotNull null
            val name = map["Name"]?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            EverestModule(
                name = name,
                version = map["Version"]?.toString()?.trim() ?: "0.0.0",
                dependencies = parseDependencies(map["Dependencies"]),
                optionalDependencies = parseDependencies(map["OptionalDependencies"])
            )
        }
    }

    private fun parseDependencies(value: Any?): List<ModDependency> =
        (value as? List<*>).orEmpty().mapNotNull { item ->
            val map = item as? Map<*, *> ?: return@mapNotNull null
            val name = map["Name"]?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            ModDependency(name, map["Version"]?.toString()?.trim() ?: "0.0.0")
        }
}

/** Version comparison used by Everest: numeric components, missing ones count as 0. */
internal object EverestVersions {
    fun compare(a: String, b: String): Int {
        val left = parts(a)
        val right = parts(b)
        for (i in 0 until maxOf(left.size, right.size)) {
            val diff = left.getOrElse(i) { 0 }.compareTo(right.getOrElse(i) { 0 })
            if (diff != 0) return diff
        }
        return 0
    }

    private fun parts(version: String): List<Int> =
        version.trim().substringBefore('-').split('.').map { part ->
            part.takeWhile(Char::isDigit).toIntOrNull() ?: 0
        }
}
