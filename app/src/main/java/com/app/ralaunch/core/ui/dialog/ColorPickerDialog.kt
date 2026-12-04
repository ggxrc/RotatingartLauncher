package com.app.ralaunch.core.ui.dialog

import com.app.ralaunch.core.theme.AppTokens
import com.app.ralaunch.core.theme.AppRadius
import androidx.compose.ui.platform.LocalConfiguration
import com.app.ralaunch.core.ui.component.appPrimaryButtonColors
import com.app.ralaunch.core.ui.component.DialogThemeScrim
import com.app.ralaunch.core.theme.OverlayColors
import com.app.ralaunch.core.theme.DesignTokens
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.app.ralaunch.R
import androidx.compose.ui.res.stringResource
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 颜色选择器对话框 - Compose Multiplatform 版本（横屏双栏布局，支持透明度）
 */
@Composable
fun ColorPickerDialog(
    currentColor: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val titleText = stringResource(R.string.color_picker_title)
    val alphaLabelText = stringResource(R.string.color_picker_alpha)
    val presetsLabelText = stringResource(R.string.color_picker_presets)
    val confirmText = stringResource(R.string.confirm)
    val cancelText = stringResource(R.string.cancel)

    var hsvColor by remember { mutableStateOf(HsvColor.fromArgb(currentColor)) }
    // 提取当前颜色的 alpha 值
    var alpha by remember { mutableFloatStateOf(((currentColor shr 24) and 0xFF) / 255f) }

    val presetColors = DesignTokens.PickerSwatches.map { it.toInt() }

    val tokens = AppTokens.colors
    // Landscape phones are short: size the picker from the screen height so the dialog keeps a
    // margin above and below (design.md §5 safe areas).
    val maxPickerRow = (LocalConfiguration.current.screenHeightDp.dp - 236.dp).coerceAtLeast(150.dp)
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier
            .widthIn(min = 560.dp, max = 640.dp)
            .padding(vertical = 16.dp)
            .then(
                if (tokens.usesHairlineElevation) Modifier.border(1.dp, tokens.borderSubtle, AppRadius.xl) else Modifier
            ),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        shape = AppRadius.xl,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            DialogThemeScrim()
            Text(
                titleText,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val leftColumnWidth = 112.dp
                val rightColumnWidth = 130.dp
                val horizontalGap = 12.dp
                val middleWidth =
                    (maxWidth - leftColumnWidth - rightColumnWidth - horizontalGap * 2).coerceAtLeast(220.dp)
                val squareSize = middleWidth.coerceIn(220.dp, 320.dp)
                val pickerRowHeight = minOf(squareSize + 52.dp, maxPickerRow)

                // 三栏横向布局
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(pickerRowHeight),
                    horizontalArrangement = Arrangement.spacedBy(horizontalGap)
                ) {
                    // 左侧：颜色预览 + 信息
                    Column(
                        modifier = Modifier
                            .width(leftColumnWidth)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        // 颜色预览方块（带透明度）
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .checkerboardBackground()
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color(hsvColor.toArgb()).copy(alpha = alpha))
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                            )
                        }

                        // HEX 值（含透明度）
                        val alphaHex = (alpha * 255).roundToInt().toString(16).uppercase().padStart(2, '0')
                        val colorHex = Integer.toHexString(hsvColor.toArgb() and 0x00FFFFFF).uppercase().padStart(6, '0')
                        Text(
                            text = "#$alphaHex$colorHex",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        // RGBA 值
                        val color = hsvColor.toArgb()
                        val r = (color shr 16) and 0xFF
                        val g = (color shr 8) and 0xFF
                        val b = color and 0xFF
                        val a = (alpha * 255).roundToInt()
                        Text(
                            text = "RGBA($r,$g,$b,$a)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // 中间：饱和度/明度选择器 + 色相条
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // 饱和度/明度选择器
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .aspectRatio(1f, matchHeightConstraintsFirst = true)
                                    .clip(RoundedCornerShape(12.dp))
                            ) {
                                SaturationValueSelector(
                                    hue = hsvColor.hue,
                                    saturation = hsvColor.saturation,
                                    value = hsvColor.value,
                                    onSaturationValueChange = { s, v ->
                                        hsvColor = hsvColor.copy(saturation = s, value = v)
                                    }
                                )
                            }
                        }

                        // 色相选择条（彩虹条）
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(16.dp)
                                .clip(RoundedCornerShape(6.dp))
                        ) {
                            HueSelector(
                                hue = hsvColor.hue,
                                onHueChange = { h ->
                                    hsvColor = hsvColor.copy(hue = h)
                                }
                            )
                        }

                        // 透明度选择条
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = alphaLabelText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(16.dp)
                                    .clip(RoundedCornerShape(6.dp))
                            ) {
                                AlphaSelector(
                                    hue = hsvColor.hue,
                                    saturation = hsvColor.saturation,
                                    value = hsvColor.value,
                                    alpha = alpha,
                                    onAlphaChange = { a -> alpha = a }
                                )
                            }
                            Text(
                                text = "${(alpha * 100).roundToInt()}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(32.dp)
                            )
                        }
                    }

                    // 右侧：预设颜色（竖向两列）
                    Column(
                        modifier = Modifier
                            .width(rightColumnWidth)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = presetsLabelText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        // 4 × 4 swatches fit without scrolling, so none is cut off.
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(4),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            userScrollEnabled = false,
                            modifier = Modifier.weight(1f)
                        ) {
                            items(presetColors) { presetColor ->
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Color(presetColor))
                                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp))
                                        .clickable {
                                            hsvColor = HsvColor.fromArgb(presetColor)
                                        }
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    // 返回带有 alpha 的完整颜色值
                    val alphaInt = (alpha * 255).roundToInt().coerceIn(0, 255)
                    val colorWithAlpha = (alphaInt shl 24) or (hsvColor.toArgb() and 0x00FFFFFF)
                    onSelect(colorWithAlpha)
                    onDismiss()
                },
                colors = appPrimaryButtonColors(),
                modifier = Modifier.heightIn(min = com.app.ralaunch.core.ui.component.AppButtonHeight)
            ) {
                Text(confirmText)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(cancelText)
            }
        }
    )
}


