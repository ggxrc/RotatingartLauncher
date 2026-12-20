package com.app.ralaunch.feature.installer.ui

import com.app.ralaunch.core.ui.component.AdaptiveSplit
import com.app.ralaunch.core.theme.AppTokens
import com.app.ralaunch.core.theme.AppRadius
import com.app.ralaunch.core.ui.component.AppCard
import com.app.ralaunch.core.ui.component.surfaceFill
import com.app.ralaunch.core.ui.component.appPrimaryButtonColors
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.draw.shadow
import androidx.annotation.DrawableRes
import androidx.compose.animation.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.app.ralaunch.R
import com.app.ralaunch.feature.installer.contract.InstallerUiState
import java.io.File

/**
 * 游戏导入 Screen - 现代化双栏布局
 * 
 * 状态由外部管理，避免导航时丢失
 */
@Composable
fun ImportScreenWrapper(
    gameFilePath: String? = null,
    detectedGameId: String? = null,
    modLoaderFilePath: String? = null,
    detectedModLoaderId: String? = null,
    importUiState: InstallerUiState = InstallerUiState(),
    onBack: () -> Unit = {},
    onStartImport: () -> Unit = {},
    onSelectGameFile: () -> Unit = {},
    onSelectModLoader: () -> Unit = {},
    onDismissError: () -> Unit = {}
) {
    // UI
    ModernImportScreen(
        gameFilePath = gameFilePath,
        detectedGameId = detectedGameId,
        modLoaderFilePath = modLoaderFilePath,
        detectedModLoaderId = detectedModLoaderId,
        isImporting = importUiState.isImporting,
        importProgress = importUiState.progress,
        importStatus = importUiState.status,
        errorMessage = importUiState.errorMessage,
        onSelectGameFile = onSelectGameFile,
        onSelectModLoader = onSelectModLoader,
        onStartImport = onStartImport,
        onDismissError = onDismissError
    )
}

/**
 * 现代化导入界面
 */
