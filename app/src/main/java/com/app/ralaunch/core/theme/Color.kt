package com.app.ralaunch.core.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Compose view of [ColorTokens]. Screens read these through `AppTokens.colors` (or the Material
 * color scheme that is derived from them) — never through literal colors.
 */
@Immutable
data class AppColorTokens(
    val variant: ThemeVariant,
    val bgCanvas: Color,
    val bgSurface: Color,
    val bgElevated: Color,
    val bgSunken: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val borderSubtle: Color,
    val borderStrong: Color,
    val accentPrimary: Color,
    val accentOnPrimary: Color,
    val accentContainer: Color,
    val accentOnContainer: Color,
    val statusSuccess: Color,
    val statusOnSuccess: Color,
    val statusWarning: Color,
    val statusOnWarning: Color,
    val statusError: Color,
    val statusOnError: Color,
    val statusErrorContainer: Color,
    val statusOnErrorContainer: Color,
    val scrim: Color,
    val skeletonBase: Color,
    val skeletonHighlight: Color,
) {
    val isDark: Boolean get() = variant != ThemeVariant.LIGHT

    /** AMOLED separates layers with hairlines instead of shadows (design.md §6). */
    val usesHairlineElevation: Boolean get() = variant != ThemeVariant.LIGHT
}

fun Long.toColor(): Color = Color(this)

fun ColorTokens.toCompose(variant: ThemeVariant) = AppColorTokens(
    variant = variant,
    bgCanvas = bgCanvas.toColor(),
    bgSurface = bgSurface.toColor(),
    bgElevated = bgElevated.toColor(),
    bgSunken = bgSunken.toColor(),
    textPrimary = textPrimary.toColor(),
    textSecondary = textSecondary.toColor(),
    textMuted = textMuted.toColor(),
    borderSubtle = borderSubtle.toColor(),
    borderStrong = borderStrong.toColor(),
    accentPrimary = accentPrimary.toColor(),
    accentOnPrimary = accentOnPrimary.toColor(),
    accentContainer = accentContainer.toColor(),
    accentOnContainer = accentOnContainer.toColor(),
    statusSuccess = statusSuccess.toColor(),
    statusOnSuccess = statusOnSuccess.toColor(),
    statusWarning = statusWarning.toColor(),
    statusOnWarning = statusOnWarning.toColor(),
    statusError = statusError.toColor(),
    statusOnError = statusOnError.toColor(),
    statusErrorContainer = statusErrorContainer.toColor(),
    statusOnErrorContainer = statusOnErrorContainer.toColor(),
    scrim = scrim.toColor(),
    skeletonBase = skeletonBase.toColor(),
    skeletonHighlight = skeletonHighlight.toColor(),
)

/** Fixed (non-theme) colors for media overlays, game controls and illustrations. */
object OverlayColors {
    val onMedia = DesignTokens.Overlay.ON_MEDIA.toColor()
    val onMediaSecondary = DesignTokens.Overlay.ON_MEDIA_SECONDARY.toColor()
    val onMediaMuted = DesignTokens.Overlay.ON_MEDIA_MUTED.toColor()
    val mediaScrim = DesignTokens.Overlay.MEDIA_SCRIM.toColor()
    val mediaHairline = DesignTokens.Overlay.MEDIA_HAIRLINE.toColor()
    val editorCanvas = DesignTokens.Overlay.EDITOR_CANVAS.toColor()
    val checkerDark = DesignTokens.Overlay.CHECKER_DARK.toColor()
    val checkerLight = DesignTokens.Overlay.CHECKER_LIGHT.toColor()
    val logError = DesignTokens.Overlay.LOG_ERROR.toColor()
    val logWarn = DesignTokens.Overlay.LOG_WARN.toColor()
    val logInfo = DesignTokens.Overlay.LOG_INFO.toColor()
    val logDebug = DesignTokens.Overlay.LOG_DEBUG.toColor()
    val logVerbose = DesignTokens.Overlay.LOG_VERBOSE.toColor()
}

/** Extension kept for existing call sites: from ARGB Int to Color. */
fun Int.toComposeColor(): Color = Color(this)
