package com.app.ralaunch.core.common

import com.app.ralaunch.core.theme.OverlayColors
import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 调试日志覆盖层
 *
 * 半透明字体在游戏屏幕上全屏显示最近日志，不拦截触摸事件。
 */
@Composable
fun DebugLogOverlay(
    visible: Boolean,
    modifier: Modifier = Modifier
) {
    val recentLogs by ConsoleManager.recentLogs.collectAsState()

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier
    ) {
        // 全屏显示，不拦截触摸
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.Top,
            horizontalAlignment = Alignment.Start
        ) {
            recentLogs.forEach { entry ->
                DebugLogLine(entry)
            }
        }
    }
}

@Composable
private fun DebugLogLine(entry: ConsoleManager.LogEntry) {
    val levelColor = when (entry.level) {
        ConsoleManager.LogLevel.E -> OverlayColors.logError
        ConsoleManager.LogLevel.W -> OverlayColors.logWarn
        ConsoleManager.LogLevel.I -> OverlayColors.logInfo
        ConsoleManager.LogLevel.D -> OverlayColors.logDebug
        ConsoleManager.LogLevel.V -> OverlayColors.logVerbose
    }

    Text(
        text = "${entry.timestamp} ${entry.level.name}/${entry.tag}: ${entry.message}",
        style = MaterialTheme.typography.labelSmall.copy(
            fontFamily = FontFamily.Monospace,
            fontSize = 9.sp,
            lineHeight = 12.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.3.sp
        ),
        color = levelColor,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth()
    )
}
