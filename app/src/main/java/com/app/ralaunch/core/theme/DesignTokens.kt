package com.app.ralaunch.core.theme

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Design tokens — the code mirror of `design.md` at the repository root.
 *
 * This file is pure Kotlin (no Compose / Android imports) so that the contrast audit and the
 * literal-color scan can run as plain JVM unit tests. Every color used by a screen must come from
 * here (through [AppTokens] / MaterialTheme in Compose). Values are ARGB `Long`s.
 */

/** The three rendered themes. `FOLLOW_SYSTEM` resolves to one of these at runtime. */
enum class ThemeVariant { LIGHT, DARK, AMOLED }

/** Semantic color roles. Names follow design.md (`bg.canvas` → [bgCanvas], …). */
data class ColorTokens(
    val bgCanvas: Long,
    val bgSurface: Long,
    val bgElevated: Long,
    val bgSunken: Long,
    val textPrimary: Long,
    val textSecondary: Long,
    val textMuted: Long,
    val borderSubtle: Long,
    val borderStrong: Long,
    val accentPrimary: Long,
    val accentOnPrimary: Long,
    val accentContainer: Long,
    val accentOnContainer: Long,
    val statusSuccess: Long,
    val statusOnSuccess: Long,
    val statusWarning: Long,
    val statusOnWarning: Long,
    val statusError: Long,
    val statusOnError: Long,
    val statusErrorContainer: Long,
    val statusOnErrorContainer: Long,
    /** Dimming layer behind modals / sheets. */
    val scrim: Long,
    /** Skeleton (loading) base and highlight. */
    val skeletonBase: Long,
    val skeletonHighlight: Long,
)

object DesignTokens {

    /** Default accent seed ("Lagoon"). */
    const val DEFAULT_ACCENT_SEED: Int = 0xFF00727C.toInt()

    /** Accent seed shipped as default before the redesign; treated as "use the default". */
    const val LEGACY_DEFAULT_SEED: Int = 0xFF6750A4.toInt()

    val Light = ColorTokens(
        bgCanvas = 0xFFF7F8FA,
        bgSurface = 0xFFFFFFFF,
        bgElevated = 0xFFFFFFFF,
        bgSunken = 0xFFEEF0F4,
        textPrimary = 0xFF111318,
        textSecondary = 0xFF454A55,
        textMuted = 0xFF5C6270,
        borderSubtle = 0xFFE1E4EA,
        borderStrong = 0xFF7D8390,
        accentPrimary = 0xFF00727C,
        accentOnPrimary = 0xFFFFFFFF,
        accentContainer = 0xFFD6EFF0,
        accentOnContainer = 0xFF00363B,
        statusSuccess = 0xFF1B7A3E,
        statusOnSuccess = 0xFFFFFFFF,
        statusWarning = 0xFF8A5700,
        statusOnWarning = 0xFFFFFFFF,
        statusError = 0xFFB3261E,
        statusOnError = 0xFFFFFFFF,
        statusErrorContainer = 0xFFFCE4E2,
        statusOnErrorContainer = 0xFF5C0F0A,
        scrim = 0x66111318,
        skeletonBase = 0xFFE9ECF1,
        skeletonHighlight = 0xFFF5F6F9,
    )

    val Dark = ColorTokens(
        bgCanvas = 0xFF111318,
        bgSurface = 0xFF181B21,
        bgElevated = 0xFF20242B,
        bgSunken = 0xFF272B33,
        textPrimary = 0xFFE8EAEF,
        textSecondary = 0xFFB3B8C2,
        textMuted = 0xFF8F95A1,
        borderSubtle = 0xFF2B2F38,
        borderStrong = 0xFF737986,
        accentPrimary = 0xFF62C3C7,
        accentOnPrimary = 0xFF062A2D,
        accentContainer = 0xFF163A3D,
        accentOnContainer = 0xFFBDE9EA,
        statusSuccess = 0xFF6FCB8C,
        statusOnSuccess = 0xFF06290F,
        statusWarning = 0xFFE5B458,
        statusOnWarning = 0xFF2E1E00,
        statusError = 0xFFFF8E85,
        statusOnError = 0xFF3A0905,
        statusErrorContainer = 0xFF3A1A18,
        statusOnErrorContainer = 0xFFFFD9D5,
        scrim = 0x99000000,
        skeletonBase = 0xFF20242B,
        skeletonHighlight = 0xFF2A2F37,
    )

    val Amoled = ColorTokens(
        bgCanvas = 0xFF000000,
        bgSurface = 0xFF0A0A0C,
        bgElevated = 0xFF121216,
        bgSunken = 0xFF1A1A1F,
        textPrimary = 0xFFECEDF0,
        textSecondary = 0xFFB0B3BB,
        textMuted = 0xFF8A8D96,
        borderSubtle = 0xFF26262D,
        borderStrong = 0xFF686B75,
        accentPrimary = 0xFF6CD0D3,
        accentOnPrimary = 0xFF062A2D,
        accentContainer = 0xFF0F2A2C,
        accentOnContainer = 0xFFC2EEEF,
        statusSuccess = 0xFF72D190,
        statusOnSuccess = 0xFF06290F,
        statusWarning = 0xFFE9B95C,
        statusOnWarning = 0xFF2E1E00,
        statusError = 0xFFFF938A,
        statusOnError = 0xFF3A0905,
        statusErrorContainer = 0xFF2A1210,
        statusOnErrorContainer = 0xFFFFD9D5,
        scrim = 0xB3000000,
        skeletonBase = 0xFF121216,
        skeletonHighlight = 0xFF1C1C22,
    )

