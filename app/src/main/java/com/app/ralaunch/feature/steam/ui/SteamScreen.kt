package com.app.ralaunch.feature.steam.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.app.ralaunch.R
import com.app.ralaunch.core.theme.AppTokens
import com.app.ralaunch.feature.steam.model.SteamCloudDirection
import com.app.ralaunch.feature.steam.model.SteamDownloadEffort
import com.app.ralaunch.feature.steam.model.SteamDownloadState
import com.app.ralaunch.feature.steam.model.SteamGame
import com.app.ralaunch.feature.steam.model.SteamLoginState
import com.app.ralaunch.feature.steam.ui.components.SteamGuardDialog
import com.app.ralaunch.feature.steam.ui.components.SteamLoginForm
import com.app.ralaunch.feature.steam.vm.SteamUiState
import java.util.Locale

/**
 * Steam Downloads screen. Authentication lives under Settings → Connections;
 * this screen is shown once an account is connected (gated by [SteamScreenWrapper]).
 */
@Composable
fun SteamScreen(
    state: SteamUiState,
    onLogin: (String, String) -> Unit,
    onGuardCode: (String) -> Unit,
    onGuardCancel: () -> Unit,
    onCancelLogin: () -> Unit = {},
    onDownload: (SteamGame) -> Unit,
    onEffortChange: (SteamDownloadEffort) -> Unit = {},
    onCancelDownload: () -> Unit = {},
    onOpenImport: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(stringResource(R.string.steam_title), style = MaterialTheme.typography.headlineSmall)

        when (val login = state.login) {
            is SteamLoginState.LoggedIn -> {
                Text(stringResource(R.string.steam_signed_in_as, login.accountName))
                SteamDownloadContent(
                    state = state,
                    onDownload = onDownload,
                    onEffortChange = onEffortChange,
                    onCancelDownload = onCancelDownload,
                    onOpenImport = onOpenImport
                )
            }
            is SteamLoginState.Connecting, is SteamLoginState.NeedsGuard -> {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator()
                    Text(
                        text = stringResource(R.string.steam_connecting),
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onCancelLogin) {
                        Text(stringResource(R.string.steam_cancel))
                    }
                }
            }
            else -> {
                if (login is SteamLoginState.Failed) {
                    Text(
                        stringResource(R.string.steam_login_failed, login.message),
                        color = MaterialTheme.colorScheme.error
                    )
                }
                SteamLoginForm(onLogin)
            }
        }
    }

    (state.login as? SteamLoginState.NeedsGuard)?.let { SteamGuardDialog(it, onGuardCode, onGuardCancel) }
}

/** Effort selector, game download buttons, and live telemetry card. */
@Composable
fun SteamDownloadContent(
    state: SteamUiState,
    onDownload: (SteamGame) -> Unit,
    onEffortChange: (SteamDownloadEffort) -> Unit = {},
    onCancelDownload: () -> Unit = {},
    onOpenImport: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        EffortLevelSelector(
            selected = state.effort,
            onSelect = onEffortChange
        )

        val dl = state.download
        val downloading = dl is SteamDownloadState.Running || state.importStatus != null
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            GameDownloadButton(
                label = R.string.steam_download_celeste,
                hint = R.string.steam_download_hint,
                enabled = !downloading,
                modifier = Modifier.weight(1f)
            ) {
                onDownload(SteamGame.CELESTE)
            }
            GameDownloadButton(
                label = R.string.steam_download_terraria,
                hint = R.string.steam_download_terraria_hint,
                enabled = !downloading,
                modifier = Modifier.weight(1f)
            ) {
                onDownload(SteamGame.TERRARIA)
            }
        }

        when {
            state.completedDownload != null -> {
                Text(stringResource(R.string.steam_download_done))
                Button(onClick = onOpenImport, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.steam_open_import))
                }
            }
            state.importStatus != null -> {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator()
                    Text(state.importStatus)
                }
            }
            dl is SteamDownloadState.Running -> {
                DownloadTelemetryCard(
                    state = dl,
                    effort = state.effort,
                    onCancel = onCancelDownload
                )
            }
            dl is SteamDownloadState.Failed ->
                Text(stringResource(R.string.steam_download_failed, dl.message), color = MaterialTheme.colorScheme.error)
            else -> Unit
        }
    }
}

