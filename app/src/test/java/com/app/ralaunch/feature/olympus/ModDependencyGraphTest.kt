package com.app.ralaunch.feature.olympus

import com.app.ralaunch.feature.olympus.model.EverestModule
import com.app.ralaunch.feature.olympus.model.InstalledMod
import com.app.ralaunch.feature.olympus.model.ModDependency
import com.app.ralaunch.feature.olympus.service.ModDependencyGraph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModDependencyGraphTest {

    private fun mod(
        name: String,
        deps: List<String> = emptyList(),
        optionalDeps: List<String> = emptyList(),
        enabled: Boolean = true,
        fileName: String = "$name.zip",
        modules: List<EverestModule>? = null
    ) = InstalledMod(
        fileName = fileName,
        path = "/mods/$fileName",
        isDirectory = false,
        sizeBytes = 0L,
        enabled = enabled,
        modules = modules ?: listOf(
            EverestModule(
                name = name,
                version = "1.0.0",
                dependencies = deps.map { ModDependency(it, "1.0.0") },
                optionalDependencies = optionalDeps.map { ModDependency(it, "1.0.0") }
            )
        )
    )

    private fun names(mods: Set<InstalledMod>) = mods.map { it.displayName }.toSet()

    @Test
    fun `chain cascades both ways`() {
        val graph = ModDependencyGraph(
            listOf(
                mod("A", deps = listOf("B")),
                mod("B", deps = listOf("C")),
                mod("C")
            )
        )
        assertEquals(setOf("A", "B"), names(graph.transitiveDependents("C.zip")))
        assertEquals(setOf("B", "C"), names(graph.transitiveDependencies("A.zip")))
        assertTrue(graph.transitiveDependents("A.zip").isEmpty())
        assertTrue(graph.transitiveDependencies("C.zip").isEmpty())
    }

    @Test
    fun `diamond is visited once`() {
        val graph = ModDependencyGraph(
            listOf(
                mod("A", deps = listOf("B", "C")),
                mod("B", deps = listOf("D")),
                mod("C", deps = listOf("D")),
                mod("D")
            )
        )
        assertEquals(setOf("B", "C", "D"), names(graph.transitiveDependencies("A.zip")))
        assertEquals(setOf("A", "B", "C"), names(graph.transitiveDependents("D.zip")))
    }

    @Test
    fun `cycle terminates`() {
        val graph = ModDependencyGraph(
            listOf(
                mod("A", deps = listOf("B")),
                mod("B", deps = listOf("A"))
            )
        )
        assertEquals(setOf("B"), names(graph.transitiveDependencies("A.zip")))
        assertEquals(setOf("B"), names(graph.transitiveDependents("A.zip")))
    }

    @Test
    fun `missing dependency is reported and does not cascade`() {
        val graph = ModDependencyGraph(
            listOf(
                mod("A", deps = listOf("Ghost")),
                mod("B", deps = listOf("A"))
            )
        )
        assertTrue(graph.transitiveDependencies("A.zip").isEmpty())
        assertEquals(setOf("Ghost"), graph.missingDependencyNames("B.zip"))
        assertEquals(setOf("B"), names(graph.transitiveDependents("A.zip")))
    }

    @Test
    fun `duplicate providers keep dependents alive`() {
        val graph = ModDependencyGraph(
            listOf(
                mod("A", deps = listOf("Lib")),
                mod("Lib", fileName = "Lib1.zip"),
                mod("Lib", fileName = "Lib2.zip")
            )
        )
        // Disabling one copy: the other still provides Lib, nothing cascades.
        assertTrue(graph.transitiveDependents("Lib1.zip").isEmpty())
        // Dependencies list both providers without breaking.
        assertEquals(
            setOf("Lib1.zip", "Lib2.zip"),
            graph.transitiveDependencies("A.zip").map { it.fileName }.toSet()
        )
    }

    @Test
    fun `optional dependencies and built-ins never cascade`() {
        val graph = ModDependencyGraph(
            listOf(
                mod("A", deps = listOf("Everest", "Celeste"), optionalDeps = listOf("B")),
                mod("B")
            )
        )
        assertTrue(graph.transitiveDependencies("A.zip").isEmpty())
        assertTrue(graph.transitiveDependents("B.zip").isEmpty())
        assertTrue(graph.missingDependencyNames("A.zip").isEmpty())
    }

    @Test
    fun `disabled dependents are not cascaded again`() {
        val graph = ModDependencyGraph(
            listOf(
                mod("A", deps = listOf("B"), enabled = false),
                mod("B")
            )
        )
        assertTrue(graph.transitiveDependents("B.zip").isEmpty())
    }

    @Test
    fun `mod without yaml and multi-module files do not break`() {
        val noYaml = mod("Raw", modules = emptyList(), fileName = "Raw.zip")
        val multi = mod(
            "Multi",
            fileName = "Multi.zip",
            modules = listOf(
                EverestModule("Multi", "1.0.0", listOf(ModDependency("Lib", "1.0.0")), emptyList()),
                EverestModule("MultiHelper", "1.0.0", emptyList(), emptyList())
            )
        )
        val graph = ModDependencyGraph(
            listOf(noYaml, multi, mod("Lib"), mod("User", deps = listOf("MultiHelper")))
        )
        assertTrue(graph.transitiveDependencies("Raw.zip").isEmpty())
        assertEquals(setOf("Lib"), names(graph.transitiveDependencies("Multi.zip")))
        assertEquals(setOf("User"), names(graph.transitiveDependents("Multi.zip")))
    }

    @Test
    fun `unknown file answers empty`() {
        val graph = ModDependencyGraph(listOf(mod("A")))
        assertTrue(graph.transitiveDependents("nope.zip").isEmpty())
        assertTrue(graph.transitiveDependencies("nope.zip").isEmpty())
        assertTrue(graph.missingDependencyNames("nope.zip").isEmpty())
    }
}
