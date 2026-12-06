package com.app.ralaunch.feature.installer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lógica pura do registro da versão do Everest.
 *
 * Formato real verificado na GitHub API (EverestAPI/Everest, 2026-12-05):
 * as 86 releases mais recentes são todas `stable-1.<build>.0` — ex.
 * `stable-1.6722.0` é a build 6722, a mesma que o updater do Everest lista
 * como `version: 6722, branch: "stable"`.
 */
class EverestVersionRecordTest {

    // ---- parseTag: tags reais ----

    @Test
    fun `parseTag accepts the latest stable tag`() {
        assertEquals(
            EverestBuild(version = 6722, branch = "stable"),
            EverestVersionRecord.parseTag("stable-1.6722.0")
        )
    }

    @Test
    fun `parseTag accepts older stable tags`() {
        assertEquals(
            EverestBuild(version = 5009, branch = "stable"),
            EverestVersionRecord.parseTag("stable-1.5009.0")
        )
        assertEquals(
            EverestBuild(version = 3000, branch = "stable"),
            EverestVersionRecord.parseTag("stable-1.3000.0")
        )
    }

    @Test
    fun `parseTag accepts beta and dev branches`() {
        assertEquals(
            EverestBuild(version = 6724, branch = "beta"),
            EverestVersionRecord.parseTag("beta-1.6724.0")
        )
        assertEquals(
            EverestBuild(version = 6737, branch = "dev"),
            EverestVersionRecord.parseTag("dev-1.6737.0")
        )
    }

    // ---- parseTag: rejeita o que não é determinável ----

    @Test
    fun `parseTag rejects anything outside the verified format`() {
        listOf(
            null,
            "",
            "6722",
            "1.6722.0",
            "v1.6722.0",
            "stable-6722",
            "stable-1.6722",
            "stable-1.6722.0.1",
            "stable-1.6722.0-rc1",
            "stable-2.6722.0",
            "stable-1.abc.0",
            "stable-1.-1.0",
            "stable-1.99999999999999999999.0",
            "alpha-1.6722.0",
            " stable-1.6722.0",
            "stable-1.6722.0 "
        ).forEach { tag ->
            assertNull("tag '$tag' must not parse", EverestVersionRecord.parseTag(tag))
        }
    }

    // ---- parseFileName ----

    @Test
    fun `parseFileName accepts the downloaded file name`() {
        assertEquals(
            EverestBuild(version = 6722, branch = "stable"),
            EverestVersionRecord.parseFileName("Everest-stable-1.6722.0.zip")
        )
    }

    @Test
    fun `parseFileName accepts a full path and keeps the branch`() {
        assertEquals(
            EverestBuild(version = 6724, branch = "beta"),
            EverestVersionRecord.parseFileName("/storage/Downloads/Steam/Everest-beta-1.6724.0.zip")
        )
    }

    @Test
    fun `parseFileName rejects other file names`() {
        listOf(
            null,
            "",
            "Everest-1.6722.0.zip",
            "Everest-stable-1.6722.0.rar",
            "Everest-stable-1.6722.zip",
            "Everest-stable-6722.zip",
            "celeste.zip",
            "tModLoader-1.4.zip"
        ).forEach { name ->
            assertNull("file '$name' must not parse", EverestVersionRecord.parseFileName(name))
        }
    }

    // ---- encode/decode: mesmo schema que o Olympus lê ----

    @Test
    fun `encodeState writes the exact fields Olympus reads`() {
        val text = EverestVersionRecord.encodeState(
            EverestBuild(version = 6722, branch = "stable"),
            installedAt = 1_700_000_000_000L
        )
        assertTrue(text.contains("\"everestVersion\": 6722"))
        assertTrue(text.contains("\"everestBranch\": \"stable\""))
        assertTrue(text.contains("\"installedAt\": 1700000000000"))
    }

    @Test
    fun `decodeState reads back what encodeState wrote`() {
        val build = EverestBuild(version = 6722, branch = "stable")
        val text = EverestVersionRecord.encodeState(build, installedAt = 1_700_000_000_000L)
        assertEquals(build, EverestVersionRecord.decodeState(text))
    }

    @Test
    fun `decodeState reads the exact JSON the Olympus service writes`() {
        // Formato de EverestVersionService.OlympusState (prettyPrint).
        val olympusWritten = """
            {
                "everestVersion": 6722,
                "everestBranch": "stable",
                "installedAt": 1700000000000
            }
        """.trimIndent()
        assertEquals(
            EverestBuild(version = 6722, branch = "stable"),
            EverestVersionRecord.decodeState(olympusWritten)
        )
    }

    @Test
    fun `decodeState rejects invalid or version-less state`() {
        assertNull(EverestVersionRecord.decodeState(null))
        assertNull(EverestVersionRecord.decodeState(""))
        assertNull(EverestVersionRecord.decodeState("not json"))
        assertNull(EverestVersionRecord.decodeState("""{"everestBranch": "stable"}"""))
    }

    // ---- shouldRecord: nunca sobrescreve registro mais recente ----

    @Test
    fun `shouldRecord writes when there is no previous record`() {
        assertTrue(
            EverestVersionRecord.shouldRecord(
                existingText = null,
                build = EverestBuild(version = 6722, branch = "stable")
            )
        )
    }

    @Test
    fun `shouldRecord writes over an older build`() {
        val existing = EverestVersionRecord.encodeState(
            EverestBuild(version = 6000, branch = "stable"),
            installedAt = 1_600_000_000_000L
        )
        assertTrue(
            EverestVersionRecord.shouldRecord(
                existingText = existing,
                build = EverestBuild(version = 6722, branch = "stable")
            )
        )
    }

    @Test
    fun `shouldRecord preserves an equal or newer build`() {
        val equal = EverestVersionRecord.encodeState(
            EverestBuild(version = 6722, branch = "stable"),
            installedAt = 1_600_000_000_000L
        )
        val newer = EverestVersionRecord.encodeState(
            EverestBuild(version = 6800, branch = "stable"),
            installedAt = 1_600_000_000_000L
        )
        val build = EverestBuild(version = 6722, branch = "stable")
        assertEquals(false, EverestVersionRecord.shouldRecord(equal, build))
        assertEquals(false, EverestVersionRecord.shouldRecord(newer, build))
    }

    @Test
    fun `shouldRecord preserves an undecodable existing record`() {
        assertEquals(
            false,
            EverestVersionRecord.shouldRecord(
                existingText = """{"everestVersion": "unknown"}""",
                build = EverestBuild(version = 6722, branch = "stable")
            )
        )
    }

    @Test
    fun `stateTextToWrite returns null when preserving and text when writing`() {
        val build = EverestBuild(version = 6722, branch = "stable")
        assertNull(
            EverestVersionRecord.stateTextToWrite(
                existingText = EverestVersionRecord.encodeState(
                    EverestBuild(version = 6722, branch = "stable"),
                    installedAt = 1L
                ),
                build = build,
                installedAt = 2L
            )
        )
        val written = EverestVersionRecord.stateTextToWrite(
            existingText = null,
            build = build,
            installedAt = 2L
        )
        assertEquals(build, EverestVersionRecord.decodeState(written))
    }
}
