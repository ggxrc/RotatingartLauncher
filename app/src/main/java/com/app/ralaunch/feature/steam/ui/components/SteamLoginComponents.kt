package com.app.ralaunch.feature.steam.ui.components

import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import com.app.ralaunch.core.ui.component.appPrimaryButtonColors
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.app.ralaunch.R
import com.app.ralaunch.core.theme.AppTokens
import com.app.ralaunch.feature.steam.model.SteamGuardType
import com.app.ralaunch.feature.steam.model.SteamLoginState

/**
 * Formulário de login da Steam (usuário/senha), reutilizado em Downloads
 * (antes) e agora na aba Conexões em Configurações. A senha nunca é salva
 * em rememberSaveable: o estado salvo vai para o Bundle do sistema.
 */
@Composable
fun SteamLoginForm(onLogin: (String, String) -> Unit) {
    var user by rememberSaveable { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = user, onValueChange = { user = it }, singleLine = true,
            label = { Text(stringResource(R.string.steam_username)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = pass, onValueChange = { pass = it }, singleLine = true,
            label = { Text(stringResource(R.string.steam_password)) },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = { onLogin(user, pass); pass = "" },
            enabled = user.isNotBlank() && pass.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            colors = appPrimaryButtonColors()
        ) {
            Text(stringResource(R.string.steam_login))
        }
    }
}

/** Diálogo do Steam Guard (código ou aprovação no app). */
@Composable
fun SteamGuardDialog(
    state: SteamLoginState.NeedsGuard,
    onSubmit: (String) -> Unit,
    onCancel: () -> Unit
) {
    var code by remember { mutableStateOf("") }
    val c = state.challenge
    val approval = c.type == SteamGuardType.DEVICE_CONFIRMATION
    // Na aprovação pelo app o código é só a segunda opção; um código errado já reabre o campo.
    var codeRequested by remember { mutableStateOf(false) }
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
