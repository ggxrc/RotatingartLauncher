package com.app.ralaunch.feature.settings.ui

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.BoxWithConstraints
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.app.ralaunch.R
import com.app.ralaunch.core.model.DarkThemeStyle
import com.app.ralaunch.core.model.ThemeMode
import com.app.ralaunch.core.theme.AppColorTokens
import com.app.ralaunch.core.theme.AppRadius
import com.app.ralaunch.core.theme.AppTokens
import com.app.ralaunch.core.theme.DesignTokens
import com.app.ralaunch.core.theme.ThemeChoice
import com.app.ralaunch.core.theme.toCompose
import com.app.ralaunch.core.ui.component.rememberReduceMotion

/**
 * Theme picker (design.md §8.9): three selectable previews of the launcher itself — rail, cover
 * tiles and detail panel — painted with each palette, plus "Follow system theme" which turns the
 * dark cards into the night-style choice. Every tap applies live and is persisted.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ThemePicker(
    themeMode: ThemeMode,
    darkStyle: DarkThemeStyle,
    themeColor: Int,
    systemDark: Boolean,
    onThemeChange: (ThemeMode, DarkThemeStyle) -> Unit,
    modifier: Modifier = Modifier
) {
    val following = themeMode == ThemeMode.FOLLOW_SYSTEM
    val view = LocalView.current

    fun tick() {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    Column(modifier = modifier.fillMaxWidth()) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 480.dp
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(DesignTokens.Space.L.dp).selectableGroup(),
                maxItemsInEachRow = if (compact) 1 else 3,
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Space.M.dp),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.Space.M.dp)
            ) {
                ThemeChoice.entries.forEach { choice ->
                    // Following the system, two cards are active at once: Light is the day slot and the
                    // chosen dark style is the night slot; each carries its tag and check mark.
                    val selected = if (following) {
                        choice == ThemeChoice.LIGHT || choice.darkStyle == darkStyle
                    } else {
                        choice.mode == themeMode && (choice.darkStyle == null || choice.darkStyle == darkStyle)
                    }
                    val tag = when {
                        !following -> null
                        choice == ThemeChoice.LIGHT -> stringResource(R.string.theme_picker_day)
                        selected -> stringResource(R.string.theme_picker_night)
                        else -> null
                    }
                    ThemePreviewCard(
                        choice = choice,
                        themeColor = themeColor,
                        selected = selected,
                        tag = tag,
                        // Always reserve the tag line so toggling "follow system" never shifts layout.
                        reserveTagLine = true,
                        modifier = if (compact) Modifier.fillMaxWidth() else Modifier.weight(1f),
                        onClick = {
                            tick()
                            when {
                                choice == ThemeChoice.LIGHT -> onThemeChange(ThemeMode.LIGHT, darkStyle)
                                following -> onThemeChange(ThemeMode.FOLLOW_SYSTEM, choice.darkStyle!!)
                                else -> onThemeChange(choice.mode, choice.darkStyle!!)
                            }
                        }
                    )
                }
            }

        }
        SettingsDivider()

        SwitchSettingItem(
            title = stringResource(R.string.theme_picker_follow_title),
            subtitle = if (following) {
                stringResource(
                    R.string.theme_picker_follow_now,
                    stringResource((if (systemDark) ThemeChoice.entries.first { it.darkStyle == darkStyle } else ThemeChoice.LIGHT).labelRes())
                )
            } else {
                stringResource(R.string.theme_picker_follow_sub)
            },
            icon = Icons.Outlined.BrightnessAuto,
            checked = following,
            onCheckedChange = { follow ->
                tick()
                if (follow) {
                    onThemeChange(ThemeMode.FOLLOW_SYSTEM, darkStyle)
                } else {
                    // Freeze what is on screen now, so turning the switch off changes nothing visible.
                    onThemeChange(if (systemDark) ThemeMode.DARK else ThemeMode.LIGHT, darkStyle)
                }
            }
        )
    }
}

@Composable
private fun ThemePreviewCard(
    choice: ThemeChoice,
    themeColor: Int,
    selected: Boolean,
    tag: String?,
    reserveTagLine: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = AppTokens.colors
    val preview = remember(choice, themeColor) {
        DesignTokens.palette(choice.variant, themeColor).toCompose(choice.variant)
    }
    val reduceMotion = rememberReduceMotion()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) 0.97f else 1f,
        animationSpec = tween(if (reduceMotion) 0 else 120),
        label = "themeCardPress"
    )
    val borderWidth by animateDpAsState(
        targetValue = if (selected) 2.dp else 1.dp,
        animationSpec = tween(if (reduceMotion) 0 else 160),
        label = "themeCardBorder"
    )
    val name = stringResource(choice.labelRes())
    val previewDescription = stringResource(R.string.theme_picker_preview_cd, name)

    Surface(
        modifier = modifier
            .scale(pressScale)
            .clip(AppRadius.lg)
            .selectable(
                selected = selected,
                interactionSource = interaction,
                indication = androidx.compose.material3.ripple(),
                role = Role.RadioButton,
                onClick = onClick
            ),
        shape = AppRadius.lg,
        color = colors.bgSurface,
        border = BorderStroke(
            borderWidth,
            if (selected) colors.accentPrimary else colors.borderSubtle
        )
    ) {
        Column(modifier = Modifier.padding(DesignTokens.Space.S.dp)) {
            LauncherMiniature(
                tokens = preview,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 10f)
                    .clip(AppRadius.md)
                    .border(1.dp, colors.borderSubtle, AppRadius.md)
                    .semantics { contentDescription = previewDescription }
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = DesignTokens.Space.TOUCH.dp)
                    .padding(start = DesignTokens.Space.XS.dp, top = DesignTokens.Space.S.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(choice.descriptionRes()),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    // Day / night tag on its own line (never over the miniature or the name); the
                    // line is always reserved so cards keep one height in every mode.
                    if (reserveTagLine) {
                        Box(
                            modifier = Modifier
                                .padding(top = DesignTokens.Space.XS.dp)
                                .heightIn(min = 20.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (tag != null) {
                                Surface(shape = AppRadius.pill, color = colors.accentContainer) {
                                    Text(
                                        text = tag,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.accentOnContainer,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.width(DesignTokens.Space.S.dp))
                SelectionMark(selected = selected, colors = colors)
            }
        }
    }
}

@Composable
private fun SelectionMark(selected: Boolean, colors: AppColorTokens) {
    val selectedText = stringResource(R.string.theme_picker_selected)
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(CircleShape)
            .then(
                if (selected) Modifier.semantics { contentDescription = selectedText } else Modifier
            ),
        contentAlignment = Alignment.Center
    ) {
        if (selected) {
            Surface(shape = CircleShape, color = colors.accentPrimary, modifier = Modifier.size(22.dp)) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    tint = colors.accentOnPrimary,
                    modifier = Modifier.padding(3.dp)
                )
            }
        } else {
            Surface(
                shape = CircleShape,
                color = colors.bgSurface,
                border = BorderStroke(1.5.dp, colors.borderStrong),
                modifier = Modifier.size(20.dp)
            ) {}
        }
    }
}

/**
 * A miniature of the launcher's main screen (navigation rail, cover grid, detail panel) painted
 * only with [tokens]. Light uses a soft shadow step; dark themes use hairlines, as in the app.
 */
