package com.app.ralaunch.feature.steam.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.app.ralaunch.core.theme.AppTokens
import com.app.ralaunch.R
import com.app.ralaunch.feature.steam.model.SteamCloudDirection
import com.app.ralaunch.feature.steam.model.SteamDownloadState
import com.app.ralaunch.feature.steam.model.SteamGame
import com.app.ralaunch.feature.steam.model.SteamLoginState
import com.app.ralaunch.feature.steam.ui.components.SteamGuardDialog
import com.app.ralaunch.feature.steam.ui.components.SteamLoginForm
import com.app.ralaunch.feature.steam.vm.SteamUiState

/**
 * Tela de Downloads da Steam: só os jogos para baixar. O login vive na aba
 * Conexões em Configurações; esta tela só aparece com a conta conectada
 * (o gate fica em [SteamScreenWrapper]).
 */
@Composable
fun SteamScreen(
    state: SteamUiState,
    onLogin: (String, String) -> Unit,
    onGuardCode: (String) -> Unit,
    onGuardCancel: () -> Unit,
    onCancelLogin: () -> Unit = {},
    onDownload: (SteamGame) -> Unit,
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
                SteamDownloadContent(state, onDownload, onCancelDownload, onOpenImport)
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

/** Botões de download dos jogos + progresso. Reutilizado em Downloads. */
@Composable
fun SteamDownloadContent(
    state: SteamUiState,
    onDownload: (SteamGame) -> Unit,
    onCancelDownload: () -> Unit = {},
    onOpenImport: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val dl = state.download
        val downloading = dl is SteamDownloadState.Running
        GameDownloadButton(R.string.steam_download_celeste, R.string.steam_download_hint, !downloading) {
            onDownload(SteamGame.CELESTE)
        }
        GameDownloadButton(R.string.steam_download_terraria, R.string.steam_download_terraria_hint, !downloading) {
            onDownload(SteamGame.TERRARIA)
        }
        // Todo estado terminal é visível: Done mostra "concluído" + botão
        // para abrir a importação (a navegação não depende só do efeito
        // one-shot); o passo do Everest mostra status em vez de sumir.
        when {
            state.completedDownload != null -> {
                Text(stringResource(R.string.steam_download_done))
                Button(onClick = onOpenImport, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.steam_open_import))
                }
            }
            state.importStatus != null -> {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator()
                    Text(state.importStatus)
                }
            }
            dl is SteamDownloadState.Running -> {
                LinearProgressIndicator(progress = { dl.percent }, modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.steam_downloading, (dl.percent * 100).toInt()))
                if (dl.status.isNotEmpty()) {
                    Text(dl.status, style = MaterialTheme.typography.bodySmall, color = AppTokens.colors.textSecondary)
                }
                OutlinedButton(onClick = onCancelDownload, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.steam_download_cancel))
                }
            }
            dl is SteamDownloadState.Failed ->
                Text(stringResource(R.string.steam_download_failed, dl.message), color = MaterialTheme.colorScheme.error)
            else -> Unit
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
    onClick: () -> Unit
) {
    Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(label))
    }
    Text(stringResource(hint), style = MaterialTheme.typography.bodySmall, color = AppTokens.colors.textSecondary)
}
