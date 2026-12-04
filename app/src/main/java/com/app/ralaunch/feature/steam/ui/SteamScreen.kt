package com.app.ralaunch.feature.steam.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.DialogProperties
import com.app.ralaunch.core.theme.AppTokens
import com.app.ralaunch.R
import com.app.ralaunch.feature.steam.model.SteamCloudDirection
import com.app.ralaunch.feature.steam.model.SteamDownloadState
import com.app.ralaunch.feature.steam.model.SteamGame
import com.app.ralaunch.feature.steam.model.SteamGuardType
import com.app.ralaunch.feature.steam.model.SteamLoginState
import com.app.ralaunch.feature.steam.vm.SteamUiState

@Composable
fun SteamScreen(
    state: SteamUiState,
    onLogin: (String, String) -> Unit,
    onLogout: () -> Unit,
    onGuardCode: (String) -> Unit,
    onGuardCancel: () -> Unit,
    onDownload: (SteamGame) -> Unit,
    onSync: (SteamGame) -> Unit,
    onResolveConflict: (SteamCloudDirection) -> Unit,
    onDismissConflict: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(stringResource(R.string.steam_title), style = MaterialTheme.typography.headlineSmall)

        when (val login = state.login) {
            is SteamLoginState.LoggedIn -> LoggedInContent(login, state, onLogout, onDownload, onSync)
            is SteamLoginState.Connecting, is SteamLoginState.NeedsGuard -> {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.steam_connecting))
                }
            }
            else -> {
                if (login is SteamLoginState.Failed) {
                    Text(
                        stringResource(R.string.steam_login_failed, login.message),
                        color = MaterialTheme.colorScheme.error
                    )
                }
                LoginForm(onLogin)
            }
        }
    }

    (state.login as? SteamLoginState.NeedsGuard)?.let { GuardDialog(it, onGuardCode, onGuardCancel) }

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
private fun LoginForm(onLogin: (String, String) -> Unit) {
    var user by rememberSaveable { mutableStateOf("") }
    // A senha não é salva em rememberSaveable: o estado salvo vai para o Bundle do sistema.
    var pass by androidx.compose.runtime.remember { mutableStateOf("") }
    OutlinedTextField(
        value = user, onValueChange = { user = it }, singleLine = true,
        label = { Text(stringResource(R.string.steam_username)) },
        modifier = Modifier.fillMaxWidth()
    )
    OutlinedTextField(
        value = pass, onValueChange = { pass = it }, singleLine = true,
        label = { Text(stringResource(R.string.steam_password)) },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth()
    )
    Button(onClick = { onLogin(user, pass); pass = "" }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.steam_login))
    }
}

@Composable
private fun LoggedInContent(
    login: SteamLoginState.LoggedIn,
    state: SteamUiState,
    onLogout: () -> Unit,
    onDownload: (SteamGame) -> Unit,
    onSync: (SteamGame) -> Unit
) {
    Text(stringResource(R.string.steam_signed_in_as, login.accountName))

    val dl = state.download
    val downloading = dl is SteamDownloadState.Running
    GameDownloadButton(R.string.steam_download_celeste, R.string.steam_download_hint, !downloading) {
        onDownload(SteamGame.CELESTE)
    }
    GameDownloadButton(R.string.steam_download_terraria, R.string.steam_download_terraria_hint, !downloading) {
        onDownload(SteamGame.TERRARIA)
    }
    when (dl) {
        is SteamDownloadState.Running -> {
            LinearProgressIndicator(progress = { dl.percent }, modifier = Modifier.fillMaxWidth())
            Text(stringResource(R.string.steam_downloading, (dl.percent * 100).toInt()))
        }
        is SteamDownloadState.Failed ->
            Text(stringResource(R.string.steam_download_failed, dl.message), color = MaterialTheme.colorScheme.error)
        else -> Unit
    }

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

    TextButton(onClick = onLogout) { Text(stringResource(R.string.steam_logout)) }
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


@Composable
private fun GuardDialog(
    state: SteamLoginState.NeedsGuard,
    onSubmit: (String) -> Unit,
    onCancel: () -> Unit
) {
    var code by androidx.compose.runtime.remember { mutableStateOf("") }
    val c = state.challenge
    val approval = c.type == SteamGuardType.DEVICE_CONFIRMATION
    // Na aprovação pelo app o código é só a segunda opção; um código errado já reabre o campo.
    var codeRequested by androidx.compose.runtime.remember { mutableStateOf(false) }
    val useCode = !approval || codeRequested || c.previousCodeWrong
    AlertDialog(
        // Só "Cancelar" (ou voltar) encerra o login: um toque fora fechava o modal sem querer.
        onDismissRequest = onCancel,
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text("Steam Guard") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (approval) {
                    Text(stringResource(R.string.steam_guard_approve))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                if (useCode) {
                    Text(
                        when (c.type) {
                            SteamGuardType.EMAIL_CODE -> stringResource(R.string.steam_guard_email, c.emailHint ?: "")
                            else -> stringResource(R.string.steam_guard_device)
                        },
                        color = if (approval) AppTokens.colors.textSecondary else Color.Unspecified
                    )
                    if (c.previousCodeWrong) {
                        Text(stringResource(R.string.steam_guard_wrong), color = MaterialTheme.colorScheme.error)
                    }
                    OutlinedTextField(
                        value = code, onValueChange = { code = it.uppercase() }, singleLine = true,
                        label = { Text(stringResource(R.string.steam_guard_code)) }
                    )
                } else {
                    TextButton(onClick = { codeRequested = true }) {
                        Text(stringResource(R.string.steam_guard_use_code))
                    }
                }
            }
        },
        confirmButton = {
            if (useCode) {
                TextButton(onClick = { onSubmit(code) }, enabled = code.isNotBlank()) {
                    Text(stringResource(R.string.steam_confirm))
                }
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.steam_cancel)) } }
    )
}
