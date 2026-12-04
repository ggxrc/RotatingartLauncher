package com.app.ralaunch.core.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Radius scale — design.md §5. sm 6 · md 10 · lg 16 · xl 24 · pill.
 * Radius grows with container size: chips/inputs sm, rows & tiles md, cards & panels lg, sheets xl.
 */
object AppRadius {
    val sm = RoundedCornerShape(DesignTokens.Radius.SM.dp)
    val md = RoundedCornerShape(DesignTokens.Radius.MD.dp)
    val lg = RoundedCornerShape(DesignTokens.Radius.LG.dp)
    val xl = RoundedCornerShape(DesignTokens.Radius.XL.dp)
    val pill = RoundedCornerShape(percent = 50)
}

val AppShapes = Shapes(
    extraSmall = AppRadius.sm,
    small = AppRadius.sm,
    medium = AppRadius.md,
    large = AppRadius.lg,
    extraLarge = AppRadius.xl
)
