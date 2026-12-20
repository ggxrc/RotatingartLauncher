package com.app.ralaunch.feature.main.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.res.stringResource
import com.app.ralaunch.R

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectable
import com.app.ralaunch.core.ui.component.rememberReduceMotion
import com.app.ralaunch.core.ui.component.surfaceFill
import com.app.ralaunch.core.model.BackgroundType
import com.app.ralaunch.core.theme.AppRadius
import com.app.ralaunch.core.theme.AppTokens
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.app.ralaunch.core.navigation.NavDestination
import com.app.ralaunch.core.theme.AppThemeState
import com.app.ralaunch.core.theme.LocalHazeState
import com.app.ralaunch.core.theme.RaLaunchTheme
import dev.chrisbanes.haze.hazeChild
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials

/**
 * 导航目的地 (兼容别名)
 */
@Deprecated(
    message = "请使用 NavDestination",
    replaceWith = ReplaceWith(
        "NavDestination",
        "com.app.ralaunch.core.navigation.NavDestination"
    )
)
typealias NavigationDestination = NavDestination

/**
 * 应用导航栏 - Material Design 3 丝滑滑动风格
 *
 * 特性：
 * - 毛玻璃背景（当 HazeState 可用时）
 * - 丝滑滑动指示器（单个药丸在项目间 spring 弹性滑动）
 * - 左侧发光条随指示器移动
 * - Crossfade 图标过渡
 * - 弹性按压缩放
 * - 指示器切换脉冲
 */