@Composable
private fun LauncherMiniature(tokens: AppColorTokens, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val u = w / 100f // 1 unit = 1% of width
        drawRect(tokens.bgCanvas)

        // Navigation rail
        val railW = 11 * u
        drawRect(tokens.bgSurface, size = Size(railW, h))
        if (tokens.usesHairlineElevation) {
            drawLine(tokens.borderSubtle, Offset(railW, 0f), Offset(railW, h), strokeWidth = 1f)
        }
        val dot = 3.2f * u
        repeat(4) { i ->
            val y = 8 * u + i * 9 * u
            val c = if (i == 0) tokens.accentPrimary else tokens.textMuted
            drawRoundRect(
                color = c,
                topLeft = Offset((railW - dot) / 2f, y),
                size = Size(dot, dot),
                cornerRadius = CornerRadius(dot / 2f)
            )
        }

        // Cover grid (2 x 2)
        val gridX = railW + 4 * u
        val panelX = 63 * u
        val tileGap = 3 * u
        val tileW = (panelX - gridX - 4 * u - tileGap) / 2f
        val tileH = (h - 8 * u - tileGap) / 2f
        for (row in 0..1) for (col in 0..1) {
            val x = gridX + col * (tileW + tileGap)
            val y = 4 * u + row * (tileH + tileGap)
            tile(tokens, Offset(x, y), Size(tileW, tileH), highlighted = row == 0 && col == 0, u = u)
        }

        // Detail panel
        val panelW = w - panelX - 4 * u
        val panelTop = 4 * u
        val panelH = h - 8 * u
        surfaceBlock(tokens, Offset(panelX, panelTop), Size(panelW, panelH), radius = 2.4f * u)
        val px = panelX + 4 * u
        drawRoundRect(tokens.textPrimary, Offset(px, panelTop + 5 * u), Size(panelW * 0.62f, 3.4f * u), CornerRadius(u))
        drawRoundRect(tokens.textSecondary, Offset(px, panelTop + 11 * u), Size(panelW * 0.78f, 2f * u), CornerRadius(u))
        drawRoundRect(tokens.textMuted, Offset(px, panelTop + 15 * u), Size(panelW * 0.5f, 2f * u), CornerRadius(u))
        // Primary action
        val btnH = 6 * u
        drawRoundRect(
            tokens.accentPrimary,
            Offset(px, panelTop + panelH - btnH - 4 * u),
            Size(panelW - 8 * u, btnH),
            CornerRadius(btnH / 2f)
        )
        drawRoundRect(
            tokens.accentOnPrimary,
            Offset(px + (panelW - 8 * u) / 2f - 5 * u, panelTop + panelH - btnH / 2f - 4 * u - 0.8f * u),
            Size(10 * u, 1.6f * u),
            CornerRadius(u)
        )
    }
}

