package com.app.ralaunch.feature.olympus

import com.app.ralaunch.feature.olympus.model.EverestModule
import com.app.ralaunch.feature.olympus.model.InstalledMod
import com.app.ralaunch.feature.olympus.model.ModDependency
import com.app.ralaunch.feature.olympus.model.ModPreset
import com.app.ralaunch.feature.olympus.model.PresetMod
import com.app.ralaunch.feature.olympus.service.ModPresetPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModPresetPlannerTest {

    private fun mod(
        name: String,
        deps: List<String> = emptyList(),
        enabled: Boolean = true,
        fileName: String = "$name.zip",
        isDirectory: Boolean = false
    ) = InstalledMod(
        fileName = fileName,
        path = "/mods/$fileName",
        isDirectory = isDirectory,
        sizeBytes = 0L,
        enabled = enabled,
        modules = listOf(
            EverestModule(
                name = name,
                version = "1.0.0",
                dependencies = deps.map { ModDependency(it, "1.0.0") },
                optionalDependencies = emptyList()
            )
        )
    )

    private fun preset(vararg mods: PresetMod) = ModPreset(
        id = "preset-1",
        name = "Pack",
        enabledMods = mods.toList(),
        createdAtMs = 0L,
        updatedAtMs = 0L
    )

    private fun presetMod(name: String, fileName: String = "$name.zip") =
        PresetMod(fileName = fileName, moduleNames = listOf(name), version = "1.0.0")

    @Test
    fun `apply switches exactly between two packs`() {
        val installed = listOf(
            mod("A", enabled = true),
            mod("B", enabled = true),
            mod("C", enabled = false),
            mod("D", enabled = false)
        )
        val plan = ModPresetPlanner.planApply(preset(presetMod("C"), presetMod("D")), installed)

        assertEquals(
            mapOf("A.zip" to false, "B.zip" to false, "C.zip" to true, "D.zip" to true),
            plan.changes
        )
        assertTrue(plan.missing.isEmpty())
        assertTrue(plan.addedDependencies.isEmpty())
    }

    @Test
    fun `mod installed after the preset was created is disabled on apply`() {
        val installed = listOf(mod("A"), mod("NewMod"))
        val plan = ModPresetPlanner.planApply(preset(presetMod("A")), installed)

        assertEquals(mapOf("NewMod.zip" to false), plan.changes)
    }

    @Test
    fun `missing preset mod is reported and ignored`() {
        val installed = listOf(mod("A", enabled = false))
        val plan = ModPresetPlanner.planApply(preset(presetMod("A"), presetMod("Gone")), installed)

        assertEquals(mapOf("A.zip" to true), plan.changes)
        assertEquals(listOf("Gone.zip"), plan.missing.map { it.fileName })
    }

    @Test
    fun `present dependency outside the preset is enabled along`() {
        val installed = listOf(
            mod("Map", deps = listOf("Helper"), enabled = false),
            mod("Helper", deps = listOf("Core"), enabled = false),
            mod("Core", enabled = false)
        )
        val plan = ModPresetPlanner.planApply(preset(presetMod("Map")), installed)

        assertEquals(
            mapOf("Map.zip" to true, "Helper.zip" to true, "Core.zip" to true),
            plan.changes
        )
        assertEquals(listOf("Core", "Helper"), plan.addedDependencies.map { it.displayName })
    }

    @Test
    fun `absent dependency does not block and is reported`() {
        val installed = listOf(mod("Map", deps = listOf("NotInstalled"), enabled = false))
        val plan = ModPresetPlanner.planApply(preset(presetMod("Map")), installed)

        assertEquals(mapOf("Map.zip" to true), plan.changes)
        assertEquals(setOf("NotInstalled"), plan.missingDependencyNames)
    }

    @Test
    fun `renamed file matches by module names`() {
        val installed = listOf(mod("A", enabled = false, fileName = "A_v2.zip"))
        val plan = ModPresetPlanner.planApply(preset(presetMod("A", fileName = "A.zip")), installed)

        assertEquals(mapOf("A_v2.zip" to true), plan.changes)
        assertTrue(plan.missing.isEmpty())
    }

    @Test
    fun `duplicate provider already enabled is preferred`() {
        val installed = listOf(
            mod("Map", deps = listOf("Helper"), enabled = false),
            mod("Helper", enabled = false, fileName = "Helper_old.zip"),
            mod("Helper", enabled = true, fileName = "Helper_new.zip")
        )
        val plan = ModPresetPlanner.planApply(preset(presetMod("Map")), installed)

        // The enabled copy stays, the disabled duplicate is not switched on.
        assertEquals(mapOf("Map.zip" to true), plan.changes)
        assertTrue(plan.addedDependencies.isEmpty())
    }

    @Test
    fun `empty preset disables everything`() {
        val installed = listOf(mod("A"), mod("B", enabled = false))
        val plan = ModPresetPlanner.planApply(preset(), installed)

        assertEquals(mapOf("A.zip" to false), plan.changes)
    }

    @Test
    fun `folder mod is captured and applied`() {
        val installed = listOf(
            mod("DevMod", fileName = "DevMod", isDirectory = true),
            mod("A", enabled = false)
        )
        val captured = ModPresetPlanner.captureEnabled(installed)
        assertEquals(listOf("DevMod"), captured.map { it.fileName })

        val plan = ModPresetPlanner.planApply(
            preset(PresetMod(fileName = "DevMod", moduleNames = listOf("DevMod"))),
            installed
        )
        assertTrue(plan.changes.isEmpty())
    }

    @Test
    fun `active is derived from current state`() {
        val installed = listOf(mod("A"), mod("B", enabled = false))
        val pack = preset(presetMod("A"))

        assertTrue(ModPresetPlanner.isActive(pack, installed))
        assertFalse(
            ModPresetPlanner.isActive(
                pack,
                listOf(mod("A"), mod("B", enabled = true))
            )
        )
    }

    @Test
    fun `capture only includes enabled mods with module names and version`() {
        val installed = listOf(mod("A"), mod("B", enabled = false))
        val captured = ModPresetPlanner.captureEnabled(installed)

        assertEquals(1, captured.size)
        assertEquals("A.zip", captured[0].fileName)
        assertEquals(listOf("A"), captured[0].moduleNames)
        assertEquals("1.0.0", captured[0].version)
    }
}
