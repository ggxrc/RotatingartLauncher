package com.app.ralaunch.core.theme

import com.app.ralaunch.core.model.DarkThemeStyle
import com.app.ralaunch.core.model.ThemeMode

/**
 * The user's theme choice as persisted (`themeMode` + `darkThemeStyle`), resolved to the variant
 * that is actually rendered. Pure function: covered by unit tests.
 */
fun resolveThemeVariant(
    mode: ThemeMode,
    darkStyle: DarkThemeStyle,
    systemDark: Boolean
): ThemeVariant {
    val dark = when (mode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.FOLLOW_SYSTEM -> systemDark
    }
    if (!dark) return ThemeVariant.LIGHT
    return if (darkStyle == DarkThemeStyle.AMOLED) ThemeVariant.AMOLED else ThemeVariant.DARK
}

/** The three explicit choices offered by the theme picker, mapped to the persisted pair. */
enum class ThemeChoice(val mode: ThemeMode, val darkStyle: DarkThemeStyle?, val variant: ThemeVariant) {
    LIGHT(ThemeMode.LIGHT, null, ThemeVariant.LIGHT),
    DARK(ThemeMode.DARK, DarkThemeStyle.STANDARD, ThemeVariant.DARK),
    AMOLED(ThemeMode.DARK, DarkThemeStyle.AMOLED, ThemeVariant.AMOLED);
}