@OptIn(ExperimentalHazeMaterialsApi::class)
@Composable
fun AppNavigationRail(
    currentDestination: NavDestination?,
    onNavigate: (NavDestination) -> Unit,
    showAnnouncementBadge: Boolean = false,
    modifier: Modifier = Modifier,
    labelProvider: (NavDestination) -> String = { it.route },
    logo: (@Composable () -> Unit)? = null
) {
    // 主题响应
    val themeMode by AppThemeState.themeMode.collectAsState()
    val themeColor by AppThemeState.themeColor.collectAsState()
    val hazeState = LocalHazeState.current
    val tokens = AppTokens.colors
    val backgroundType by AppThemeState.backgroundType.collectAsState()
    val railFill = surfaceFill()
    val reduceMotion = rememberReduceMotion()
    val density = LocalDensity.current

    // 导航项
    val destinations = remember { NavDestination.entries }

    // ====== 滑动指示器状态 ======

    // 跟踪每个项目的中心 Y 坐标（根坐标系）
    var containerTopY by remember { mutableFloatStateOf(0f) }
    val itemCenterYs = remember { mutableStateMapOf<NavDestination, Float>() }

    // 记住上次的导航目的地（子页面时保持指示器位置）
    var lastDestination by remember { mutableStateOf(NavDestination.GAMES) }
    // 使用 SideEffect 同步更新（比 LaunchedEffect 更即时，避免异步延迟导致指示器不跟随）
    SideEffect {
        if (currentDestination != null) {
            lastDestination = currentDestination
        }
    }
    val selectedDest = currentDestination ?: lastDestination

    // 指示器 Y 坐标动画（Animatable 实现首次 snap + 后续 spring）
    val indicatorY = remember { Animatable(0f) }
    var indicatorReady by remember { mutableStateOf(false) }

    // 目标位置（响应选中项 + 位置测量变化）
    val targetCenterY by remember(selectedDest) {
        derivedStateOf {
            itemCenterYs[selectedDest] ?: 0f
        }
    }

    // 驱动指示器平滑滑动
    LaunchedEffect(targetCenterY) {
        if (targetCenterY > 0f) {
            if (!indicatorReady) {
                // 首次：直接跳到位置，无动画
                indicatorY.snapTo(targetCenterY)
                indicatorReady = true
            } else {
                // 后续：短促滑动；系统关闭动画时直接跳转
                if (reduceMotion) {
                    indicatorY.snapTo(targetCenterY)
                } else {
                    indicatorY.animateTo(targetCenterY, animationSpec = tween(180, easing = FastOutSlowInEasing))
                }
            }
        }
    }


    // ====== UI 渲染 ======

    // 毛玻璃容器
    val baseModifier = modifier
        .fillMaxHeight()
        .width(100.dp)

    // Blur only over user art; otherwise a solid level-1 surface with a hairline edge in dark themes.
    val hazeModifier = if (hazeState != null && backgroundType != BackgroundType.DEFAULT) {
        baseModifier.hazeChild(
            state = hazeState,
            style = HazeMaterials.thin(tokens.bgSurface)
        )
    } else {
        baseModifier.background(railFill)
    }.then(
        // Zone edge: hairline in every theme, so the rail never merges with an adjacent
        // level-1 pane of the same fill (design.md §5 elevação, "zonas adjacentes").
        Modifier.drawBehind {
            drawLine(tokens.borderSubtle, Offset(size.width - 0.5f, 0f), Offset(size.width - 0.5f, size.height), 1f)
        }
    )

    Surface(
        modifier = hazeModifier,
        color = Color.Transparent,
        tonalElevation = 0.dp
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { coords ->
                    containerTopY = coords.positionInRoot().y
                }
        ) {
            // ===== 滑动指示器 =====
            if (indicatorReady) {
                val pillHeight = 48.dp
                val pillWidth = 96.dp // widest label ("Announcements", ~80 dp) + 2 dp border + >= 4 dp clear on each side
                val localCenterY = indicatorY.value - containerTopY
                val offsetY = with(density) { localCenterY.toDp() } - pillHeight / 2

                // Active indicator: accent container pill (no glow).
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .offset(y = offsetY)
                        .size(pillWidth, pillHeight)
                        .clip(AppRadius.lg)
                        .background(tokens.accentContainer)
                        .border(2.dp, tokens.accentPrimary, AppRadius.lg)
                )
            }

            // ===== 导航项列表 =====
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 8.dp, bottom = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // Compact density: fixed 56 dp items grouped at the top (touch target >= 48 dp)
                destinations.forEach { destination ->
                    val label = labelProvider(destination)
                    SilkyNavItem(
                        selectedIcon = destination.selectedIcon,
                        unselectedIcon = destination.unselectedIcon,
                        label = label,
                        isSelected = selectedDest == destination,
                        showBadge = destination == NavDestination.ANNOUNCEMENTS && showAnnouncementBadge,
                        onClick = { onNavigate(destination) },
                        onPositioned = { rootCenterY ->
                            itemCenterYs[destination] = rootCenterY
                        },
                        modifier = Modifier.height(56.dp)
                    )
                }
            }
        }
    }
}

/**
 * 丝滑导航项 - 弹性按压 + Crossfade 图标 + 平滑颜色过渡
 * 
 * 使用 Box 填满 weight 分配的空间，消除项目间的点击死区
 */
@Composable
private fun SilkyNavItem(
    selectedIcon: ImageVector,
    unselectedIcon: ImageVector,
    label: String,
    isSelected: Boolean,
    showBadge: Boolean = false,
    onClick: () -> Unit,
    onPositioned: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val tokens = AppTokens.colors

    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.94f else 1f,
        animationSpec = tween(100),
        label = "pressScale"
    )

    // 快速颜色过渡（即时反馈选中状态）
    val contentColor by animateColorAsState(
        targetValue = if (isSelected) tokens.accentOnContainer else tokens.textSecondary,
        animationSpec = tween(120, easing = FastOutSlowInEasing),
        label = "navColor"
    )

    // 图标大小脉冲（加速响应）
    val iconSize = 22.dp

    // Box 填满分配空间（weight），整个区域可点击
    Box(
        modifier = modifier
            .fillMaxWidth()
            .selectable(
                selected = isSelected,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = onClick
            )
            .onGloballyPositioned { coords ->
                val centerY = coords.positionInRoot().y + coords.size.height / 2f
                onPositioned(centerY)
            },
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.scale(scale),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // Crossfade：填充 ↔ 轮廓图标快速过渡
            Crossfade(
                targetState = isSelected,
                animationSpec = tween(140),
                label = "iconCrossfade"
            ) { selected ->
                Box(
                    modifier = Modifier.size(iconSize + 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (selected) selectedIcon else unselectedIcon,
                        contentDescription = label,
                        tint = contentColor,
                        modifier = Modifier.size(iconSize)
                    )
                    if (showBadge) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.error)
                                .border(
                                    width = 1.dp,
                                    color = MaterialTheme.colorScheme.surface,
                                    shape = CircleShape
                                )
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                text = label,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp),
                color = contentColor,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}