    fun palette(variant: ThemeVariant): ColorTokens = when (variant) {
        ThemeVariant.LIGHT -> Light
        ThemeVariant.DARK -> Dark
        ThemeVariant.AMOLED -> Amoled
    }

    /**
     * Palette with the accent derived from a user-chosen seed. Hue (and a clamped saturation) come
     * from the seed; lightness is searched so that the accent keeps >= 4.5:1 against every
     * background step and against its on-color. The default seed returns the hand-tuned palette.
     */
    fun palette(variant: ThemeVariant, seed: Int): ColorTokens {
        val base = palette(variant)
        if (seed == DEFAULT_ACCENT_SEED || seed == LEGACY_DEFAULT_SEED) return base
        val hsl = Wcag.argbToHsl(seed.toLong() and 0xFFFFFFFFL)
        val hue = hsl[0]
        // Achromatic seeds (greys, black, white) fall back to the default accent.
        if (hsl[1] < 0.12f) return base
        val backgrounds = listOf(base.bgCanvas, base.bgSurface, base.bgElevated, base.bgSunken)
        return if (variant == ThemeVariant.LIGHT) {
            val sat = hsl[1].coerceIn(0.45f, 0.85f)
            var l = 0.42f
            var accent = Wcag.hslToArgb(hue, sat, l)
            while (l > 0.10f && (backgrounds.any { Wcag.contrast(accent, it) < 4.6 } ||
                    Wcag.contrast(accent, base.accentOnPrimary) < 4.6)) {
                l -= 0.01f
                accent = Wcag.hslToArgb(hue, sat, l)
            }
            base.copy(
                accentPrimary = accent,
                accentContainer = Wcag.hslToArgb(hue, sat * 0.6f, 0.92f),
                accentOnContainer = Wcag.hslToArgb(hue, sat, 0.16f),
            )
        } else {
            // Dark & AMOLED: desaturated for eye comfort.
            val sat = (hsl[1] * 0.75f).coerceIn(0.30f, 0.62f)
            val onAccent = Wcag.hslToArgb(hue, 0.6f, 0.10f)
            var l = 0.66f
            var accent = Wcag.hslToArgb(hue, sat, l)
            while (l < 0.92f && (backgrounds.any { Wcag.contrast(accent, it) < 4.6 } ||
                    Wcag.contrast(accent, onAccent) < 4.6)) {
                l += 0.01f
                accent = Wcag.hslToArgb(hue, sat, l)
            }
            val containerL = if (variant == ThemeVariant.AMOLED) 0.11f else 0.17f
            base.copy(
                accentPrimary = accent,
                accentOnPrimary = onAccent,
                accentContainer = Wcag.hslToArgb(hue, sat * 0.6f, containerL),
                accentOnContainer = Wcag.hslToArgb(hue, sat, 0.88f),
            )
        }
    }

    // ==================== Non-theme fixed tokens ====================

    /**
     * Fixed-scheme surfaces that intentionally do not follow the app theme: they sit on top of game
     * frames or art (always dark context). Documented in design.md §7.
     */
    object Overlay {
        /** Text / icons over imagery or the game frame. */
        const val ON_MEDIA: Long = 0xFFFFFFFF
        const val ON_MEDIA_SECONDARY: Long = 0xCCFFFFFF
        const val ON_MEDIA_MUTED: Long = 0x99FFFFFF
        const val MEDIA_SCRIM: Long = 0xFF000000
        /** Hairline drawn on top of media. */
        const val MEDIA_HAIRLINE: Long = 0x33FFFFFF
        /** Editor canvas behind control layouts (a neutral "game frame" stand-in). */
        const val EDITOR_CANVAS: Long = 0xFF2D2D2D
        /** Checkerboard for transparency previews. */
        const val CHECKER_DARK: Long = 0xFF404040
        const val CHECKER_LIGHT: Long = 0xFF606060
        /** Virtual control defaults (persisted in control layouts). */
        const val CONTROL_TEXT: Long = 0xFFFFFFFF
        const val CONTROL_BG: Long = 0xFF2A2A2A
        const val CONTROL_STROKE: Long = 0xFFAAAAAA
        const val JOYSTICK_BG: Long = 0xFF1A1A1A
        const val JOYSTICK_STROKE: Long = 0xFF888888
        const val JOYSTICK_KNOB_ACTIVE: Long = 0xFF00A3AD
        const val JOYSTICK_KNOB_DARK: Long = 0xFF7D7D7D
        const val JOYSTICK_KNOB_LIGHT: Long = 0xFFCCCCCC
        const val CONTROL_ACTIVE: Long = 0xCCFFFFFF
        const val RADIAL_DIVIDER: Long = 0x66FFFFFF
        const val RADIAL_SELECTED: Long = 0x99FFFFFF
        /** Radial-menu accent (selection ring / index chip). */
        const val RADIAL_ACCENT: Long = 0xFF42A5F5
        /** Snap guides in the layout editor. */
        const val SNAP_LINE: Long = 0xCC00E5FF
        /** Secondary FPS-overlay text. */
        const val FPS_SECONDARY: Long = 0xFFC8C8C8
        /** Debug log overlay levels (read over the game frame). */
        const val LOG_ERROR: Long = 0xCCFF5252
        const val LOG_WARN: Long = 0xBBFF9800
        const val LOG_INFO: Long = 0x9980CBC4
        const val LOG_DEBUG: Long = 0x8890CAF9
        const val LOG_VERBOSE: Long = 0x66BDBDBD
    }

