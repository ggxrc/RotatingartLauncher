package com.app.ralaunch.core.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Type scale — design.md §4.
 *
 * Display and Title use the system condensed sans (Roboto Condensed on stock Android): narrow,
 * tall caps that read like a game-box spine and fit long game titles in landscape panes without
 * shipping a font file. Section/Body/Caption/Label use the system sans.
 */
private val condensedName = DeviceFontFamilyName("sans-serif-condensed")

val CondensedFamily = FontFamily(
    Font(condensedName, FontWeight.Normal),
    Font(condensedName, FontWeight.Medium),
    Font(condensedName, FontWeight.SemiBold),
)

val TextFamily: FontFamily = FontFamily.SansSerif

private fun display(size: Int, line: Int, tracking: Double) = TextStyle(
    fontFamily = CondensedFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.sp
)

private fun title(size: Int, line: Int, tracking: Double) = TextStyle(
    fontFamily = CondensedFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.sp
)

private fun text(size: Int, line: Int, weight: FontWeight, tracking: Double) = TextStyle(
    fontFamily = TextFamily,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.sp
)

val Typography = Typography(
    // Display
    displayLarge = display(40, 44, -0.6),
    displayMedium = display(34, 38, -0.4),
    displaySmall = display(28, 32, -0.3),
    // Title
    headlineLarge = title(26, 30, -0.2),
    headlineMedium = title(24, 28, -0.2),
    headlineSmall = title(22, 26, -0.1),
    // Section
    titleLarge = text(18, 24, FontWeight.SemiBold, -0.1),
    titleMedium = text(16, 22, FontWeight.SemiBold, 0.0),
    titleSmall = text(15, 20, FontWeight.SemiBold, 0.1),
    // Body / Caption
    bodyLarge = text(15, 22, FontWeight.Normal, 0.1),
    bodyMedium = text(14, 20, FontWeight.Normal, 0.15),
    bodySmall = text(12, 16, FontWeight.Normal, 0.25),
    // Label
    labelLarge = text(14, 18, FontWeight.Medium, 0.1),
    labelMedium = text(13, 16, FontWeight.Medium, 0.2),
    labelSmall = text(11, 14, FontWeight.Medium, 0.4),
)
