package com.app.ralaunch.core.theme

import com.app.ralaunch.core.di.service.SettingsJson
import com.app.ralaunch.core.model.AppSettings
import com.app.ralaunch.core.model.DarkThemeStyle
import com.app.ralaunch.core.model.ThemeMode
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

/**
 * Flow: Claro → Escuro → AMOLED, persisting each choice to settings.json with the repository's own
 * JSON format, "restarting" (decoding from disk) and checking the rendered variant.
 */
class ThemePersistenceTest {

    private fun persistAndReload(file: File, settings: AppSettings): AppSettings {
        file.writeText(SettingsJson.encodeToString(settings))
        return SettingsJson.decodeFromString<AppSettings>(file.readText())
    }

    @Test
    fun `light to dark to amoled survives restart`() {
        val file = File(createTempDirectory("theme").toFile(), "settings.json")
        var settings = AppSettings()
        val flow = listOf(ThemeChoice.LIGHT, ThemeChoice.DARK, ThemeChoice.AMOLED)
        for (choice in flow) {
            settings = settings.copy(
                themeMode = choice.mode,
                darkThemeStyle = choice.darkStyle ?: settings.darkThemeStyle
            )
            val reloaded = persistAndReload(file, settings)
            for (systemDark in listOf(false, true)) {
                assertEquals(
                    "choice=$choice systemDark=$systemDark",
                    choice.variant,
                    resolveThemeVariant(reloaded.themeMode, reloaded.darkThemeStyle, systemDark)
                )
            }
            settings = reloaded
        }
    }

    @Test
    fun `follow system uses the chosen night style`() {
        val file = File(createTempDirectory("theme").toFile(), "settings.json")
        val reloaded = persistAndReload(
            file,
            AppSettings(themeMode = ThemeMode.FOLLOW_SYSTEM, darkThemeStyle = DarkThemeStyle.AMOLED)
        )
        assertEquals(ThemeVariant.LIGHT, resolveThemeVariant(reloaded.themeMode, reloaded.darkThemeStyle, false))
        assertEquals(ThemeVariant.AMOLED, resolveThemeVariant(reloaded.themeMode, reloaded.darkThemeStyle, true))
    }

    @Test
    fun `settings written before the redesign still load`() {
        val legacy = """{ "themeMode": "DARK", "themeColor": -10011996, "language": "auto" }"""
        val s = SettingsJson.decodeFromString<AppSettings>(legacy)
        assertEquals(ThemeMode.DARK, s.themeMode)
        assertEquals(DarkThemeStyle.STANDARD, s.darkThemeStyle)
        assertEquals(ThemeVariant.DARK, resolveThemeVariant(s.themeMode, s.darkThemeStyle, false))
    }

    /** Shape of the theme fields as older app versions know them (no AMOLED enum value). */
    @Serializable
    private data class LegacyThemeFields(val themeMode: ThemeMode = ThemeMode.LIGHT, val themeColor: Int = 0)

    @Test
    fun `amoled settings stay readable by older versions`() {
        val json = SettingsJson.encodeToString(
            AppSettings(themeMode = ThemeMode.DARK, darkThemeStyle = DarkThemeStyle.AMOLED)
        )
        val old = SettingsJson.decodeFromString<LegacyThemeFields>(json)
        assertEquals(ThemeMode.DARK, old.themeMode)
    }
}