@Composable
private fun ModernImportScreen(
    gameFilePath: String?,
    detectedGameId: String?,
    modLoaderFilePath: String?,
    detectedModLoaderId: String?,
    isImporting: Boolean,
    importProgress: Int,
    importStatus: String,
    errorMessage: String?,
    onSelectGameFile: () -> Unit,
    onSelectModLoader: () -> Unit,
    onStartImport: () -> Unit,
    onDismissError: () -> Unit
) {
    val hasFiles = !gameFilePath.isNullOrEmpty() || !modLoaderFilePath.isNullOrEmpty()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // 主内容 - 双栏布局
        AdaptiveSplit(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
            firstFraction = 0.45f,
            compactFirstFraction = 0.38f,
            first = { paneModifier, _ ->
                Column(paneModifier) {
                    AnimatedContent(
                        targetState = isImporting,
                        modifier = Modifier.fillMaxSize(),
                        transitionSpec = {
                            (fadeIn() + scaleIn(initialScale = 0.96f)) togetherWith
                                (fadeOut() + scaleOut(targetScale = 1.04f))
                        },
                        label = "import_left_panel_switch"
                    ) { importing ->
                        if (importing) {
                            ImportProgressPanel(
                                importProgress = importProgress,
                                importStatus = importStatus,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Column(modifier = Modifier.fillMaxSize()) {
                                // 上部：标题
                                // the screen already pads 24 dp, so the title sits on the shared 24 dp line
                                com.app.ralaunch.core.ui.component.PageTitle(
                                    text = stringResource(R.string.main_import_game),
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 12.dp)
                                )

                                // 检测结果（选择文件后显示）
                                val displayName = detectedModLoaderId ?: detectedGameId
                                val displayLabel = if (detectedModLoaderId != null) {
                                    stringResource(R.string.import_detected_modloader_label)
                                } else {
                                    stringResource(R.string.import_detected_game_label)
                                }

                                AnimatedVisibility(
                                    visible = displayName != null,
                                    enter = fadeIn() + scaleIn(),
                                    exit = fadeOut() + scaleOut()
                                ) {
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 12.dp),
                                        shape = RoundedCornerShape(16.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        tonalElevation = 2.dp
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(16.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.CheckCircle,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(28.dp)
                                            )
                                            Spacer(modifier = Modifier.width(12.dp))
                                            Column {
                                                Text(
                                                    text = displayLabel,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                                )
                                                Text(
                                                    text = displayName ?: "",
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                                )
                                            }
                                        }
                                    }
                                }

                                // 中部：引导教程（可滚动）
                                val guideScrollState = rememberScrollState()
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .verticalScroll(guideScrollState),
                                    verticalArrangement = Arrangement.spacedBy(16.dp)
                                ) {
                                    // Step 1: 购买游戏
                                    ImportGuideSection(
                                        title = stringResource(R.string.import_guide_step1_title),
                                        icon = Icons.Outlined.ShoppingCart,
                                        steps = listOf(
                                            stringResource(R.string.import_guide_step1_item1),
                                            stringResource(R.string.import_guide_step1_item2),
                                            stringResource(R.string.import_guide_step1_item3)
                                        )
                                    )

                                    // Step 2: 下载游戏
                                    ImportGuideSection(
                                        title = stringResource(R.string.import_guide_step2_title),
                                        icon = Icons.Outlined.CloudDownload,
                                        steps = listOf(
                                            stringResource(R.string.import_guide_step2_item1),
                                            stringResource(R.string.import_guide_step2_item2),
                                            stringResource(R.string.import_guide_step2_item3),
                                            stringResource(R.string.import_guide_step2_item4)
                                        ),
                                        imageResId = R.drawable.guide_gog_download,
                                        // the GOG download panel only: no page background around it
                                        imageCrop = androidx.compose.ui.geometry.Rect(0.0625f, 0.351f, 0.9677f, 1f)
                                    )

                                    // Step 3: 模组加载器（可选）
                                    ImportGuideSection(
                                        title = stringResource(R.string.import_guide_step3_title),
                                        icon = Icons.Outlined.Build,
                                        steps = listOf(
                                            stringResource(R.string.import_guide_step3_item1),
                                            stringResource(R.string.import_guide_step3_item2),
                                            stringResource(R.string.import_guide_step3_item3),
                                            "",
                                            stringResource(R.string.import_guide_step3_item4),
                                            stringResource(R.string.import_guide_step3_item5),
                                            stringResource(R.string.import_guide_step3_item6)
                                        ),
                                        imageResId = R.drawable.guide_tmodloader_download,
                                        // the release's asset list, inside the page border
                                        imageCrop = androidx.compose.ui.geometry.Rect(0.02f, 0.42f, 0.94f, 0.885f)
                                    )

                                    // Step 4: 导入到启动器
                                    ImportGuideSection(
                                        title = stringResource(R.string.import_guide_step4_title),
                                        icon = Icons.Outlined.InstallMobile,
                                        steps = listOf(
                                            stringResource(R.string.import_guide_step4_item1),
                                            stringResource(R.string.import_guide_step4_item2),
                                            stringResource(R.string.import_guide_step4_item3),
                                            stringResource(R.string.import_guide_step4_item4),
                                            stringResource(R.string.import_guide_step4_item5)
                                        )
                                    )
                                    // the page's bottom margin lives inside the scroll, so content scrolls to the edge
                                    Spacer(modifier = Modifier.height(8.dp))
                                }
                            }
                        }
                    }
                }

            },
            second = { paneModifier, compact ->
                Column(
                    modifier = paneModifier
                        .padding(top = if (compact) 0.dp else 38.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.Top
                ) {
                    // 游戏文件卡片
                    ModernFileCard(
                        title = stringResource(R.string.import_game_file),
                        subtitle = if (gameFilePath != null) File(gameFilePath).name else stringResource(R.string.import_game_file_subtitle_hint),
                        icon = Icons.Outlined.SportsEsports,
                        isSelected = gameFilePath != null,
                        isPrimary = true,
                        onClick = onSelectGameFile,
                        enabled = !isImporting
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    // 模组加载器卡片
                    ModernFileCard(
                        title = stringResource(R.string.import_modloader_file),
                        subtitle = if (modLoaderFilePath != null) File(modLoaderFilePath).name else stringResource(R.string.import_modloader_subtitle_hint),
                        icon = Icons.Outlined.Build,
                        isSelected = modLoaderFilePath != null,
                        isPrimary = false,
                        badge = stringResource(R.string.import_optional_badge),
                        onClick = onSelectModLoader,
                        enabled = !isImporting
                    )

                    // 错误显示
                    AnimatedVisibility(
                        visible = errorMessage != null,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically()
                    ) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 16.dp),
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.errorContainer
                        ) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Default.Error,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = errorMessage ?: "",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = onDismissError) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = stringResource(R.string.close),
                                        tint = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))

                    // 导入按钮
                    Button(
                        onClick = onStartImport,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        enabled = !isImporting && hasFiles,
                        shape = AppRadius.pill,
                        colors = appPrimaryButtonColors()
                    ) {
                        if (isImporting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = ProgressIndicatorDefaults.CircularStrokeWidth
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = stringResource(R.string.import_in_progress_percent, importProgress),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        } else {
                            Icon(
                                Icons.Default.Download,
                                contentDescription = null,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = stringResource(R.string.import_start),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        )
    }
}

