package com.app.ralaunch.feature.main.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.platform.LocalDensity
import com.app.ralaunch.core.ui.component.rememberReduceMotion

import com.app.ralaunch.core.theme.AppTokens
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.app.ralaunch.R
import com.app.ralaunch.core.navigation.NavDestination
import com.app.ralaunch.core.navigation.NavState
import com.app.ralaunch.core.navigation.Screen
import com.app.ralaunch.core.navigation.rememberNavState
import com.app.ralaunch.core.theme.LocalHazeState
import com.app.ralaunch.core.theme.RaLaunchTheme
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze

/**
 * 主应用 Composable - Material Design 3 + 毛玻璃
 * 
 * 特性：
 * - 自动创建 HazeState 并提供给子组件
 * - 背景层作为模糊源
 * - 导航栏和面板自动应用毛玻璃效果
 * - 页面切换采用短淡入淡出动画
 */
@Composable
fun MainApp(
    navState: NavState,
    modifier: Modifier = Modifier,
    showAnnouncementBadge: Boolean = false,
    // 背景层 (视频/图片) - 作为毛玻璃源
    backgroundLayer: @Composable BoxScope.() -> Unit = {},
    // 外部提供的 HazeState（可选，不提供则内部创建）
    externalHazeState: HazeState? = null,
    pageContent: @Composable (Screen) -> Unit
) {
    // 使用外部或内部 HazeState
    val hazeState = externalHazeState ?: remember { HazeState() }

    // 通过 CompositionLocal 提供 HazeState 给所有子组件
    // Páginas sem Surface próprio herdariam LocalContentColor = Black e ficariam ilegíveis em
    // temas escuros: a cor padrão do texto segue o token do tema.
    CompositionLocalProvider(
        LocalHazeState provides hazeState,
        LocalContentColor provides AppTokens.colors.textPrimary
    ) {
        Box(modifier = modifier.fillMaxSize()) {
            // 背景层 - 标记为毛玻璃源
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .haze(state = hazeState)
            ) {
                backgroundLayer()
            }

            BoxWithConstraints(Modifier.fillMaxSize()) {
                val compact = maxWidth < 600.dp
                val currentDest = navState.currentDestination
                val labels = mapOf(
                    NavDestination.GAMES to stringResource(R.string.game_list_title),
                    NavDestination.CONTROLS to stringResource(R.string.main_control_layout),
                    NavDestination.DOWNLOAD to stringResource(R.string.main_download),
                    NavDestination.IMPORT to stringResource(R.string.main_import_game),
                    NavDestination.ANNOUNCEMENTS to stringResource(R.string.main_announcements),
                    NavDestination.SETTINGS to stringResource(R.string.main_settings)
                )
                val reduceMotion = rememberReduceMotion()
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        if (!compact) {
                            AppNavigationRail(
                                currentDestination = currentDest,
                                onNavigate = navState::navigateTo,
                                showAnnouncementBadge = showAnnouncementBadge,
                                labelProvider = { labels.getValue(it) }
                            )
                        }
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            AnimatedContent(
                                targetState = navState.currentScreen,
                                transitionSpec = {
                                    val duration = if (reduceMotion) 0 else 150
                                    fadeIn(tween(duration)) togetherWith fadeOut(tween(duration))
                                },
                                modifier = Modifier.fillMaxSize(),
                                contentKey = { it.route },
                                label = "pageTransition"
                            ) { targetScreen ->
                                pageContent(targetScreen)
                            }
                        }
                    }
                    if (compact && WindowInsets.ime.getBottom(LocalDensity.current) == 0) {
                        AppBottomNavigation(
                            currentDestination = currentDest,
                            onNavigate = navState::navigateTo,
                            showAnnouncementBadge = showAnnouncementBadge,
                            labelProvider = { labels.getValue(it) }
                        )
                    }
                }
            }
        }
    }
}

/**
 * 占位屏幕 - 用于尚未实现的页面
 */
@Composable
fun PlaceholderScreen(
    title: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            color = AppTokens.colors.textMuted
        )
    }
}

/**
 * MainApp 预览
 */
@Preview(showBackground = true, widthDp = 800, heightDp = 600)
@Composable
fun MainAppPreview() {
    RaLaunchTheme {
        MainApp(
            navState = rememberNavState(),
            pageContent = {
                PlaceholderScreen(title = it.route)
            }
        )
    }
}