@Composable
private fun SaturationValueSelector(
    hue: Float,
    saturation: Float,
    value: Float,
    onSaturationValueChange: (Float, Float) -> Unit
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { size = it }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val s = (offset.x / size.width).coerceIn(0f, 1f)
                    val v = 1f - (offset.y / size.height).coerceIn(0f, 1f)
                    onSaturationValueChange(s, v)
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    val s = (change.position.x / size.width).coerceIn(0f, 1f)
                    val v = 1f - (change.position.y / size.height).coerceIn(0f, 1f)
                    onSaturationValueChange(s, v)
                }
            }
    ) {
        // 色相背景
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.hsv(hue, 1f, 1f))
        )
        // 饱和度渐变
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(OverlayColors.onMedia, Color.Transparent)
                    )
                )
        )
        // 明度渐变
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, OverlayColors.mediaScrim)
                    )
                )
        )
        // 选择指示器
        if (size.width > 0 && size.height > 0) {
            val selectorSizePx = with(density) { 20.dp.roundToPx() }
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            x = (saturation * size.width - selectorSizePx / 2f)
                                .coerceIn(0f, (size.width - selectorSizePx).toFloat()).roundToInt(),
                            y = ((1f - value) * size.height - selectorSizePx / 2f)
                                .coerceIn(0f, (size.height - selectorSizePx).toFloat()).roundToInt()
                        )
                    }
                    .size(20.dp)
                    .border(2.dp, OverlayColors.onMedia, CircleShape)
                    .padding(2.dp)
                    .background(Color.hsv(hue, saturation, value), CircleShape)
            )
        }
    }
}