@Composable
private fun ImportProgressPanel(
    importProgress: Int,
    importStatus: String,
    modifier: Modifier = Modifier
) {
    val progress = importProgress.coerceIn(0, 100)
    val statusText = if (importStatus.isBlank()) stringResource(R.string.import_preparing_import) else importStatus
    val statusScrollState = rememberScrollState()

    Surface(
        modifier = modifier,
        shape = AppRadius.lg,
        color = surfaceFill(),
        border = if (AppTokens.colors.usesHairlineElevation) BorderStroke(1.dp, AppTokens.colors.borderSubtle) else null,
        tonalElevation = 2.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp)
        ) {
            Text(
                text = stringResource(R.string.import_progress_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(
                            progress = { progress / 100f },
                            modifier = Modifier.size(136.dp),
                            strokeWidth = 10.dp
                        )
                        Text(
                            text = "$progress%",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(96.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f)
                    ) {
                        Text(
                            text = statusText,
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(statusScrollState)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

/**
 * 功能特性项
 */
@Composable
private fun FeatureItem(
    icon: ImageVector,
    text: String
) {
    Row(
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = AppTokens.colors.textSecondary
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * 现代化文件选择卡片
 */
@Composable
private fun ModernFileCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    isSelected: Boolean,
    isPrimary: Boolean,
    onClick: () -> Unit,
    enabled: Boolean,
    badge: String? = null
) {
    val tokens = AppTokens.colors

    // Card (design.md §8.4): bg.surface, radius lg, level 1 (shadow in Light, hairline in dark
    // themes); selected = 2 dp accent border.
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (!tokens.usesHairlineElevation) {
                    Modifier.shadow(3.dp, AppRadius.lg, clip = false,
                        ambientColor = tokens.textPrimary.copy(alpha = 0.10f),
                        spotColor = tokens.textPrimary.copy(alpha = 0.16f))
                } else Modifier
            )
            .clip(AppRadius.lg)
            .clickable(enabled = enabled, onClick = onClick),
        shape = AppRadius.lg,
        color = surfaceFill(),
        border = when {
            isSelected -> BorderStroke(2.dp, tokens.accentPrimary)
            tokens.usesHairlineElevation -> BorderStroke(1.dp, tokens.borderSubtle)
            else -> null
        }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 图标
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        if (isSelected) tokens.accentContainer else tokens.bgSunken
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isSelected) Icons.Default.CheckCircle else icon,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = if (isSelected) tokens.accentOnContainer else tokens.textSecondary
                )
            }

            Spacer(modifier = Modifier.width(16.dp))

            // 文本
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    badge?.let {
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = AppRadius.pill,
                            color = MaterialTheme.colorScheme.tertiaryContainer
                        ) {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // 箭头图标
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = AppTokens.colors.textMuted
            )
        }
    }
}

/**
 * 导入引导步骤区块（支持可选参考图片）
 */
@Composable
private fun ImportGuideSection(
    title: String,
    icon: ImageVector,
    steps: List<String>,
    @DrawableRes imageResId: Int? = null,
    /** Region of the screenshot the step refers to, as fractions (l, t, r, b) of the image. */
    imageCrop: androidx.compose.ui.geometry.Rect? = null
) {
    AppCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = AppTokens.colors.textSecondary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(modifier = Modifier.height(8.dp))

            // 步骤列表（跳过空字符串，用于分组间隔）
            var stepNumber = 1
            steps.forEach { step ->
                if (step.isBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                } else if (step.startsWith("  ")) {
                    // 缩进子项（无编号）
                    Text(
                        text = step.trimStart(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        modifier = Modifier.padding(start = 22.dp, bottom = 2.dp)
                    )
                } else {
                    Row(
                        modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = "${stepNumber}.",
                            style = MaterialTheme.typography.bodySmall,
                            color = AppTokens.colors.textSecondary,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.width(18.dp)
                        )
                        Text(
                            text = step,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    stepNumber++
                }
            }

            // 可选参考截图
            if (imageResId != null) {
                Spacer(modifier = Modifier.height(8.dp))
                // Third-party screenshot, framed as media (design.md §8.4): cropped to the part
                // the step refers to (the installer list at the bottom), hairline frame, radius md.
                val bitmap = androidx.compose.ui.graphics.ImageBitmap.imageResource(id = imageResId)
                val painter = remember(bitmap, imageCrop) {
                    val crop = imageCrop ?: androidx.compose.ui.geometry.Rect(0f, 0f, 1f, 1f)
                    val left = (crop.left * bitmap.width).toInt()
                    val top = (crop.top * bitmap.height).toInt()
                    androidx.compose.ui.graphics.painter.BitmapPainter(
                        bitmap,
                        srcOffset = androidx.compose.ui.unit.IntOffset(left, top),
                        srcSize = androidx.compose.ui.unit.IntSize(
                            (crop.right * bitmap.width).toInt() - left,
                            (crop.bottom * bitmap.height).toInt() - top
                        )
                    )
                }
                Image(
                    painter = painter,
                    contentDescription = stringResource(R.string.import_reference_screenshot),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(com.app.ralaunch.core.theme.AppRadius.md)
                        .border(1.dp, AppTokens.colors.borderSubtle, com.app.ralaunch.core.theme.AppRadius.md),
                    contentScale = ContentScale.FillWidth
                )
            }
        }
    }
}
