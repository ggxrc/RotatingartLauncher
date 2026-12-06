package com.app.ralaunch.feature.steam.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.ui.graphics.Color
import com.app.ralaunch.core.theme.AppTokens
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.app.ralaunch.feature.installer.EverestBuild

/**
 * 下载页的来源切换：GOG（既有流程）/ Steam。
 * GOG 内容由调用方传入，避免在这里复制 GOG 的导航参数。
 */
@Composable
fun DownloadSourceHost(
    onNavigateToImport: (gamePath: String?, modLoaderPath: String?, gameName: String?, everestBuild: EverestBuild?) -> Unit,
    gogContent: @Composable (Modifier) -> Unit,
    onOpenConnections: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var steam by rememberSaveable { mutableStateOf(false) }
    Column(modifier = modifier.fillMaxSize()) {
        // Source switch: one segmented control, the selected side in the accent container
        // with a check mark (design.md §8 "selecionado").
        val colors = AppTokens.colors
        val segmentColors = SegmentedButtonDefaults.colors(
            activeContainerColor = colors.accentContainer,
            activeContentColor = colors.accentOnContainer,
            activeBorderColor = colors.accentPrimary,
            inactiveContainerColor = Color.Transparent,
            inactiveContentColor = colors.textPrimary,
            inactiveBorderColor = colors.borderStrong
        )
        com.app.ralaunch.core.ui.component.PageTitle(
            text = androidx.compose.ui.res.stringResource(com.app.ralaunch.R.string.main_download)
        )
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .padding(start = 24.dp, end = 24.dp, bottom = 12.dp)
                .widthIn(max = 360.dp)
        ) {
            listOf("GOG", "Steam").forEachIndexed { index, label ->
                SegmentedButton(
                    selected = (index == 1) == steam,
                    onClick = { steam = index == 1 },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = 2),
                    colors = segmentColors,
                    label = { Text(label) }
                )
            }
        }
        if (steam) {
            SteamScreenWrapper(
                onNavigateToImport = onNavigateToImport,
                onOpenConnections = onOpenConnections
            )
        } else {
            gogContent(Modifier)
        }
    }
}
