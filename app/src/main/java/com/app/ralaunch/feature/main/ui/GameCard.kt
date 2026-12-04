package com.app.ralaunch.feature.main.ui

import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.shadow
import com.app.ralaunch.core.ui.component.rememberReduceMotion
import com.app.ralaunch.core.ui.component.surfaceFill
import com.app.ralaunch.core.theme.AppRadius
import com.app.ralaunch.core.theme.AppTokens
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.app.ralaunch.core.model.GameItemUi
import com.app.ralaunch.core.theme.RaLaunchTheme

/**
 * 游戏卡片组件 - Material Design 3 + 发光选中效果
 * 
 * 特性：
 * - 选中态外发光效果
 * - 弹性缩放动画
 * - 渐变发光边框
 * - 平滑颜色过渡
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GameCard(
    game: GameItemUi,
    isSelected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    modifier: Modifier = Modifier,
    iconLoader: @Composable (String?, Modifier) -> Unit = { _, _ -> }
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val colors = AppTokens.colors
    val reduceMotion = rememberReduceMotion()
    val cardShape = AppRadius.lg

    val scale by animateFloatAsState(
        targetValue = if (isPressed && !reduceMotion) 0.97f else 1f,
        animationSpec = tween(if (reduceMotion) 0 else 120),
        label = "scale"
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            isSelected -> colors.accentPrimary
            colors.usesHairlineElevation -> colors.borderSubtle
            else -> Color.Transparent
        },
        animationSpec = tween(if (reduceMotion) 0 else 160),
        label = "borderColor"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .scale(scale)
            .then(
                if (!colors.usesHairlineElevation) Modifier.shadow(1.dp, cardShape, clip = false,
                    ambientColor = colors.textPrimary.copy(alpha = 0.08f),
                    spotColor = colors.textPrimary.copy(alpha = 0.08f)) else Modifier
            )
            .clip(cardShape)
            .background(surfaceFill())
            .border(width = if (isSelected) 2.dp else 1.dp, color = borderColor, shape = cardShape)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = colors.accentPrimary),
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .padding(6.dp)
                    .clip(AppRadius.md)
                    .background(colors.bgSunken),
                contentAlignment = Alignment.Center
            ) {
                GameCardIconSection(
                    iconPath = game.iconPathFull,
                    iconLoader = iconLoader
                )
                if (isSelected) {
                    // Same selected mark as the theme cards (design.md §8.5)
                    Surface(
                        shape = androidx.compose.foundation.shape.CircleShape,
                        color = colors.accentPrimary,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(20.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            tint = colors.accentOnPrimary,
                            modifier = Modifier.padding(3.dp)
                        )
                    }
                }
            }

            Text(
                text = game.displayedName,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = colors.textPrimary,
                modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp)
            )
        }
    }
}

@Composable
private fun GameCardIconSection(
    iconPath: String?,
    iconLoader: @Composable (String?, Modifier) -> Unit
) {
    if (iconPath != null) {
        iconLoader(
            iconPath,
            Modifier
                .fillMaxSize(0.78f)
                .clip(AppRadius.md)
        )
    } else {
        // 默认图标 - 带毛玻璃背景
        Icon(
            imageVector = Icons.Default.SportsEsports,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(0.3f),
            tint = AppTokens.colors.textMuted
        )
    }
}