@Composable
private fun EffortLevelSelector(
    selected: SteamDownloadEffort,
    onSelect: (SteamDownloadEffort) -> Unit
) {
    val colors = AppTokens.colors
    val segmentColors = SegmentedButtonDefaults.colors(
        activeContainerColor = colors.accentContainer,
        activeContentColor = colors.accentOnContainer,
        activeBorderColor = colors.accentPrimary,
        inactiveContainerColor = Color.Transparent,
        inactiveContentColor = colors.textPrimary,
        inactiveBorderColor = colors.borderStrong
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.steam_effort_title),
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary
        )
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp)
        ) {
            SteamDownloadEffort.entries.forEachIndexed { index, effort ->
                SegmentedButton(
                    selected = effort == selected,
                    onClick = { onSelect(effort) },
                    shape = SegmentedButtonDefaults.itemShape(
                        index = index,
                        count = SteamDownloadEffort.entries.size
                    ),
                    colors = segmentColors,
                    icon = {},
                    label = {
                        Text(
                            text = stringResource(effortLabelRes(effort)),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }
        }
        Text(
            text = stringResource(effortDescRes(selected)),
            style = MaterialTheme.typography.bodySmall,
            color = if (selected == SteamDownloadEffort.MAX) colors.statusWarning else colors.textSecondary
        )
    }
}

@Composable
private fun DownloadTelemetryCard(
    state: SteamDownloadState.Running,
    effort: SteamDownloadEffort,
    onCancel: () -> Unit
) {
    val colors = AppTokens.colors
    val m = state.metrics
    val pct = (state.percent * 100f).toInt().coerceIn(0, 100)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = colors.bgSurface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, colors.borderSubtle)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (state.gameName.isNotBlank()) "${state.gameName} · $pct%"
                    else stringResource(R.string.steam_downloading, pct),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary
                )
                Text(
                    text = stringResource(effortLabelRes(effort)),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (effort == SteamDownloadEffort.MAX) colors.statusWarning else colors.accentPrimary
                )
            }

            LinearProgressIndicator(
                progress = { state.percent.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                MetricCell(
                    label = stringResource(R.string.steam_metric_speed),
                    value = formatSpeed(m.bytesPerSecond),
                    modifier = Modifier.weight(1f)
                )
                MetricCell(
                    label = stringResource(R.string.steam_metric_file_rate),
                    value = formatFilesPerSec(m.filesPerSecond),
                    modifier = Modifier.weight(1f)
                )
                MetricCell(
                    label = stringResource(R.string.steam_metric_downloaded),
                    value = "${formatBytesCompact(m.downloadedBytes)} / ${formatBytesCompact(m.totalBytes)}",
                    subValue = stringResource(R.string.steam_metric_files_progress, m.completedFiles, m.totalFiles),
                    modifier = Modifier.weight(1.3f)
                )
                MetricCell(
                    label = stringResource(R.string.steam_metric_eta),
                    value = formatEta(m.etaSeconds),
                    modifier = Modifier.weight(0.8f)
                )
            }

            val detailParts = buildList {
                if (state.status.isNotEmpty()) add(state.status)
                if (m.activeRequests > 0 || m.activeHosts > 0) {
                    add("${m.activeRequests} req · ${m.activeHosts} hosts")
                }
            }
            if (detailParts.isNotEmpty()) {
                Text(
                    text = detailParts.joinToString("  •  "),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.steam_download_cancel))
            }
        }
    }
}

@Composable
private fun MetricCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    subValue: String? = null
) {
    val colors = AppTokens.colors
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = colors.textMuted, maxLines = 1)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subValue != null) {
            Text(subValue, style = MaterialTheme.typography.labelSmall, color = colors.textSecondary, maxLines = 1)
        }
    }
}