private fun Modifier.checkerboardBackground(
    cellSize: Dp = 8.dp,
    lightColor: Color = OverlayColors.checkerLight,
    darkColor: Color = OverlayColors.checkerDark
): Modifier = drawBehind {
    val cellPx = cellSize.toPx().coerceAtLeast(1f)
    var y = 0f
    var row = 0

    while (y < size.height) {
        var x = 0f
        var column = 0
        while (x < size.width) {
            val rectColor = if ((row + column) % 2 == 0) lightColor else darkColor
            drawRect(
                color = rectColor,
                topLeft = Offset(x, y),
                size = Size(
                    width = min(cellPx, size.width - x),
                    height = min(cellPx, size.height - y)
                )
            )
            x += cellPx
            column++
        }
        y += cellPx
        row++
    }
}

@Composable
private fun HueSelector(
    hue: Float,
    onHueChange: (Float) -> Unit
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current

    val hueGradient = Brush.horizontalGradient(
        colors = (0..360 step 30).map { Color.hsv(it.toFloat(), 1f, 1f) }
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { size = it }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val h = (offset.x / size.width * 360f).coerceIn(0f, 360f)
                    onHueChange(h)
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    val h = (change.position.x / size.width * 360f).coerceIn(0f, 360f)
                    onHueChange(h)
                }
            }
            .background(hueGradient)
    ) {
        // 选择指示器
        if (size.width > 0) {
            val markerWidthPx = with(density) { 6.dp.roundToPx() }
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            x = (hue / 360f * size.width - markerWidthPx / 2f).roundToInt(),
                            y = 0
                        )
                    }
                    .fillMaxHeight()
                    .width(6.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(3.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(3.dp))
            )
        }
    }
}

@Composable
private fun AlphaSelector(
    hue: Float,
    saturation: Float,
    value: Float,
    alpha: Float,
    onAlphaChange: (Float) -> Unit
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current

    val currentColor = Color.hsv(hue, saturation, value)
    val alphaGradient = Brush.horizontalGradient(
        colors = listOf(Color.Transparent, currentColor)
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { size = it }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val a = (offset.x / size.width).coerceIn(0f, 1f)
                    onAlphaChange(a)
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    val a = (change.position.x / size.width).coerceIn(0f, 1f)
                    onAlphaChange(a)
                }
            }
    ) {
        // 棋盘格背景
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(OverlayColors.checkerDark, OverlayColors.checkerLight)
                    )
                )
        )
        // Alpha 渐变
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(alphaGradient)
        )
        // 选择指示器
        if (size.width > 0) {
            val markerWidthPx = with(density) { 6.dp.roundToPx() }
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            x = (alpha * size.width - markerWidthPx / 2f).roundToInt(),
                            y = 0
                        )
                    }
                    .fillMaxHeight()
                    .width(6.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(3.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(3.dp))
            )
        }
    }
}

private data class HsvColor(
    val hue: Float,
    val saturation: Float,
    val value: Float
) {
    fun toArgb(): Int {
        val c = value * saturation
        val x = c * (1 - kotlin.math.abs((hue / 60f) % 2 - 1))
        val m = value - c

        val (r1, g1, b1) = when {
            hue < 60 -> Triple(c, x, 0f)
            hue < 120 -> Triple(x, c, 0f)
            hue < 180 -> Triple(0f, c, x)
            hue < 240 -> Triple(0f, x, c)
            hue < 300 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }

        val r = ((r1 + m) * 255).roundToInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255).roundToInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255).roundToInt().coerceIn(0, 255)

        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    companion object {
        fun fromArgb(argb: Int): HsvColor {
            val r = ((argb shr 16) and 0xFF) / 255f
            val g = ((argb shr 8) and 0xFF) / 255f
            val b = (argb and 0xFF) / 255f

            val max = maxOf(r, g, b)
            val min = minOf(r, g, b)
            val delta = max - min

            val h = when {
                delta == 0f -> 0f
                max == r -> 60f * (((g - b) / delta) % 6)
                max == g -> 60f * (((b - r) / delta) + 2)
                else -> 60f * (((r - g) / delta) + 4)
            }.let { if (it < 0) it + 360 else it }

            val s = if (max == 0f) 0f else delta / max
            val v = max

            return HsvColor(h, s, v)
        }
    }
}
