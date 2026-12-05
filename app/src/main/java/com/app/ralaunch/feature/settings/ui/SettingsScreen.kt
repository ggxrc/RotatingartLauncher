package com.app.ralaunch.feature.settings.ui

import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectable
import com.app.ralaunch.core.ui.component.AppPanel
import com.app.ralaunch.core.ui.component.AppCard
import com.app.ralaunch.core.theme.AppRadius
import com.app.ralaunch.core.theme.AppTokens
import androidx.annotation.StringRes
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.app.ralaunch.R
import com.app.ralaunch.core.ui.component.GlassSurface

/**
 * 设置分类 - 跨平台
 */
enum class SettingsCategory(
    @StringRes val title: Int,
    val icon: ImageVector,
    @StringRes val description: Int
) {
    APPEARANCE(R.string.settings_appearance, Icons.Default.Palette, R.string.settings_category_appearance_desc),
    CONTROLS(R.string.settings_control, Icons.Default.TouchApp, R.string.settings_category_controls_desc),
    GAME(R.string.settings_game, Icons.Default.SportsEsports, R.string.settings_category_game_desc),
    CONNECTIONS(R.string.settings_connections, Icons.Default.Link, R.string.settings_category_connections_desc),
    LAUNCHER(R.string.settings_launcher, Icons.Default.Rocket, R.string.settings_category_launcher_desc),
    DEVELOPER(R.string.settings_developer, Icons.Default.Code, R.string.settings_category_developer_desc),
    ABOUT(R.string.settings_about, Icons.Default.Info, R.string.settings_category_about_desc)
}

/**
 * 设置页面（分栏布局）- Material Design 3 毛玻璃风格
 * 
 * 特性：
 * - 左侧分类列表使用毛玻璃面板
 * - 选中态带有发光效果
 * - 平滑过渡动画
 */
@Composable
fun SettingsScreenContent(
    currentCategory: SettingsCategory?,
    onCategoryClick: (SettingsCategory) -> Unit,
    modifier: Modifier = Modifier,
    categoryContent: @Composable (SettingsCategory) -> Unit = {}
) {
    Row(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent)
    ) {
        // 左侧分类列表 - 毛玻璃面板
        AppPanel(
            modifier = Modifier
                .width(320.dp)
                .fillMaxHeight()
        ) {
            SettingsCategoryList(
                currentCategory = currentCategory,
                onCategoryClick = onCategoryClick,
                modifier = Modifier.fillMaxSize()
            )
        }

        // 分隔线
        VerticalDivider(
            modifier = Modifier.fillMaxHeight(),
            thickness = 1.dp,
            color = AppTokens.colors.borderSubtle
        )

        // 右侧内容区域
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
        ) {
            AnimatedContent(
                targetState = currentCategory,
                transitionSpec = {
                    fadeIn(tween(200)) togetherWith fadeOut(tween(150))
                },
                label = "settings_content"
            ) { category ->
                if (category != null) {
                    categoryContent(category)
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.settings_select_category_prompt),
                            style = MaterialTheme.typography.bodyLarge,
                            color = AppTokens.colors.textMuted
                        )
                    }
                }
            }
        }
    }
}

/**
 * 设置分类列表
 */
@Composable
private fun SettingsCategoryList(
    currentCategory: SettingsCategory?,
    onCategoryClick: (SettingsCategory) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxSize()
    ) {
        com.app.ralaunch.core.ui.component.PageTitle(text = stringResource(R.string.settings))

        val listState = androidx.compose.foundation.lazy.rememberLazyListState()
        LaunchedEffect(currentCategory) {
            val index = SettingsCategory.entries.indexOf(currentCategory)
            if (index < 0) return@LaunchedEffect
            val info = listState.layoutInfo
            val item = info.visibleItemsInfo.firstOrNull { it.index == index }
            val fullyVisible = item != null &&
                item.offset >= info.viewportStartOffset &&
                item.offset + item.size <= info.viewportEndOffset - info.afterContentPadding
            if (!fullyVisible) listState.animateScrollToItem(index)
        }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            items(SettingsCategory.entries) { category ->
                GlassSettingsCategoryItem(
                    category = category,
                    isSelected = category == currentCategory,
                    onClick = { onCategoryClick(category) }
                )
            }
        }
    }
}

