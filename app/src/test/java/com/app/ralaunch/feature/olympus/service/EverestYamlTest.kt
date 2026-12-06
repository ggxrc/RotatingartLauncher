package com.app.ralaunch.feature.olympus.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EverestYamlTest {

    @Test
    fun `parses module list with dependencies`() {
        val yaml = """
            - Name: Everest
              Version: 1.6722.0
              Dependencies:
                - Name: Celeste
                  Version: 1.4.0.0
              OptionalDependencies:
                - Name: ModA
                  Version: 2.0.0
            - Name: ModB
              Version: 0.1.0
        """.trimIndent()
        val modules = EverestYaml.parseModules(yaml)
        assertEquals(2, modules.size)
        assertEquals("Everest", modules[0].name)
        assertEquals("1.6722.0", modules[0].version)
        assertEquals(listOf("Celeste"), modules[0].dependencies.map { it.name })
        assertEquals(listOf("ModA"), modules[0].optionalDependencies.map { it.name })
        assertEquals("ModB", modules[1].name)
        assertTrue(modules[1].dependencies.isEmpty())
        assertTrue(modules[1].optionalDependencies.isEmpty())
    }

    @Test
    fun `single mapping document parses as one module`() {
        val yaml = """
            Name: SoloMod
            Version: 3.1.4
        """.trimIndent()
        val modules = EverestYaml.parseModules(yaml)
        assertEquals(1, modules.size)
        assertEquals("SoloMod", modules[0].name)
        assertEquals("3.1.4", modules[0].version)
    }

    @Test
    fun `malformed entries are skipped and version defaults`() {
        val yaml = """
            - Version: 1.0.0
            - just a string
            - Name: GoodMod
            - Name: AnotherMod
              Version: 2.0.0
        """.trimIndent()
        val modules = EverestYaml.parseModules(yaml)
        assertEquals(listOf("GoodMod", "AnotherMod"), modules.map { it.name })
        assertEquals("0.0.0", modules[0].version)
        assertEquals("2.0.0", modules[1].version)
    }

    @Test
    fun `BOM prefix is stripped`() {
        val yaml = "\uFEFF- Name: ModC\n  Version: 1.0.0\n"
        val modules = EverestYaml.parseModules(yaml)
        assertEquals(listOf("ModC"), modules.map { it.name })
    }

    @Test
    fun `duplicate keys do not throw`() {
        val yaml = """
            Name: ModD
            Name: ModD2
            Version: 1.0.0
        """.trimIndent()
        val modules = EverestYaml.parseModules(yaml)
        assertEquals(1, modules.size)
        assertTrue(modules[0].name in setOf("ModD", "ModD2"))
    }

    @Test
    fun `empty and scalar input yields no modules`() {
        assertTrue(EverestYaml.parseModules("").isEmpty())
        assertTrue(EverestYaml.parseModules("just a string").isEmpty())
    }

    @Test
    fun `non-scalar mapping key yields no modules`() {
        // snakeyaml-engine 3.0 enforces scalar mapping keys; such documents
        // must fail closed instead of producing a bogus module.
        val yaml = "? [a, b]\n: value\n"
        assertTrue(EverestYaml.parseModules(yaml).isEmpty())
    }

    @Test
    fun `load returns nested maps for update database shape`() {
        val yaml = """
            Mods:
              Everest: 1.6722.0
        """.trimIndent()
        val root = EverestYaml.load(yaml) as? Map<*, *>
        val mods = root?.get("Mods") as? Map<*, *>
        assertEquals("1.6722.0", mods?.get("Everest"))
    }
}
