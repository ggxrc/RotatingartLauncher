package com.app.ralaunch.feature.steam.ui

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.ralaunch.feature.steam.vm.SteamUiEffect
import com.app.ralaunch.feature.steam.vm.SteamViewModel
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun SteamScreenWrapper(
    onNavigateToImport: (gamePath: String?, modLoaderPath: String?, gameName: String?) -> Unit,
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
                    onNavigateToImport(effect.gamePath, effect.modLoaderPath, effect.gameName)
            }
        }
    }

    SteamScreen(
        state = state,
        onLogin = viewModel::login,
        onLogout = viewModel::logout,
        onGuardCode = viewModel::submitGuardCode,
        onGuardCancel = viewModel::cancelGuard,
        onDownload = viewModel::download,
        onSync = { game -> viewModel.syncCloud(game) },
        onResolveConflict = viewModel::resolveConflict,
        onDismissConflict = viewModel::dismissConflict,
        modifier = modifier
    )
}
