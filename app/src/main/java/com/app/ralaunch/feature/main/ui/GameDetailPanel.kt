package com.app.ralaunch.feature.main.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll

import com.app.ralaunch.core.theme.AppRadius
import com.app.ralaunch.core.ui.component.appPrimaryButtonColors
import androidx.compose.animation.core.tween
import com.app.ralaunch.core.theme.AppTokens
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.res.stringResource
import com.app.ralaunch.R
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.app.ralaunch.core.ui.component.AnchoredActionItem
import com.app.ralaunch.core.ui.component.AnchoredActionMenu
import com.app.ralaunch.core.ui.component.AnchoredActionMenuStyle
import com.app.ralaunch.core.model.GameItemUi

/**
 * 游戏详情面板 - Material Design 3
 * 
 * 特性：
 * - 毛玻璃风格图标展示
 * - 发光启动按钮
 * - 平滑过渡动画
 */
@Composable
fun GameDetailPanel(
    game: GameItemUi,
    onLaunchClick: () -> Unit,
    onDeleteClick: () -> Unit,
    onEditClick: () -> Unit,
    launchButtonText: String,
    editContentDescription: String,
    deleteContentDescription: String,
    moreOptionsContentDescription: String,
    collapseOptionsContentDescription: String,
    modifier: Modifier = Modifier,
    iconLoader: @Composable (String?, Modifier) -> Unit = { _, _ -> }
) {
    val primaryColor = MaterialTheme.colorScheme.primary

    // Menu state
    var showMenu by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize()
    ) {
        val coverSize = if (maxWidth >= 280.dp && maxHeight >= 380.dp) 128.dp else 88.dp
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
        // 上半部分：Hero 区域
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // Cover
            Box(
                modifier = Modifier
                    .size(coverSize)
                    .clip(AppRadius.lg)
                    .background(AppTokens.colors.bgSunken),
                contentAlignment = Alignment.Center
            ) {
                if (game.iconPathFull != null) {
                    iconLoader(
                        game.iconPathFull,
                        Modifier
                            .fillMaxSize()
                            .padding(8.dp)
                            .clip(AppRadius.md)
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.SportsEsports,
                        contentDescription = null,
                        modifier = Modifier.size(36.dp),
                        tint = AppTokens.colors.textMuted
                    )
                }
            }
            
            Spacer(modifier = Modifier.height(16.dp))
            
            // 游戏名称
            Text(
                text = game.displayedName,
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            
            // 描述
            game.displayedDescription?.let { desc ->
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = AppTokens.colors.textMuted,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Tempo de jogo (só aparece depois da primeira sessão registrada)
            if (game.totalPlaytimeMs > 0 && game.lastPlayedAtMs != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(
                        R.string.playtime_summary,
                        formatPlaytime(game.totalPlaytimeMs),
                        formatLastPlayed(game.lastPlayedAtMs)
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = AppTokens.colors.textMuted,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        
        Spacer(modifier = Modifier.height(12.dp))

        // 下半部分：操作按钮
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 启动按钮
            LaunchButton(
                onClick = onLaunchClick,
                text = launchButtonText,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
            )

            Spacer(modifier = Modifier.size(48.dp))
        }
        } // End of Column

        AnchoredActionMenu(
            expanded = showMenu,
            onExpandedChange = { showMenu = it },
            items = listOf(
                AnchoredActionItem(
                    key = "edit",
                    icon = Icons.Default.Edit,
                    contentDescription = editContentDescription,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    onClick = onEditClick
                ),
                AnchoredActionItem(
                    key = "delete",
                    icon = Icons.Default.Delete,
                    contentDescription = deleteContentDescription,
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    onClick = onDeleteClick
                )
            ),
            modifier = Modifier.matchParentSize(),
            anchorAlignment = Alignment.BottomEnd,
            anchorPadding = PaddingValues(end = 16.dp, bottom = 16.dp),
            style = AnchoredActionMenuStyle.TonalIcon,
            itemSpacing = 8.dp,
            mainButtonSize = 48.dp,
            dismissOnOutsideClick = false,
            mainIconCollapsed = Icons.Default.MoreVert,
            mainIconExpanded = Icons.Default.Close,
            mainContentDescriptionCollapsed = moreOptionsContentDescription,
            mainContentDescriptionExpanded = collapseOptionsContentDescription,
            mainContainerColorCollapsed = MaterialTheme.colorScheme.secondaryContainer,
            mainContainerColorExpanded = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
            mainContentColorCollapsed = MaterialTheme.colorScheme.onSecondaryContainer,
            mainContentColorExpanded = MaterialTheme.colorScheme.primary,
            rotateMainIcon = true,
            animateItemAlpha = true,
            collapsedOffsetBase = 56.dp,
            collapsedOffsetStep = 56.dp
        )
    } // End of outer Box
}


/** "3h 12min" ou "45min" (mínimo 1min quando há tempo registrado). */
@Composable
private fun formatPlaytime(totalMs: Long): String {
    val minutes = (totalMs / 60_000L).coerceAtLeast(1L)
    return if (minutes < 60) stringResource(R.string.playtime_minutes, minutes)
    else stringResource(R.string.playtime_hours_minutes, minutes / 60, minutes % 60)
}

/** Data da última sessão no locale do aparelho ("5 de dez. de 2026" em pt-BR). */
@Composable
private fun formatLastPlayed(lastPlayedAtMs: Long): String {
    return remember(lastPlayedAtMs) {
        java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
            .format(java.util.Date(lastPlayedAtMs))
    }
}

/** 启动按钮 */
@Composable
private fun LaunchButton(
    onClick: () -> Unit,
    text: String,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val primaryColor = MaterialTheme.colorScheme.primary

    // 按下缩放
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.97f else 1f,
        animationSpec = tween(120),
        label = "btn_scale"
    )

    Button(
        onClick = onClick,
        modifier = modifier.scale(scale),
        interactionSource = interactionSource,
        // Primary button (design.md §8.1): pill, accent fill, no shadow.
        shape = AppRadius.pill,
        colors = appPrimaryButtonColors(),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp, pressedElevation = 0.dp),
        contentPadding = PaddingValues(horizontal = 16.dp)
    ) {
        Icon(
            imageVector = Icons.Default.PlayArrow,
            contentDescription = null,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}
