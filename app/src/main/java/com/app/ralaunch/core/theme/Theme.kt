package com.app.ralaunch.core.theme

import androidx.compose.material3.LocalContentColor

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.drawable.ColorDrawable
import android.os.SystemClock
import android.view.Choreographer
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.app.ralaunch.core.model.BackgroundType
import com.app.ralaunch.core.model.DarkThemeStyle
import com.app.ralaunch.core.model.ThemeMode
import dev.chrisbanes.haze.HazeState

// ==================== Haze 全局状态 ====================

/**
 * 全局 HazeState CompositionLocal
 * 用于在组件树中共享模糊源状态，实现跨组件毛玻璃效果
 */
val LocalHazeState = staticCompositionLocalOf<HazeState?> { null }

// ==================== Semantic tokens → Material 3 ====================

val LocalAppColors = staticCompositionLocalOf { DesignTokens.Light.toCompose(ThemeVariant.LIGHT) }

/** Entry point for semantic tokens inside composables: `AppTokens.colors.bgSurface`. */
object AppTokens {
    val colors: AppColorTokens
        @Composable
        get() = LocalAppColors.current
}

/**
 * Maps semantic tokens onto Material 3 roles so every stock component (buttons, switches,
 * dialogs, sliders…) is themed by the same source. See design.md §3 for the mapping.
 */
internal fun AppColorTokens.toMaterialScheme(): ColorScheme =
    if (isDark) darkColorScheme(
        primary = accentPrimary,
        onPrimary = accentOnPrimary,
        primaryContainer = accentContainer,
        onPrimaryContainer = accentOnContainer,
        inversePrimary = accentPrimary,
        secondary = textSecondary,
        onSecondary = bgSurface,
        secondaryContainer = bgSunken,
        onSecondaryContainer = textPrimary,
        tertiary = statusSuccess,
        onTertiary = statusOnSuccess,
        tertiaryContainer = bgSunken,
        onTertiaryContainer = textPrimary,
        background = bgCanvas,
        onBackground = textPrimary,
        surface = bgCanvas,
        onSurface = textPrimary,
        surfaceVariant = bgSunken,
        onSurfaceVariant = textSecondary,
        surfaceTint = Color.Transparent,
        inverseSurface = textPrimary,
        inverseOnSurface = bgCanvas,
        error = statusError,
        onError = statusOnError,
        errorContainer = statusErrorContainer,
        onErrorContainer = statusOnErrorContainer,
        outline = borderStrong,
        outlineVariant = borderSubtle,
        scrim = scrim.copy(alpha = 1f),
        surfaceBright = bgElevated,
        surfaceContainer = bgSurface,
        surfaceContainerHigh = bgElevated,
        surfaceContainerHighest = bgSunken,
        surfaceContainerLow = bgSurface,
        surfaceContainerLowest = bgCanvas,
        surfaceDim = bgCanvas,
    ) else lightColorScheme(
        primary = accentPrimary,
        onPrimary = accentOnPrimary,
        primaryContainer = accentContainer,
        onPrimaryContainer = accentOnContainer,
        inversePrimary = accentPrimary,
        secondary = textSecondary,
        onSecondary = bgSurface,
        secondaryContainer = bgSunken,
        onSecondaryContainer = textPrimary,
        tertiary = statusSuccess,
        onTertiary = statusOnSuccess,
        tertiaryContainer = bgSunken,
        onTertiaryContainer = textPrimary,
        background = bgCanvas,
        onBackground = textPrimary,
        surface = bgCanvas,
        onSurface = textPrimary,
        surfaceVariant = bgSunken,
        onSurfaceVariant = textSecondary,
        surfaceTint = Color.Transparent,
        inverseSurface = textPrimary,
        inverseOnSurface = bgCanvas,
        error = statusError,
        onError = statusOnError,
        errorContainer = statusErrorContainer,
        onErrorContainer = statusOnErrorContainer,
        outline = borderStrong,
        outlineVariant = borderSubtle,
        scrim = scrim.copy(alpha = 1f),
        surfaceBright = bgElevated,
        surfaceContainer = bgSurface,
        surfaceContainerHigh = bgElevated,
        surfaceContainerHighest = bgSunken,
        surfaceContainerLow = bgSurface,
        surfaceContainerLowest = bgCanvas,
        surfaceDim = bgCanvas,
    )

/**
 * Legacy extended colors, now derived from the semantic tokens (kept for existing call sites).
 */
