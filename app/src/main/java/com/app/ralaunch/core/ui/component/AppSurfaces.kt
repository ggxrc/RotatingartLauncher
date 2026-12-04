package com.app.ralaunch.core.ui.component

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.app.ralaunch.core.model.BackgroundType
import com.app.ralaunch.core.theme.AppRadius
import com.app.ralaunch.core.theme.AppThemeState
import com.app.ralaunch.core.theme.AppTokens

/**
 * Level-1 surfaces from design.md §5 "Elevação por tema":
 * - Light: bg.surface + one soft shadow.
 * - Dark / AMOLED: bg.surface + 1 px hairline (shadows are invisible on black).
 * Over a user image/video background the surface turns slightly translucent so the art shows.
 */
@Composable
fun surfaceFill(): Color {
    val colors = AppTokens.colors
    val backgroundType by AppThemeState.backgroundType.collectAsState()
    return if (backgroundType == BackgroundType.DEFAULT) colors.bgSurface else colors.bgSurface.copy(alpha = 0.86f)
}

@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    shape: Shape = AppRadius.lg,
    content: @Composable () -> Unit
) {
    val colors = AppTokens.colors
    Surface(
        modifier = modifier.then(
            if (!colors.usesHairlineElevation) Modifier.shadow(3.dp, shape, clip = false,
                ambientColor = colors.textPrimary.copy(alpha = 0.10f),
                spotColor = colors.textPrimary.copy(alpha = 0.16f)) else Modifier
        ),
        shape = shape,
        color = surfaceFill(),
        border = if (colors.usesHairlineElevation) BorderStroke(1.dp, colors.borderSubtle) else null,
        content = content
    )
}

/** Full-height side panel (navigation, category list): surface without radius. */
@Composable
fun AppPanel(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    Box(modifier = modifier.background(surfaceFill()), content = content)
}

/** Skeleton block (loading state). Static when the system removes animations. */
@Composable
fun SkeletonBlock(
    modifier: Modifier = Modifier,
    shape: Shape = AppRadius.sm
) {
    val colors = AppTokens.colors
    val reduceMotion = rememberReduceMotion()
    val progress = if (reduceMotion) {
        0.5f
    } else {
        val transition = rememberInfiniteTransition(label = "skeleton")
        val p by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart),
            label = "skeletonProgress"
        )
        p
    }
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.linearGradient(
                    0f to colors.skeletonBase,
                    (progress - 0.2f).coerceIn(0f, 1f) to colors.skeletonBase,
                    progress to colors.skeletonHighlight,
                    (progress + 0.2f).coerceIn(0f, 1f) to colors.skeletonBase,
                    1f to colors.skeletonBase
                )
            )
    )
}

/** Empty state: icon, one sentence that says what to do, optional primary action. */
@Composable
fun EmptyState(
    icon: ImageVector,
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    iconSize: Dp = 32.dp
) {
    val colors = AppTokens.colors
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(iconSize))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 360.dp)
        )
        if (actionLabel != null && onAction != null) {
            Button(onClick = onAction) { Text(actionLabel) }
        }
    }
}

/** Column helper that stacks skeleton rows like a settings group / list. */
@Composable
fun SkeletonList(rows: Int, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit = {}) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        repeat(rows) {
            SkeletonBlock(modifier = Modifier.fillMaxWidth().height(48.dp))
        }
        content()
    }
}

/** True when the system animator scale is 0 ("Remove animations"). */
@Composable
fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            android.provider.Settings.Global.getFloat(
                context.contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }
}
