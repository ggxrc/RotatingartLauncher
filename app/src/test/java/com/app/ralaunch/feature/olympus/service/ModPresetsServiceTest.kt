package com.app.ralaunch.feature.olympus.service

import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.core.logging.contract.Logger
import com.app.ralaunch.feature.olympus.model.ModPreset
import com.app.ralaunch.feature.olympus.model.PresetMod
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ModPresetsServiceTest {

    @get:Rule
    val tempDir = TemporaryFolder()

    // AppLog cai no android.util.Log (stub na JVM) sem logger instalado:
    // o caminho de arquivo corrompido loga, então instala um no-op aqui.
    @Before
    fun setUp() {
        AppLog.install(NoOpLogger())
    }

    @After
    fun tearDown() {
        AppLog.reset()
    }

    private class NoOpLogger : Logger {
        override fun v(tag: String, message: String): Int = 0
        override fun v(tag: String, message: String, throwable: Throwable?): Int = 0
        override fun d(tag: String, message: String): Int = 0
        override fun d(tag: String, message: String, throwable: Throwable?): Int = 0
        override fun i(tag: String, message: String): Int = 0
        override fun i(tag: String, message: String, throwable: Throwable?): Int = 0
        override fun w(tag: String, message: String): Int = 0
        override fun w(tag: String, message: String, throwable: Throwable?): Int = 0
        override fun e(tag: String, message: String): Int = 0
        override fun e(tag: String, message: String, throwable: Throwable?): Int = 0
    }

    private fun preset(id: String, name: String) = ModPreset(
        id = id,
        name = name,
        enabledMods = listOf(
            PresetMod(fileName = "A.zip", moduleNames = listOf("A"), version = "1.0.0")
        ),
        createdAtMs = 100L,
        updatedAtMs = 200L
    )

    @Test
    fun `missing file reads as empty`() = runBlocking {
        assertTrue(ModPresetsService().listPresets(tempDir.root).isEmpty())
    }

    @Test
    fun `save and reload roundtrip`() = runBlocking {
        val service = ModPresetsService()
        service.savePreset(tempDir.root, preset("1", "Vanilla+"))
        service.savePreset(tempDir.root, preset("2", "Hard maps"))

        val loaded = ModPresetsService().listPresets(tempDir.root)
        assertEquals(listOf("Vanilla+", "Hard maps"), loaded.map { it.name })
        assertEquals("A.zip", loaded[0].enabledMods[0].fileName)
        assertEquals(listOf("A"), loaded[0].enabledMods[0].moduleNames)
    }

    @Test
    fun `save with same id replaces in place`() = runBlocking {
        val service = ModPresetsService()
        service.savePreset(tempDir.root, preset("1", "Pack"))
        service.savePreset(tempDir.root, preset("2", "Other"))
        service.savePreset(tempDir.root, preset("1", "Pack renamed"))

        val loaded = service.listPresets(tempDir.root)
        assertEquals(listOf("Pack renamed", "Other"), loaded.map { it.name })
    }

    @Test
    fun `delete removes only the given preset`() = runBlocking {
        val service = ModPresetsService()
        service.savePreset(tempDir.root, preset("1", "Pack"))
        service.savePreset(tempDir.root, preset("2", "Other"))
        service.deletePreset(tempDir.root, "1")

        assertEquals(listOf("Other"), service.listPresets(tempDir.root).map { it.name })
    }

    @Test
    fun `corrupt file reads as empty, not fatal`() = runBlocking {
        File(tempDir.root, ModPresetsService.PRESETS_FILE_NAME)
            .writeText("not json {", Charsets.UTF_8)

        assertTrue(ModPresetsService().listPresets(tempDir.root).isEmpty())
    }
}