data class ExtendedColors(
    val gameCardBackground: Color,
    val gameCardBorder: Color,
    val success: Color,
    val onSuccess: Color,
    val warning: Color,
    val onWarning: Color,
    val glassOverlay: Color,
    val glassBorder: Color,
    val glassSurface: Color,
    val glowPrimary: Color,
    val glowPrimaryIntense: Color,
    val glowSecondary: Color,
    val glowSuccess: Color
)

private fun AppColorTokens.toExtended() = ExtendedColors(
    gameCardBackground = bgSurface,
    gameCardBorder = borderSubtle,
    success = statusSuccess,
    onSuccess = statusOnSuccess,
    warning = statusWarning,
    onWarning = statusOnWarning,
    // Translucent surfaces used only over custom image/video backgrounds.
    glassOverlay = bgSurface.copy(alpha = 0.72f),
    glassBorder = borderSubtle,
    glassSurface = bgSurface.copy(alpha = 0.86f),
    glowPrimary = accentPrimary.copy(alpha = 0.24f),
    glowPrimaryIntense = accentPrimary.copy(alpha = 0.4f),
    glowSecondary = textSecondary.copy(alpha = 0.2f),
    glowSuccess = statusSuccess.copy(alpha = 0.24f)
)

val LocalExtendedColors = staticCompositionLocalOf {
    DesignTokens.Light.toCompose(ThemeVariant.LIGHT).toExtended()
}

/** Time of the last theme request, used to measure switch latency (see ThemeSwitchTelemetry). */
object ThemeSwitchTelemetry {
    @Volatile
    var requestedAtMs: Long = 0L

    @Volatile
    var lastLatencyMs: Long = -1L

    fun markRequested() {
        requestedAtMs = SystemClock.uptimeMillis()
    }
}

private fun Context.findActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

/**
 * App theme.
 *
 * @param themeMode persisted mode (light / dark / follow system)
 * @param darkThemeStyle graphite or AMOLED; applies to DARK and to the night half of FOLLOW_SYSTEM
 * @param themeColor accent seed (ARGB); contrast is enforced by [DesignTokens.palette]
 */
@Composable
fun RaLaunchTheme(
    themeMode: ThemeMode = ThemeMode.FOLLOW_SYSTEM,
    themeColor: Int = DesignTokens.DEFAULT_ACCENT_SEED,
    darkThemeStyle: DarkThemeStyle = DarkThemeStyle.STANDARD,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val variant = resolveThemeVariant(themeMode, darkThemeStyle, darkTheme)
    val tokens = remember(variant, themeColor) {
        DesignTokens.palette(variant, themeColor).toCompose(variant)
    }
    val colorScheme = remember(tokens) { tokens.toMaterialScheme() }
    val extended = remember(tokens) { tokens.toExtended() }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !tokens.isDark
            controller.isAppearanceLightNavigationBars = !tokens.isDark
            // Root background follows the theme unless a custom image/video is shown behind Compose.
            if (AppThemeState.backgroundType.value == BackgroundType.DEFAULT) {
                window.setBackgroundDrawable(ColorDrawable(tokens.bgCanvas.toArgb()))
            }
            val requested = ThemeSwitchTelemetry.requestedAtMs
            if (requested > 0L) {
                ThemeSwitchTelemetry.requestedAtMs = 0L
                // Next vsync = the frame carrying the new theme has been drawn.
                Choreographer.getInstance().postFrameCallback {
                    ThemeSwitchTelemetry.lastLatencyMs = SystemClock.uptimeMillis() - requested
                    android.util.Log.i(
                        "ThemeSwitch",
                        "latency_ms=${ThemeSwitchTelemetry.lastLatencyMs} variant=$variant"
                    )
                }
            }
        }
    }

    CompositionLocalProvider(
        LocalAppColors provides tokens,
        LocalExtendedColors provides extended,
        LocalContentColor provides tokens.textPrimary
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = AppShapes,
            content = content
        )
    }
}

/**
 * 获取扩展颜色
 */
object RaLaunchTheme {
    val extendedColors: ExtendedColors
        @Composable
        get() = LocalExtendedColors.current
}

/**
 * [RaLaunchTheme] bound to the persisted preference ([AppThemeState], hydrated synchronously from
 * settings.json in Application.onCreate before any activity renders — no wrong-theme flash).
 * Updates are live: changing the preference recomposes in place, the navigation stack is kept.
 */
@Composable
fun RaLaunchAppTheme(content: @Composable () -> Unit) {
    val themeMode by AppThemeState.themeMode.collectAsState()
    val darkStyle by AppThemeState.darkThemeStyle.collectAsState()
    val themeColor by AppThemeState.themeColor.collectAsState()
    RaLaunchTheme(
        themeMode = themeMode,
        themeColor = themeColor,
        darkThemeStyle = darkStyle,
        content = content
    )
}
