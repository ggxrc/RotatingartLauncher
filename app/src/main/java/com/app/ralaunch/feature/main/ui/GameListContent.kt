package com.app.ralaunch.feature.main.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Button
import com.app.ralaunch.core.ui.component.SkeletonBlock
import com.app.ralaunch.core.theme.AppRadius
import com.app.ralaunch.core.theme.AppTokens
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.EaseInOutCubic
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.dp
import com.app.ralaunch.R
import com.app.ralaunch.core.ui.component.GlassSurface
import com.app.ralaunch.core.model.GameItemUi

/**
 * 游戏列表内容组件 - Material Design 3 毛玻璃面板
 * 
 * 特性：
 * - 双栏布局：左侧游戏网格，右侧毛玻璃详情面板
 * - 右侧面板自动应用 Haze 毛玻璃模糊
 * - 空状态带有发光图标
 */
@Composable
fun GameListContent(
    games: List<GameItemUi>,
    selectedGame: GameItemUi?,
    onGameClick: (GameItemUi) -> Unit,
    onGameLongClick: (GameItemUi) -> Unit = {},
    onLaunchClick: () -> Unit,
    onDeleteClick: () -> Unit,
    onEditClick: () -> Unit = {},
    onAddClick: () -> Unit = {},
    isLoading: Boolean = false,
    modifier: Modifier = Modifier,
    iconLoader: @Composable (String?, Modifier) -> Unit = { _, _ -> }
) {
    Row(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(0.dp) // the grid's 12 dp end padding is the gutter
    ) {
        // ===== 左侧面板 - 游戏网格 =====
        Column(
            modifier = Modifier
                .weight(0.62f)
                .fillMaxHeight()
        ) {
            // the row pads 12 dp; 12 more puts the title on the shared 24 dp line
            com.app.ralaunch.core.ui.component.PageTitle(
                text = stringResource(R.string.game_list_title),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 0.dp)
            )
            GameGridSection(
                games = games,
                selectedGame = selectedGame,
                onGameClick = onGameClick,
                onGameLongClick = onGameLongClick,
                onAddClick = onAddClick,
                isLoading = isLoading,
                iconLoader = iconLoader,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
        }

        // ===== 右侧面板 - 毛玻璃详情 =====
        GlassSurface(
            modifier = Modifier
                .weight(0.38f)
                .fillMaxHeight()
                .padding(top = 16.dp, bottom = 24.dp, end = 12.dp),
            shape = AppRadius.lg,
            blurEnabled = true,
            showBorder = true
        ) {
            DetailSection(
                selectedGame = selectedGame,
                onLaunchClick = onLaunchClick,
                onDeleteClick = onDeleteClick,
                onEditClick = onEditClick,
                iconLoader = iconLoader,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun GameGridSection(
    games: List<GameItemUi>,
    selectedGame: GameItemUi?,
    onGameClick: (GameItemUi) -> Unit,
    onGameLongClick: (GameItemUi) -> Unit,
    onAddClick: () -> Unit,
    isLoading: Boolean,
    iconLoader: @Composable (String?, Modifier) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier) {
        if (games.isEmpty() && isLoading) {
            GameGridSkeleton()
        } else if (games.isEmpty()) {
            EmptyGameListContent(
                onAddClick = onAddClick,
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 104.dp),
                contentPadding = PaddingValues(
                    start = 12.dp,
                    end = 12.dp,
                    top = 12.dp,
                    bottom = 24.dp
                ),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(games, key = { it.id }) { game ->
                    GameCard(
                        game = game,
                        isSelected = game.id == selectedGame?.id,
                        onClick = { onGameClick(game) },
                        onLongClick = { onGameLongClick(game) },
                        iconLoader = iconLoader,
                        modifier = Modifier.animateItem(
                            fadeInSpec = tween(300),
                            fadeOutSpec = tween(200),
                            placementSpec = tween(
                                durationMillis = 280,
                                easing = EaseInOutCubic
                            )
                        ).zIndex(if (game.id == selectedGame?.id) 1f else 0f)
                    )
                }
            }
        }

        if (isLoading && games.isNotEmpty()) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter))
        }
    }
}

@Composable
private fun DetailSection(
    selectedGame: GameItemUi?,
    onLaunchClick: () -> Unit,
    onDeleteClick: () -> Unit,
    onEditClick: () -> Unit,
    iconLoader: @Composable (String?, Modifier) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(
            targetState = selectedGame,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "game_detail"
        ) { game ->
            if (game != null) {
                GameDetailPanel(
                    game = game,
                    onLaunchClick = onLaunchClick,
                    onDeleteClick = onDeleteClick,
                    onEditClick = onEditClick,
                    launchButtonText = stringResource(R.string.main_launch_game),
                    editContentDescription = stringResource(R.string.control_layout_edit),
                    deleteContentDescription = stringResource(R.string.delete),
                    moreOptionsContentDescription = stringResource(R.string.control_layout_more_actions),
                    collapseOptionsContentDescription = stringResource(R.string.control_layout_hide_quick_actions),
                    iconLoader = iconLoader
                )
            } else {
                EmptySelectionContent()
            }
        }
    }
}

/**
 * Empty selection (design.md §8.12): muted icon + one instruction, no glow.
 */
@Composable
fun EmptySelectionContent(
    modifier: Modifier = Modifier
) {
    val colors = AppTokens.colors
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Default.TouchApp,
            contentDescription = null,
            modifier = Modifier.size(32.dp),
            tint = colors.textMuted
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.main_select_game),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.textSecondary
        )
    }
}

/**
 * Empty library (design.md §8.12): what to do + the action that does it.
 */
@Composable
fun EmptyGameListContent(
    onAddClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = AppTokens.colors
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Default.SportsEsports,
                contentDescription = null,
                modifier = Modifier.size(32.dp),
                tint = colors.textMuted
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.patch_no_games),
                style = MaterialTheme.typography.headlineSmall,
                color = colors.textPrimary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.main_empty_game_list_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary
            )
            Spacer(modifier = Modifier.height(20.dp))
            Button(
                onClick = onAddClick,
                colors = com.app.ralaunch.core.ui.component.appPrimaryButtonColors(),
                modifier = Modifier.heightIn(min = com.app.ralaunch.core.ui.component.AppButtonHeight)
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.main_add_game))
            }
        }
    }
}

/** Loading state of the library: card-shaped skeletons (design.md §8.11). */
@Composable
private fun GameGridSkeleton() {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 104.dp),
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        userScrollEnabled = false,
        modifier = Modifier.fillMaxSize()
    ) {
        items(8) {
            Column {
                SkeletonBlock(modifier = Modifier.fillMaxWidth().aspectRatio(1f), shape = AppRadius.lg)
                Spacer(modifier = Modifier.height(10.dp))
                SkeletonBlock(modifier = Modifier.fillMaxWidth(0.6f).height(14.dp))
            }
        }
    }
}