/**
 * 设置分类项 — quiet list row; selection = accent container + 3 dp accent bar (no glow).
 */
@Composable
private fun GlassSettingsCategoryItem(
    category: SettingsCategory,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val colors = AppTokens.colors
    val containerColor by animateColorAsState(
        targetValue = if (isSelected) colors.accentContainer else Color.Transparent,
        animationSpec = tween(160),
        label = "containerColor"
    )
    val contentColor = if (isSelected) colors.accentOnContainer else colors.textPrimary

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(AppRadius.md)
            .selectable(selected = isSelected, role = Role.Tab, onClick = onClick),
        shape = AppRadius.md,
        color = containerColor,
        border = if (isSelected) BorderStroke(2.dp, colors.accentPrimary) else null
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = category.icon,
                contentDescription = null,
                tint = if (isSelected) colors.accentOnContainer else colors.textSecondary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(category.title),
                    style = MaterialTheme.typography.bodyLarge, // row title, like every other list row (design.md §8.7)
                    color = contentColor
                )
                Text(
                    text = stringResource(category.description),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isSelected) colors.accentOnContainer else colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// ==================== 通用设置项组件 ====================

/**
 * 设置项容器 — Section title outside, rows grouped in a surface card (radius lg, level 1).
 */
@Composable
fun SettingsSection(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = AppTokens.colors
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
            modifier = Modifier.padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)
        )
        AppCard(modifier = Modifier.fillMaxWidth()) {
            Column(content = content)
        }
    }
}

/** Leading icon of a settings row: 20 dp, text.secondary, no container. */
@Composable
private fun SettingRowIcon(icon: ImageVector) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = AppTokens.colors.textSecondary,
        modifier = Modifier.size(20.dp)
    )
    Spacer(modifier = Modifier.width(16.dp))
}

/**
 * 点击设置项
 */
@Composable
fun ClickableSettingItem(
    title: String,
    subtitle: String? = null,
    value: String? = null,
    icon: ImageVector? = null,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        color = Color.Transparent
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) SettingRowIcon(icon)

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (value != null) {
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.width(8.dp))
            }

            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = AppTokens.colors.textMuted,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/**
 * 开关设置项
 */
@Composable
fun SwitchSettingItem(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) },
        color = Color.Transparent
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) SettingRowIcon(icon)

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.width(16.dp))
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}

/** SDL 版本选择项，使用单选分段按钮而不是二态开关。 */
@Composable
fun ChoiceSettingItem(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    selectedValue: String,
    options: List<Pair<String, String>>,
    onValueSelected: (String) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Color.Transparent
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) SettingRowIcon(icon)

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            SingleChoiceSegmentedButtonRow(
                modifier = Modifier.width(184.dp).height(40.dp)
            ) {
                options.forEachIndexed { index, (value, label) ->
                    SegmentedButton(
                        selected = selectedValue == value,
                        onClick = { onValueSelected(value) },
                        modifier = Modifier.height(40.dp),
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                        icon = {}
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/**
 * 滑块设置项
 */
@Composable
fun SliderSettingItem(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    valueLabel: String? = null,
    onValueChange: (Float) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
    ) {
        Row(
            verticalAlignment = Alignment.Top
        ) {
            if (icon != null) SettingRowIcon(icon)

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (valueLabel != null) {
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = valueLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppTokens.colors.textSecondary
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Slider(
            colors = com.app.ralaunch.core.ui.component.appSliderColors(),
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/**
 * 设置分隔线
 */
@Composable
fun SettingsDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        thickness = 1.dp,
        color = AppTokens.colors.borderSubtle
    )
}
