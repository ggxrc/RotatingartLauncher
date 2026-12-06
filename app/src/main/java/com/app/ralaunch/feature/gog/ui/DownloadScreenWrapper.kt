package com.app.ralaunch.feature.gog.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.ralaunch.R
import com.app.ralaunch.feature.gog.ui.components.GogDownloadDialog
import com.app.ralaunch.feature.gog.vm.GogUiEffect
import com.app.ralaunch.feature.gog.vm.GogViewModel
import com.app.ralaunch.feature.installer.EverestBuild
import org.koin.compose.viewmodel.koinViewModel

/**
 * Downloads da GOG: sem conta conectada mostra o aviso com atalho para
 * Configurações → Conexões. O login (WebView) não acontece mais nesta tela.
 */
@Composable
fun DownloadScreenWrapper(
    onBack: () -> Unit,
    onNavigateToImport: (gamePath: String?, modLoaderPath: String?, gameName: String?, everestBuild: EverestBuild?) -> Unit = { _, _, _, _ -> },
    onOpenConnections: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val viewModel: GogViewModel = koinViewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var loginChecked by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.loadIfLoggedIn()
        loginChecked = true
    }

    LaunchedEffect(viewModel, context) {
        viewModel.effect.collect { effect ->
            when (effect) {
                is GogUiEffect.ShowToast -> {
                    Toast.makeText(context, effect.message, Toast.LENGTH_SHORT).show()
                }
                is GogUiEffect.OpenUrl -> {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(effect.url)))
                }
                is GogUiEffect.NavigateToImport -> {
                    onNavigateToImport(effect.gamePath, effect.modLoaderPath, effect.gameName, effect.everestBuild)
                }
            }
        }
    }

    if (loginChecked && !uiState.gogUiState.isLoggedIn) {
        Column(
            modifier = modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(stringResource(R.string.connections_not_connected))
            Button(onClick = onOpenConnections, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.connections_open))
            }
        }
        return
    }
    if (!loginChecked) return

    GogScreen(
        uiState = uiState.gogUiState,
        onWebLogin = viewModel::onWebLogin,
        onLogout = viewModel::onLogout,
        onVisitGog = viewModel::onVisitGog,
        onSearchQueryChange = viewModel::onSearchQueryChange,
        onGameClick = viewModel::onGameClick,
        onLoginError = viewModel::showError,
        onDismissError = viewModel::dismissError,
        modifier = modifier
    )

    val currentGame = uiState.currentGame
    if (uiState.showDownloadDialog && currentGame != null) {
        GogDownloadDialog(
            gameName = currentGame.title,
            gameFiles = uiState.gameFiles,
            modLoaderRule = uiState.currentModLoaderRule,
            selectedGameFile = uiState.selectedGameFile,
            selectedModLoaderVersion = uiState.selectedModLoaderVersion,
            downloadStatus = uiState.downloadStatus,
            onSelectGameVersion = viewModel::onSelectGameVersion,
            onSelectModLoaderVersion = viewModel::onSelectModLoaderVersion,
            onStartDownload = viewModel::onStartDownload,
            onInstall = viewModel::onInstall,
            onDismiss = viewModel::dismissDownloadDialog
        )
    }
}