private fun DrawScope.surfaceBlock(tokens: AppColorTokens, topLeft: Offset, size: Size, radius: Float) {
    if (!tokens.usesHairlineElevation) {
        // Light: one soft shadow step.
        drawRoundRect(
            tokens.borderSubtle,
            topLeft + Offset(0f, radius * 0.35f),
            size,
            CornerRadius(radius)
        )
    }
    drawRoundRect(tokens.bgSurface, topLeft, size, CornerRadius(radius))
    if (tokens.usesHairlineElevation) {
        drawRoundRect(tokens.borderSubtle, topLeft, size, CornerRadius(radius), style = Stroke(width = 1.2f))
    }
}

private fun DrawScope.tile(tokens: AppColorTokens, topLeft: Offset, size: Size, highlighted: Boolean, u: Float) {
    surfaceBlock(tokens, topLeft, size, radius = 2f * u)
    // Cover art placeholder
    val art = Size(size.width - 3 * u, size.height * 0.56f)
    drawRoundRect(tokens.bgSunken, topLeft + Offset(1.5f * u, 1.5f * u), art, CornerRadius(1.4f * u))
    drawRoundRect(
        tokens.textPrimary,
        topLeft + Offset(1.5f * u, 1.5f * u + art.height + 2 * u),
        Size(size.width * 0.6f, 1.8f * u),
        CornerRadius(u)
    )
    if (highlighted) {
        drawRoundRect(
            tokens.accentPrimary,
            topLeft,
            size,
            CornerRadius(2f * u),
            style = Stroke(width = 0.7f * u)
        )
    }
}

private fun ThemeChoice.labelRes(): Int = when (this) {
    ThemeChoice.LIGHT -> R.string.settings_appearance_theme_mode_light
    ThemeChoice.DARK -> R.string.settings_appearance_theme_mode_dark
    ThemeChoice.AMOLED -> R.string.theme_picker_amoled
}

private fun ThemeChoice.descriptionRes(): Int = when (this) {
    ThemeChoice.LIGHT -> R.string.theme_picker_light_desc
    ThemeChoice.DARK -> R.string.theme_picker_dark_desc
    ThemeChoice.AMOLED -> R.string.theme_picker_amoled_desc
}