    /** Sponsors wall: a starfield illustration, always dark. */
    object Illustration {
        const val SKY: Long = 0xFF000000
        val STARS: List<Long> = listOf(0xFFFFFFFF, 0xFFE8E8FF, 0xFFFFF8E8)
        val TWINKLE: List<Long> = listOf(0xFFFFFFFF, 0xFFFFFF99, 0xFFCCCCFF)
        val SHOOTING: List<Long> = listOf(0xFFFFFFFF, 0xFFFFD700, 0xFF87CEEB)
        val CONFETTI: List<Long> = listOf(0xFFFFD700, 0xFFFF6B9D, 0xFF4ECDC4, 0xFFB48DEF, 0xFFFFE66D, 0xFFFFFFFF)
        val SPARKS: List<Long> = listOf(0xFFFF6B9D, 0xFFFFD700, 0xFF4ECDC4, 0xFFB48DEF)
        const val GOLD: Long = 0xFFFFD700
        const val FALLBACK_TIER: Long = 0xFFFFFFFF
    }

    /** Color-picker preset swatches: user content, not theme. */
    val PickerSwatches: List<Long> = listOf(
        0xFF000000, 0xFFFFFFFF, 0xFF393E46, 0xFF00ADB5,
        0xFF355C7D, 0xFF8C82FC, 0xFF00B8A9, 0xFF71C9CE,
        0xFFFF2E63, 0xFFF6416C, 0xFFFC5185, 0xFFF38181,
        0xFFFF9A00, 0xFFFFD460, 0xFFAA96DA, 0xFFB83B5E,
    )

    /** ARGB Int of [color] with its alpha replaced by [alpha] (0..255). */
    fun withAlpha(color: Long, alpha: Int): Int =
        ((alpha.coerceIn(0, 255)) shl 24) or (color.toInt() and 0x00FFFFFF)

    // ==================== Spacing / radius / elevation (dp) ====================

    object Space {
        const val XXS = 2
        const val XS = 4
        const val S = 8
        const val M = 12
        const val L = 16
        const val XL = 24
        const val XXL = 32
        const val XXXL = 48
        /** Page margin in landscape. */
        const val PAGE = 24
        /** Minimum touch target. */
        const val TOUCH = 48
    }

    object Radius {
        const val SM = 6
        const val MD = 10
        const val LG = 16
        const val XL = 24
        const val PILL = 999
    }
}

/** WCAG 2.x relative luminance / contrast helpers (sRGB). */
object Wcag {
    private fun channel(c: Int): Double {
        val s = c / 255.0
        return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }

    fun luminance(argb: Long): Double {
        val r = ((argb shr 16) and 0xFF).toInt()
        val g = ((argb shr 8) and 0xFF).toInt()
        val b = (argb and 0xFF).toInt()
        return 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b)
    }

    /** Composite a (possibly translucent) foreground over an opaque background. */
    fun over(fg: Long, bg: Long): Long {
        val a = ((fg shr 24) and 0xFF) / 255.0
        fun mix(shift: Int): Long {
            val f = (fg shr shift) and 0xFF
            val b = (bg shr shift) and 0xFF
            return Math.round(f * a + b * (1 - a)).coerceIn(0, 255)
        }
        return (0xFFL shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    fun contrast(a: Long, b: Long): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    fun argbToHsl(argb: Long): FloatArray {
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        val l = (mx + mn) / 2f
        if (mx == mn) return floatArrayOf(0f, 0f, l)
        val d = mx - mn
        val s = if (l > 0.5f) d / (2f - mx - mn) else d / (mx + mn)
        val h = when (mx) {
            r -> ((g - b) / d + (if (g < b) 6f else 0f)) * 60f
            g -> ((b - r) / d + 2f) * 60f
            else -> ((r - g) / d + 4f) * 60f
        }
        return floatArrayOf(h, s, l)
    }

    fun hslToArgb(h: Float, s: Float, l: Float): Long {
        val c = (1f - abs(2f * l - 1f)) * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = l - c / 2f
        val (r, g, b) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        fun to8(v: Float): Long = Math.round((v + m).coerceIn(0f, 1f) * 255f).toLong()
        return (0xFFL shl 24) or (to8(r) shl 16) or (to8(g) shl 8) or to8(b)
    }
}
