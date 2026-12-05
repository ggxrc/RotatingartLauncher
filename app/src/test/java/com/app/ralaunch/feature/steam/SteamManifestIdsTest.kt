package com.app.ralaunch.feature.steam

import com.app.ralaunch.feature.steam.data.SteamManifestIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SteamManifestIdsTest {

    @Test
    fun `parses depot config manifest ids`() {
        val parsed = SteamManifestIds.parse(
            """{"installedManifestIDs":{"504230":123456789,"105600":987654321}}"""
        )
        assertEquals(mapOf(504230 to 123456789L, 105600 to 987654321L), parsed)
    }

    @Test
    fun `invalid or missing config parses empty`() {
        assertEquals(emptyMap<Int, Long>(), SteamManifestIds.parse(null))
        assertEquals(emptyMap<Int, Long>(), SteamManifestIds.parse(""))
        assertEquals(emptyMap<Int, Long>(), SteamManifestIds.parse("not json"))
        assertEquals(emptyMap<Int, Long>(), SteamManifestIds.parse("{}"))
        assertEquals(emptyMap<Int, Long>(), SteamManifestIds.parse("""{"installedManifestIDs":{}}"""))
    }

    @Test
    fun `ignores non numeric depot ids and non numeric manifest ids`() {
        val parsed = SteamManifestIds.parse(
            """{"installedManifestIDs":{"abc":123,"504230":"not-a-number","105600":42}}"""
        )
        assertEquals(mapOf(105600 to 42L), parsed)
    }

    @Test
    fun `manifest change detection compares maps`() {
        val before = mapOf(504230 to 1L)
        assertFalse(SteamManifestIds.manifestsChanged(before, mapOf(504230 to 1L)))
        assertTrue(SteamManifestIds.manifestsChanged(before, mapOf(504230 to 2L)))
        assertTrue(SteamManifestIds.manifestsChanged(before, mapOf(504230 to 1L, 105600 to 3L)))
        assertTrue(SteamManifestIds.manifestsChanged(emptyMap(), mapOf(504230 to 1L)))
    }

    @Test
    fun `file signature detects rewrites`() {
        val dir = Files.createTempDirectory("steam-signature-test").toFile()
        try {
            val file = File(dir, "Celeste.exe")
            assertEquals(null, SteamManifestIds.fileSignature(file))
            file.writeText("v1")
            val before = SteamManifestIds.fileSignature(file)
            assertFalse(SteamManifestIds.signaturesChanged(before, before))
            // Mesmo conteúdo, mtime novo: o downloader não reescreveria, mas a
            // assinatura muda — o teste só garante que a comparação funciona.
            file.setLastModified(System.currentTimeMillis() + 60_000)
            assertTrue(
                SteamManifestIds.signaturesChanged(
                    before, SteamManifestIds.fileSignature(file)
                )
            )
            file.writeText("v2-longer")
            assertTrue(
                SteamManifestIds.signaturesChanged(
                    before, SteamManifestIds.fileSignature(file)
                )
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `reads manifest ids from install dir config file`() {
        val dir = Files.createTempDirectory("steam-manifest-test").toFile()
        try {
            assertTrue(SteamManifestIds.readInstalledManifestIds(dir).isEmpty())
            assertFalse(SteamManifestIds.hasSteamManifestRecord(dir))
            val configDir = File(dir, SteamManifestIds.CONFIG_DIR).apply { mkdirs() }
            File(configDir, "depot.config").writeText(
                """{"installedManifestIDs":{"504230":777}}"""
            )
            assertEquals(mapOf(504230 to 777L), SteamManifestIds.readInstalledManifestIds(dir))
            assertTrue(SteamManifestIds.hasSteamManifestRecord(dir))
        } finally {
            dir.deleteRecursively()
        }
    }
}
