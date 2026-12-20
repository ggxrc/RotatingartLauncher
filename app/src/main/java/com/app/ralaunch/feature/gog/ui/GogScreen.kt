package com.app.ralaunch.feature.gog.ui

import com.app.ralaunch.core.ui.component.AdaptiveListDetail

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.app.ralaunch.R
import com.app.ralaunch.feature.gog.model.GogGameUi
import com.app.ralaunch.feature.gog.model.GogUiState
import com.app.ralaunch.feature.gog.ui.components.*

/**
 * GOG 客户端主屏幕
 * 未登录时直接内嵌 GOG 官方登录页面
 */
@Composable
fun GogScreen(
    uiState: GogUiState,
    onWebLogin: (authCode: String) -> Unit,
    onLogout: () -> Unit,
    onVisitGog: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onGameClick: (GogGameUi) -> Unit,
    onLoginError: (String) -> Unit = {},
    onDismissError: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    // The error banner is part of the layout (not an overlay) so it never covers page content.
    Column(modifier = modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = !uiState.error.isNullOrBlank(),
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            GogErrorBanner(
                message = uiState.error.orEmpty(),
                onDismiss = onDismissError,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }
    Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
        AnimatedContent(
            targetState = uiState.isLoggedIn,
            transitionSpec = {
                fadeIn() + slideInHorizontally { it / 2 } togetherWith
                fadeOut() + slideOutHorizontally { -it / 2 }
            },
            label = "gog_content"
        ) { isLoggedIn ->
            if (isLoggedIn) {
                GogLoggedInContent(
                    uiState = uiState,
                    onLogout = onLogout,
                    onSearchQueryChange = onSearchQueryChange,
                    onGameClick = onGameClick
                )
            } else {
                // 直接内嵌 WebView 登录
                GogEmbeddedWebLogin(
                    onLoginSuccess = onWebLogin,
                    onLoginFailed = onLoginError
                )
            }
        }

        // 加载覆盖层
        androidx.compose.animation.AnimatedVisibility(
            visible = uiState.isLoading && uiState.isLoggedIn,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            GogLoadingOverlay(message = uiState.loadingMessage)
        }
    }
    }
}

@Composable
private fun GogErrorBanner(
    message: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        tonalElevation = 2.dp
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 10.dp, end = 8.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = message,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.content_desc_close)
                )
            }
        }
    }
}

/**
 * 已登录内容 - 双栏横屏布局
 */
@Composable
private fun GogLoggedInContent(
    uiState: GogUiState,
    onLogout: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onGameClick: (GogGameUi) -> Unit
) {
    // 当前选中的游戏
    var selectedGame by remember { mutableStateOf<GogGameUi?>(null) }

    // 初始选中第一个游戏
    LaunchedEffect(uiState.filteredGames) {
        if (selectedGame == null || uiState.filteredGames.none { it.id == selectedGame?.id }) {
            selectedGame = uiState.filteredGames.firstOrNull()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // 顶部用户信息栏
        GogUserHeader(
            username = uiState.username,
            email = uiState.email,
            avatarUrl = uiState.avatarUrl,
            gameCount = uiState.games.size,
            onLogout = onLogout,
            modifier = Modifier.padding(16.dp)
        )

        AdaptiveListDetail(
            modifier = Modifier.padding(horizontal = 16.dp),
            detailAvailable = selectedGame != null,
            listFraction = 0.55f,
            list = { paneModifier, openDetail ->
                Column(
                    modifier = paneModifier
                ) {
                    GogSearchBar(
                        query = uiState.searchQuery,
                        onQueryChange = onSearchQueryChange
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    GogGameGrid(
                        games = uiState.filteredGames,
                        selectedGame = selectedGame,
                        onGameClick = { game ->
                            selectedGame = game
                            openDetail()
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            },
            detail = { paneModifier ->
                GogGameDetailPanel(
                    game = selectedGame,
                    onDownloadClick = { selectedGame?.let { onGameClick(it) } },
                    modifier = paneModifier
                        .padding(bottom = 16.dp)
                )
            }
        )
    }
}