/**
 * Sync manual de saves + diálogo de conflito. Vive na aba Conexões em
 * Configurações (o sync automático continua rodando no lançamento).
 */
@Composable
fun SteamCloudSyncContent(
    state: SteamUiState,
    onSync: (SteamGame) -> Unit,
    onResolveConflict: (SteamCloudDirection) -> Unit,
    onDismissConflict: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.steam_cloud_title), style = MaterialTheme.typography.titleMedium)
        SteamGame.entries.forEach { game ->
            val busy = state.cloudBusy && state.cloudGame == game
            OutlinedButton(
                onClick = { onSync(game) },
                enabled = !state.cloudBusy,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    if (busy) stringResource(R.string.steam_cloud_syncing)
                    else stringResource(R.string.steam_cloud_sync_game, game.displayName)
                )
            }
        }
    }

    state.cloudConflictLocalNewer?.let { localNewer ->
        AlertDialog(
            onDismissRequest = onDismissConflict,
            title = { Text(stringResource(R.string.steam_cloud_conflict_title)) },
            text = {
                val newer = stringResource(if (localNewer) R.string.steam_cloud_local else R.string.steam_cloud_remote)
                Text(stringResource(R.string.steam_cloud_conflict_body, newer))
            },
            confirmButton = {
                TextButton(onClick = { onResolveConflict(SteamCloudDirection.PREFER_LOCAL) }) {
                    Text(stringResource(R.string.steam_cloud_use_local))
                }
            },
            dismissButton = {
                TextButton(onClick = { onResolveConflict(SteamCloudDirection.PREFER_REMOTE) }) {
                    Text(stringResource(R.string.steam_cloud_use_remote))
                }
            }
        )
    }
}

@Composable
private fun GameDownloadButton(
    @StringRes label: Int,
    @StringRes hint: Int,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(stringResource(hint), style = MaterialTheme.typography.bodySmall, color = AppTokens.colors.textSecondary)
    }
}

@StringRes
private fun effortLabelRes(effort: SteamDownloadEffort): Int = when (effort) {
    SteamDownloadEffort.SLOW -> R.string.steam_effort_slow
    SteamDownloadEffort.NORMAL -> R.string.steam_effort_normal
    SteamDownloadEffort.FAST -> R.string.steam_effort_fast
    SteamDownloadEffort.MAX -> R.string.steam_effort_max
}

@StringRes
private fun effortDescRes(effort: SteamDownloadEffort): Int = when (effort) {
    SteamDownloadEffort.SLOW -> R.string.steam_effort_slow_desc
    SteamDownloadEffort.NORMAL -> R.string.steam_effort_normal_desc
    SteamDownloadEffort.FAST -> R.string.steam_effort_fast_desc
    SteamDownloadEffort.MAX -> R.string.steam_effort_max_desc
}

private fun formatSpeed(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return "0 KB/s"
    val mb = bytesPerSec / (1024.0 * 1024.0)
    return if (mb >= 1.0) String.format(Locale.US, "%.1f MB/s", mb)
    else String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1024.0)
}

private fun formatFilesPerSec(filesPerSec: Float): String =
    if (filesPerSec <= 0f) "0/s"
    else if (filesPerSec >= 10f) String.format(Locale.US, "%.0f/s", filesPerSec)
    else String.format(Locale.US, "%.1f/s", filesPerSec)

private fun formatBytesCompact(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val gb = bytes / (1024.0 * 1024.0 * 1024.0)
    return if (gb >= 1.0) String.format(Locale.US, "%.2f GB", gb)
    else String.format(Locale.US, "%.0f MB", bytes / (1024.0 * 1024.0))
}

private fun formatEta(seconds: Long?): String {
    if (seconds == null || seconds < 0L) return "--"
    return when {
        seconds >= 3600L -> String.format(Locale.US, "%dh %02dm", seconds / 3600L, (seconds % 3600L) / 60L)
        seconds >= 60L -> String.format(Locale.US, "%dm %02ds", seconds / 60L, seconds % 60L)
        else -> "${seconds}s"
    }
}
