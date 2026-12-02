package com.app.ralaunch.feature.steam.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * 下载页的来源切换：GOG（既有流程）/ Steam。
 * GOG 内容由调用方传入，避免在这里复制 GOG 的导航参数。
 */
@Composable
fun DownloadSourceHost(
    onNavigateToImport: (gamePath: String?, modLoaderPath: String?, gameName: String?) -> Unit,
    gogContent: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier
) {
    var steam by rememberSaveable { mutableStateOf(false) }
    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(selected = !steam, onClick = { steam = false }, label = { Text("GOG") })
            FilterChip(selected = steam, onClick = { steam = true }, label = { Text("Steam") })
        }
        if (steam) {
            SteamScreenWrapper(onNavigateToImport = onNavigateToImport)
        } else {
            gogContent(Modifier)
        }
    }
}