/** Compact navigation keeps the secondary destinations in a labeled overflow menu. */
@Composable
fun AppBottomNavigation(
    currentDestination: NavDestination?,
    onNavigate: (NavDestination) -> Unit,
    showAnnouncementBadge: Boolean,
    labelProvider: (NavDestination) -> String
) {
    val tokens = AppTokens.colors
    var menuOpen by remember { mutableStateOf(false) }
    var lastDestination by remember { mutableStateOf(NavDestination.GAMES) }
    SideEffect { currentDestination?.let { lastDestination = it } }
    val selected = currentDestination ?: lastDestination
    val primary = listOf(NavDestination.GAMES, NavDestination.DOWNLOAD, NavDestination.SETTINGS)
    val secondary = listOf(NavDestination.CONTROLS, NavDestination.IMPORT, NavDestination.ANNOUNCEMENTS)
    val itemColors = NavigationBarItemDefaults.colors(
        selectedIconColor = tokens.accentOnContainer,
        selectedTextColor = tokens.textPrimary,
        indicatorColor = tokens.accentContainer,
        unselectedIconColor = tokens.textSecondary,
        unselectedTextColor = tokens.textSecondary
    )
    Surface(color = surfaceFill()) {
        Column {
            HorizontalDivider(color = tokens.borderSubtle)
            NavigationBar(
                containerColor = Color.Transparent,
                tonalElevation = 0.dp,
                windowInsets = WindowInsets(0, 0, 0, 0)
            ) {
                primary.forEach { destination ->
                    NavigationBarItem(
                        selected = selected == destination,
                        onClick = { onNavigate(destination) },
                        icon = {
                            Icon(
                                if (selected == destination) destination.selectedIcon else destination.unselectedIcon,
                                contentDescription = labelProvider(destination)
                            )
                        },
                        label = { Text(labelProvider(destination), maxLines = 2, textAlign = TextAlign.Center) },
                        colors = itemColors
                    )
                }
                val moreLabel = stringResource(R.string.content_desc_more_options)
                NavigationBarItem(
                    selected = selected in secondary,
                    onClick = { menuOpen = true },
                    icon = {
                        Box {
                            BadgedBox(badge = { if (showAnnouncementBadge) Badge() }) {
                                Icon(Icons.Default.MoreHoriz, contentDescription = moreLabel)
                            }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                secondary.forEach { destination ->
                                    DropdownMenuItem(
                                        text = { Text(labelProvider(destination)) },
                                        leadingIcon = { Icon(destination.unselectedIcon, contentDescription = null) },
                                        trailingIcon = if (selected == destination) {
                                            { Icon(Icons.Default.Check, contentDescription = null) }
                                        } else null,
                                        onClick = {
                                            menuOpen = false
                                            onNavigate(destination)
                                        }
                                    )
                                }
                            }
                        }
                    },
                    label = { Text(if (selected in secondary) labelProvider(selected) else moreLabel, maxLines = 2, textAlign = TextAlign.Center) },
                    colors = itemColors
                )
            }
        }
    }
}
