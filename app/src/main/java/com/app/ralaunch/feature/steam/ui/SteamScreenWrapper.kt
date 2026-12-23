package com.app.ralaunch.feature.steam.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.ralaunch.R
import com.app.ralaunch.feature.installer.EverestBuild
import com.app.ralaunch.feature.steam.model.SteamLoginState
import com.app.ralaunch.feature.steam.vm.SteamUiEffect
import com.app.ralaunch.feature.steam.vm.SteamViewModel
import org.koin.compose.viewmodel.koinViewModel

/**
 * Downloads da Steam: sem conta conectada mostra o aviso com atalho para
 * Configurações → Conexões. O login não acontece mais nesta tela.
 */
@Composable
fun SteamScreenWrapper(
    onNavigateToImport: (gamePath: String?, modLoaderPath: String?, gameName: String?, everestBuild: EverestBuild?) -> Unit,
    onOpenConnections: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val viewModel: SteamViewModel = koinViewModel()
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { viewModel.resumeIfSaved() }

    LaunchedEffect(viewModel, context) {
        viewModel.effect.collect { effect ->
            when (effect) {
                is SteamUiEffect.ShowToast -> Toast.makeText(context, effect.message, Toast.LENGTH_SHORT).show()
                is SteamUiEffect.NavigateToImport ->
                    onNavigateToImport(effect.gamePath, effect.modLoaderPath, effect.gameName, effect.everestBuild)
            }
        }
    }

    if (state.login is SteamLoginState.LoggedOut && !viewModel.hasSavedSession()) {
        Column(
            modifier = modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(stringResource(R.string.steam_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.connections_not_connected))
            Button(onClick = onOpenConnections, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.connections_open))
            }
        }
        return
    }

    SteamScreen(
        state = state,
        onLogin = viewModel::login,
        onGuardCode = viewModel::submitGuardCode,
        onGuardCancel = viewModel::cancelGuard,
        onCancelLogin = viewModel::cancelLogin,
        onDownload = viewModel::download,
        onEffortChange = viewModel::setDownloadEffort,
        onCancelDownload = viewModel::cancelDownload,
        onOpenImport = viewModel::openCompletedDownload,
        modifier = modifier
    )
}
