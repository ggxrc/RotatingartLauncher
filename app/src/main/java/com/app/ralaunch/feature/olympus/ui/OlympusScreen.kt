package com.app.ralaunch.feature.olympus.ui

import com.app.ralaunch.core.ui.component.AdaptiveSplit
import androidx.compose.material3.Tab
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.BoxWithConstraints
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.core.text.HtmlCompat
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.draw.alpha
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.app.ralaunch.R
import com.app.ralaunch.feature.olympus.model.EverestVersion
import com.app.ralaunch.feature.olympus.model.GameBananaFile
import com.app.ralaunch.feature.olympus.model.GameBananaMod
import com.app.ralaunch.feature.olympus.model.GameBananaSort
import com.app.ralaunch.feature.olympus.model.InstalledMod
import com.app.ralaunch.feature.olympus.model.ModPreset
import com.app.ralaunch.feature.olympus.model.OlympusTaskProgress
import com.app.ralaunch.feature.olympus.service.ModDependencyGraph
import com.app.ralaunch.feature.olympus.service.ModPresetPlanner
import com.app.ralaunch.feature.olympus.vm.CascadeKind
import com.app.ralaunch.feature.olympus.vm.OlympusEffect
import com.app.ralaunch.feature.olympus.vm.OlympusTab
import com.app.ralaunch.feature.olympus.vm.OlympusUiState
import com.app.ralaunch.feature.olympus.vm.OlympusViewModel
import org.koin.compose.viewmodel.koinViewModel
import java.io.File
import java.text.DateFormat
import java.util.Date

/**
 * Olympus for Celeste: the Everest mod manager shown before the game starts.
 * Home (status + Play), installed mods, GameBanana mod browser and Everest versions.
 */
@Composable
fun OlympusScreen(
    storageId: String,
    onBack: () -> Unit,
    onPlay: (String) -> Unit,
    onToast: (String) -> Unit,
    onOpenUrl: (String) -> Unit
) {
    val viewModel: OlympusViewModel = koinViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(storageId) { viewModel.bind(storageId) }
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is OlympusEffect.Toast -> onToast(effect.message)
                is OlympusEffect.Play -> onPlay(effect.storageId)
                is OlympusEffect.OpenUrl -> onOpenUrl(effect.url)
            }
        }
    }
    // Everest can change mods and its own build while the game runs: re-read when we come back.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        var first = true
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (!first) viewModel.refreshInstalled()
                first = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
    ) {
        Column(Modifier.fillMaxSize()) {
            OlympusHeader(state = state, onBack = onBack, onPlay = viewModel::play)
            HorizontalDivider()
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val compact = maxWidth < 600.dp
                Column(Modifier.fillMaxSize()) {
                    if (compact) OlympusTabs(selected = state.tab, state = state, onSelect = viewModel::selectTab, compact = true)
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        if (!compact) OlympusTabs(selected = state.tab, state = state, onSelect = viewModel::selectTab)
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        ) {
                            when (state.tab) {
                                OlympusTab.HOME -> HomeTab(state, viewModel)
                                OlympusTab.MODS -> InstalledModsTab(state, viewModel)
                                OlympusTab.BROWSE -> BrowseTab(state, viewModel)
                                OlympusTab.EVEREST -> EverestTab(state, viewModel)
                            }
                        }
                    }
                }
            }
        }
    }

    state.selectedMod?.let { mod ->
        ModDetailsDialog(
            mod = mod,
            state = state,
            onDismiss = { viewModel.showModDetails(null) },
            onInstall = { file -> viewModel.installFile(mod, file) },
            onOpenPage = { viewModel.openUrl(mod.pageUrl) }
        )
    }
    state.task?.let { TaskDialog(it, onCancel = viewModel::cancelTask) }
}

// ==================== Header / navigation ====================

@Composable
private fun OlympusHeader(state: OlympusUiState, onBack: () -> Unit, onPlay: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
        }
        state.iconPath?.let {
            AsyncImage(
                model = File(it),
                contentDescription = null,
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(8.dp)),
                contentScale = ContentScale.Crop
            )
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.olympus_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = state.gameName + " · " + everestLabel(state.installedEverest),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Button(onClick = onPlay, enabled = state.task == null && state.gameDir != null) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.olympus_play))
        }
    }
}

@Composable
private fun everestLabel(version: Int?): String =
    if (version != null) stringResource(R.string.olympus_everest_version, version)
    else stringResource(R.string.olympus_everest_unknown)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OlympusTabs(selected: OlympusTab, state: OlympusUiState, onSelect: (OlympusTab) -> Unit, compact: Boolean = false) {
    val items = listOf(
            Triple(OlympusTab.HOME, Icons.Filled.Home, R.string.olympus_tab_home),
            Triple(OlympusTab.MODS, Icons.Filled.Extension, R.string.olympus_tab_mods),
            Triple(OlympusTab.BROWSE, Icons.Filled.CloudDownload, R.string.olympus_tab_browse),
            Triple(OlympusTab.EVEREST, Icons.Filled.Terrain, R.string.olympus_tab_everest)
        )
    if (compact) {
        ScrollableTabRow(selectedTabIndex = items.indexOfFirst { it.first == selected }.coerceAtLeast(0), edgePadding = 0.dp) {
            items.forEach { (tab, icon, label) ->
                Tab(
                    selected = selected == tab,
                    onClick = { onSelect(tab) },
                    text = { Text(stringResource(label)) },
                    icon = {
                        Box {
                            Icon(icon, contentDescription = null)
                            if ((tab == OlympusTab.MODS && state.updatableMods.isNotEmpty()) ||
                                (tab == OlympusTab.EVEREST && state.everestUpdateAvailable)) {
                                Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.error).align(Alignment.TopEnd))
                            }
                        }
                    }
                )
            }
        }
        return
    }
    NavigationRail(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.6f),
        modifier = Modifier.fillMaxHeight()
    ) {
        items.forEach { (tab, icon, label) ->
            NavigationRailItem(
                selected = selected == tab,
                onClick = { onSelect(tab) },
                icon = {
                    val badge = when (tab) {
                        OlympusTab.MODS -> state.updatableMods.isNotEmpty()
                        OlympusTab.EVEREST -> state.everestUpdateAvailable
                        else -> false
                    }
                    Box {
                        Icon(icon, contentDescription = null)
                        if (badge) {
                            Box(
                                Modifier
                                    .size(8.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(MaterialTheme.colorScheme.error)
                                    .align(Alignment.TopEnd)
                            )
                        }
                    }
                },
                label = { Text(stringResource(label), maxLines = 1) }
            )
        }
    }
}

// ==================== Home ====================

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeTab(state: OlympusUiState, viewModel: OlympusViewModel) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 440.dp
            FlowRow(
                maxItemsInEachRow = if (compact) 1 else 2,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                StatCard(
                    modifier = if (compact) Modifier.fillMaxWidth() else Modifier.weight(1f),
                    icon = Icons.Filled.Terrain,
                    title = stringResource(R.string.olympus_home_everest),
                    value = everestLabel(state.installedEverest),
                    detail = when {
                        state.everestUpdateAvailable -> stringResource(
                            R.string.olympus_home_everest_update, state.latestStable?.version ?: 0
                        )
                        state.latestStable != null && state.installedEverest != null ->
                            stringResource(R.string.olympus_home_everest_latest)
                        else -> ""
                    },
                    action = if (state.everestUpdateAvailable) {
                        { FilledTonalButton(onClick = { state.latestStable?.let(viewModel::installEverest) }) {
                            Text(stringResource(R.string.olympus_update_everest))
                        } }
                    } else null
                )
                val enabled = state.installedMods.count { it.enabled }
                StatCard(
                    modifier = if (compact) Modifier.fillMaxWidth() else Modifier.weight(1f),
                    icon = Icons.Filled.Extension,
                    title = stringResource(R.string.olympus_home_mods),
                    value = stringResource(R.string.olympus_home_mods_count, enabled, state.installedMods.size),
                    detail = if (state.updatableMods.isNotEmpty())
                        stringResource(R.string.olympus_mods_updates_found, state.updatableMods.size) else "",
                    action = {
                        FilledTonalButton(onClick = { viewModel.selectTab(OlympusTab.MODS) }) {
                            Text(stringResource(R.string.olympus_manage_mods))
                        }
                    }
                )
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.olympus_home_actions), style = MaterialTheme.typography.titleSmall)
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(onClick = { viewModel.selectTab(OlympusTab.BROWSE) }) {
                        Icon(Icons.Filled.CloudDownload, null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.olympus_tab_browse))
                    }
                    OutlinedButton(onClick = { viewModel.selectTab(OlympusTab.MODS); viewModel.checkModUpdates() }) {
                        Icon(Icons.Filled.SystemUpdateAlt, null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.olympus_check_updates))
                    }
                    OutlinedButton(onClick = { viewModel.selectTab(OlympusTab.EVEREST) }) {
                        Icon(Icons.Filled.Terrain, null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.olympus_change_everest))
                    }
                }
                Text(
                    stringResource(R.string.olympus_home_hint, state.modsDir ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun StatCard(
    modifier: Modifier,
    icon: ImageVector,
    title: String,
    value: String,
    detail: String,
    action: (@Composable () -> Unit)?
) {
    Card(modifier) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleSmall)
            }
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            if (detail.isNotEmpty()) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            action?.let {
                Spacer(Modifier.height(4.dp))
                it()
            }
        }
    }
}

// ==================== Installed mods ====================

@Composable
private fun InstalledModsTab(state: OlympusUiState, viewModel: OlympusViewModel) {
    val graph = remember(state.installedMods) { ModDependencyGraph(state.installedMods) }
    Column(Modifier.fillMaxSize()) {
        PresetsBar(state, viewModel)
        HorizontalDivider()
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(onClick = viewModel::refreshInstalled) {
                Icon(Icons.Filled.Refresh, null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.olympus_refresh))
            }
            OutlinedButton(onClick = { viewModel.checkModUpdates() }, enabled = !state.isCheckingUpdates) {
                if (state.isCheckingUpdates) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Icon(Icons.Filled.SystemUpdateAlt, null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.olympus_check_updates))
            }
            if (state.updatableMods.isNotEmpty()) {
                Button(onClick = { viewModel.updateMods(state.updatableMods) }) {
                    Text(stringResource(R.string.olympus_update_all, state.updatableMods.size))
                }
            }
            TextButton(onClick = { viewModel.setAllModsEnabled(true) }) {
                Text(stringResource(R.string.olympus_enable_all))
            }
            TextButton(onClick = { viewModel.setAllModsEnabled(false) }) {
                Text(stringResource(R.string.olympus_disable_all))
            }
        }
        HorizontalDivider()
        when {
            state.isLoadingMods && state.installedMods.isEmpty() -> CenterLoading()
            state.installedMods.isEmpty() -> EmptyMessage(stringResource(R.string.olympus_no_mods)) {
                Button(onClick = { viewModel.selectTab(OlympusTab.BROWSE) }) {
                    Text(stringResource(R.string.olympus_tab_browse))
                }
            }
            else -> LazyColumn(
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(state.installedMods, key = { it.fileName }) { mod ->
                    InstalledModRow(
                        mod = mod,
                        dependencyNames = graph.dependencyNames(mod).sorted(),
                        onToggle = { viewModel.setModEnabled(mod, it) },
                        onUpdate = { viewModel.updateMods(listOf(mod)) },
                        onDelete = { viewModel.requestDeleteMod(mod) }
                    )
                }
            }
        }
    }
    state.pendingCascade?.let { pending ->
        val mod = pending.mod
        val affectedNames = pending.affected.joinToString("\n") { "• ${it.displayName}" }
        AlertDialog(
            onDismissRequest = viewModel::cancelCascade,
            title = {
                Text(
                    stringResource(
                        when (pending.kind) {
                            CascadeKind.ENABLE -> R.string.olympus_cascade_enable_title
                            CascadeKind.DISABLE -> R.string.olympus_cascade_disable_title
                            CascadeKind.DELETE -> R.string.olympus_delete_title
                        }
                    )
                )
            },
            text = {
                Text(
                    when (pending.kind) {
                        CascadeKind.ENABLE -> stringResource(
                            R.string.olympus_cascade_enable_message, mod.displayName
                        ) + "\n\n" + affectedNames
                        CascadeKind.DISABLE -> stringResource(
                            R.string.olympus_cascade_disable_message, mod.displayName
                        ) + "\n\n" + affectedNames
                        CascadeKind.DELETE -> if (pending.affected.isEmpty()) {
                            stringResource(R.string.olympus_delete_message, mod.displayName, mod.fileName)
                        } else {
                            stringResource(
                                R.string.olympus_cascade_delete_message, mod.displayName, mod.fileName
                            ) + "\n\n" + affectedNames
                        }
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmCascade) {
                    Text(
                        stringResource(
                            when (pending.kind) {
                                CascadeKind.ENABLE -> R.string.olympus_cascade_enable
                                CascadeKind.DISABLE -> R.string.olympus_cascade_disable
                                CascadeKind.DELETE -> R.string.olympus_delete
                            }
                        ),
                        color = if (pending.kind == CascadeKind.DELETE) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelCascade) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
    state.pendingPresetApply?.let { pending ->
        val plan = pending.plan
        AlertDialog(
            onDismissRequest = viewModel::cancelPresetApply,
            title = {
                Text(stringResource(R.string.olympus_preset_apply_title, pending.preset.name))
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(
                            R.string.olympus_preset_apply_message,
                            plan.enableCount,
                            plan.disableCount
                        )
                    )
                    if (plan.addedDependencies.isNotEmpty()) {
                        Text(
                            stringResource(
                                R.string.olympus_preset_apply_added_deps,
                                plan.addedDependencies.joinToString { it.displayName }
                            )
                        )
                    }
                    if (plan.missing.isNotEmpty()) {
                        Text(
                            stringResource(
                                R.string.olympus_preset_apply_missing,
                                plan.missing.joinToString {
                                    it.moduleNames.firstOrNull() ?: it.fileName
                                }
                            )
                        )
                    }
                    if (plan.missingDependencyNames.isNotEmpty()) {
                        Text(
                            stringResource(
                                R.string.olympus_preset_apply_missing_deps,
                                plan.missingDependencyNames.joinToString()
                            )
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmPresetApply) {
                    Text(stringResource(R.string.olympus_preset_apply_action))
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelPresetApply) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

/**
 * Quick modpack switching: one chip per saved preset (tap applies with
 * confirmation, long-press opens rename/update/delete), a built-in
 * "No mods" chip, and saving the current set as a new preset.
 */
@Composable
private fun PresetsBar(state: OlympusUiState, viewModel: OlympusViewModel) {
    var showCreate by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<ModPreset?>(null) }
    var deleteTarget by remember { mutableStateOf<ModPreset?>(null) }
    var menuTarget by remember { mutableStateOf<ModPreset?>(null) }
    val activePresetIds = remember(state.presets, state.installedMods) {
        state.presets
            .filter { ModPresetPlanner.isActive(it, state.installedMods) }
            .map { it.id }
            .toSet()
    }

    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PresetChip(
            label = stringResource(R.string.olympus_preset_none),
            active = state.installedMods.none { it.enabled },
            onClick = viewModel::requestApplyNoMods
        )
        state.presets.forEach { preset ->
            Box {
                PresetChip(
                    label = preset.name,
                    active = preset.id in activePresetIds,
                    onClick = { viewModel.requestApplyPreset(preset) },
                    onLongClick = { menuTarget = preset }
                )
                DropdownMenu(
                    expanded = menuTarget == preset,
                    onDismissRequest = { menuTarget = null }
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.olympus_preset_rename)) },
                        onClick = {
                            menuTarget = null
                            renameTarget = preset
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.olympus_preset_update_current)) },
                        onClick = {
                            menuTarget = null
                            viewModel.overwritePreset(preset)
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                stringResource(R.string.olympus_preset_delete),
                                color = MaterialTheme.colorScheme.error
                            )
                        },
                        onClick = {
                            menuTarget = null
                            deleteTarget = preset
                        }
                    )
                }
            }
        }
        AssistChip(
            onClick = { showCreate = true },
            label = { Text(stringResource(R.string.olympus_preset_save)) },
            leadingIcon = { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)) }
        )
    }

    if (showCreate) {
        PresetNameDialog(
            title = stringResource(R.string.olympus_preset_create_title),
            initial = "",
            onDismiss = { showCreate = false },
            onConfirm = { name ->
                showCreate = false
                viewModel.createPreset(name)
            }
        )
    }
    renameTarget?.let { preset ->
        PresetNameDialog(
            title = stringResource(R.string.olympus_preset_rename_title),
            initial = preset.name,
            onDismiss = { renameTarget = null },
            onConfirm = { name ->
                renameTarget = null
                viewModel.renamePreset(preset, name)
            }
        )
    }
    deleteTarget?.let { preset ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.olympus_preset_delete_title)) },
            text = {
                Text(stringResource(R.string.olympus_preset_delete_message, preset.name))
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    viewModel.deletePreset(preset)
                }) {
                    Text(
                        stringResource(R.string.olympus_preset_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PresetChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (active) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        contentColor = if (active) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (active) {
                Icon(Icons.Filled.Check, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
            }
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

@Composable
private fun PresetNameDialog(
    title: String,
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.olympus_preset_name_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = { if (name.isNotBlank()) onConfirm(name) }
                )
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }, enabled = name.isNotBlank()) {
                Text(stringResource(R.string.olympus_preset_save_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@Composable
private fun InstalledModRow(
    mod: InstalledMod,
    dependencyNames: List<String>,
    onToggle: (Boolean) -> Unit,
    onUpdate: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    Card(
        modifier = Modifier.alpha(if (mod.enabled) 1f else 0.6f),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    mod.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (mod.enabled) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
                val details = buildList {
                    mod.version?.let { add("v$it") }
                    add(mod.fileName)
                    if (mod.isDirectory) add(context.getString(R.string.olympus_mod_folder))
                    else add(Formatter.formatShortFileSize(context, mod.sizeBytes))
                    if (mod.modules.isEmpty()) add(context.getString(R.string.olympus_mod_no_yaml))
                }
                Text(
                    details.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (dependencyNames.isNotEmpty()) {
                    Text(
                        stringResource(
                            R.string.olympus_mod_depends_on,
                            dependencyNames.joinToString()
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            mod.update?.let { update ->
                FilledTonalButton(onClick = onUpdate) {
                    Icon(Icons.Filled.SystemUpdateAlt, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.olympus_update_to, update.version))
                }
                Spacer(Modifier.width(8.dp))
            }
            Switch(checked = mod.enabled, onCheckedChange = onToggle)
            IconButton(onClick = onDelete) {
                Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.olympus_delete))
            }
        }
    }
}

// ==================== GameBanana browser ====================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrowseTab(state: OlympusUiState, viewModel: OlympusViewModel) {
    val gridState = rememberLazyGridState()
    val shouldLoadMore by remember {
        derivedStateOf {
            val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= gridState.layoutInfo.totalItemsCount - 4
        }
    }
    LaunchedEffect(shouldLoadMore, state.browseMods.size) {
        if (shouldLoadMore && state.browseMods.isNotEmpty()) viewModel.loadMore()
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::setQuery,
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text(stringResource(R.string.olympus_search_hint)) },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { viewModel.search() })
            )
            CategoryMenu(state, viewModel)
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(GameBananaSort.entries) { sort ->
                FilterChip(
                    selected = state.query.isBlank() && state.sort == sort,
                    onClick = { viewModel.setSort(sort) },
                    label = { Text(sortLabel(sort)) }
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        when {
            state.browseMods.isEmpty() && state.isLoadingBrowse -> CenterLoading()
            state.browseMods.isEmpty() && state.browseError != null ->
                EmptyMessage(stringResource(R.string.olympus_error_network, state.browseError)) {
                    Button(onClick = viewModel::reloadBrowse) { Text(stringResource(R.string.olympus_retry)) }
                }
            state.browseMods.isEmpty() -> EmptyMessage(stringResource(R.string.olympus_no_results)) {}
            else -> LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(170.dp),
                contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(state.browseMods, key = { index, mod -> "$index-${mod.pageUrl}" }) { _, mod ->
                    ModCard(
                        mod = mod,
                        installed = isInstalled(mod, state),
                        onClick = { viewModel.showModDetails(mod) }
                    )
                }
                if (state.isLoadingBrowse) {
                    item(span = { GridItemSpan(maxLineSpan) }) { CenterLoading(Modifier.height(64.dp)) }
                }
            }
        }
    }
}

private fun isInstalled(mod: GameBananaMod, state: OlympusUiState): Boolean =
    mod.files.any { it.name.lowercase() in state.installedFileNames } ||
        state.installedNames.any { it.equals(mod.name.replace(" ", ""), ignoreCase = true) }

@Composable
private fun sortLabel(sort: GameBananaSort): String = stringResource(
    when (sort) {
        GameBananaSort.LATEST -> R.string.olympus_sort_latest
        GameBananaSort.LIKES -> R.string.olympus_sort_likes
        GameBananaSort.VIEWS -> R.string.olympus_sort_views
        GameBananaSort.DOWNLOADS -> R.string.olympus_sort_downloads
    }
)

@Composable
private fun CategoryMenu(state: OlympusUiState, viewModel: OlympusViewModel) {
    var expanded by remember { mutableStateOf(false) }
    val current = state.categories.firstOrNull { it.id == state.categoryId }?.name
        ?: stringResource(R.string.olympus_category_all)
    Box {
        OutlinedButton(onClick = { expanded = true }) { Text(current, maxLines = 1) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            state.categories.forEach { category ->
                DropdownMenuItem(
                    text = { Text("${category.name} (${category.count})") },
                    onClick = {
                        expanded = false
                        viewModel.setCategory(category.id)
                    }
                )
            }
        }
    }
}

@Composable
private fun ModCard(mod: GameBananaMod, installed: Boolean, onClick: () -> Unit) {
    Card(Modifier.clickable(onClick = onClick)) {
        Box {
            AsyncImage(
                model = mod.screenshots.firstOrNull(),
                contentDescription = null,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentScale = ContentScale.Crop
            )
            if (installed) {
                AssistChip(
                    onClick = onClick,
                    label = { Text(stringResource(R.string.olympus_installed)) },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                )
            }
        }
        Column(Modifier.padding(10.dp)) {
            Text(mod.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${mod.author} · ${mod.category}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Favorite, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                Text(" ${mod.likes}   ", style = MaterialTheme.typography.labelSmall)
                Icon(Icons.Filled.Download, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                Text(" ${mod.downloads}", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun ModDetailsDialog(
    mod: GameBananaMod,
    state: OlympusUiState,
    onDismiss: () -> Unit,
    onInstall: (GameBananaFile) -> Unit,
    onOpenPage: () -> Unit
) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.fillMaxWidth(0.95f),
        title = { Text(mod.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            AdaptiveSplit(
                modifier = Modifier.fillMaxWidth().fillMaxHeight(0.8f),
                compactFirstFraction = 0.4f,
                first = { paneModifier, _ ->
                    Column(
                        paneModifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AsyncImage(
                            model = mod.screenshots.firstOrNull(),
                            contentDescription = null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(16f / 9f)
                                .clip(RoundedCornerShape(8.dp)),
                            contentScale = ContentScale.Crop
                        )
                        Text(
                            "${mod.author} · ${mod.category} · ♥ ${mod.likes} · ↓ ${mod.downloads}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        val description = remember(mod) {
                            HtmlCompat.fromHtml(mod.text.ifBlank { mod.description }, HtmlCompat.FROM_HTML_MODE_COMPACT)
                                .toString().trim()
                        }
                        Text(description, style = MaterialTheme.typography.bodyMedium)
                    }
                },
                second = { paneModifier, _ ->
                    Column(
                        paneModifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(stringResource(R.string.olympus_files), style = MaterialTheme.typography.titleSmall)
                        if (mod.files.isEmpty()) Text(stringResource(R.string.olympus_no_files))
                        mod.files.sortedByDescending { it.createdDate }.forEach { file ->
                            val installed = file.name.lowercase() in state.installedFileNames
                            Card {
                                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(file.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                    val meta = buildList {
                                        if (file.description.isNotBlank()) add(file.description)
                                        add(Formatter.formatShortFileSize(context, file.size))
                                        if (file.createdDate > 0) add(
                                            DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(file.createdDate * 1000))
                                        )
                                    }
                                    Text(meta.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                                    if (!file.hasEverestYaml) {
                                        Text(
                                            stringResource(R.string.olympus_file_no_yaml),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                    Button(onClick = { onInstall(file) }) {
                                        Icon(Icons.Filled.Download, null, Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            stringResource(
                                                if (installed) R.string.olympus_reinstall else R.string.olympus_install
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            )
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
        dismissButton = {
            if (mod.pageUrl.isNotBlank()) {
                TextButton(onClick = onOpenPage) {
                    Icon(Icons.Filled.OpenInNew, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.olympus_open_gamebanana))
                }
            }
        }
    )
}

// ==================== Everest versions ====================

@Composable
private fun EverestTab(state: OlympusUiState, viewModel: OlympusViewModel) {
    var pendingInstall by remember { mutableStateOf<EverestVersion?>(null) }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                stringResource(R.string.olympus_everest_current, everestLabel(state.installedEverest)),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f)
            )
            listOf("stable", "beta", "dev", "all").forEach { branch ->
                FilterChip(
                    selected = state.everestBranch == branch,
                    onClick = { viewModel.setEverestBranch(branch) },
                    label = { Text(branchLabel(branch)) }
                )
            }
            IconButton(onClick = viewModel::loadEverestVersions) {
                Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.olympus_refresh))
            }
        }
        HorizontalDivider()
        when {
            state.isLoadingVersions && state.everestVersions.isEmpty() -> CenterLoading()
            state.everestVersions.isEmpty() && state.versionsError != null ->
                EmptyMessage(stringResource(R.string.olympus_error_network, state.versionsError)) {
                    Button(onClick = viewModel::loadEverestVersions) { Text(stringResource(R.string.olympus_retry)) }
                }
            else -> LazyColumn(
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(state.visibleVersions.take(60), key = { it.version }) { version ->
                    EverestVersionRow(
                        version = version,
                        installed = version.version == state.installedEverest,
                        latestStable = version.version == state.latestStable?.version,
                        onInstall = { pendingInstall = version }
                    )
                }
            }
        }
    }
    pendingInstall?.let { version ->
        AlertDialog(
            onDismissRequest = { pendingInstall = null },
            title = { Text(stringResource(R.string.olympus_install_everest_title, version.version)) },
            text = { Text(stringResource(R.string.olympus_install_everest_message, branchLabel(version.branch))) },
            confirmButton = {
                TextButton(onClick = { viewModel.installEverest(version); pendingInstall = null }) {
                    Text(stringResource(R.string.olympus_install))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingInstall = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

@Composable
private fun branchLabel(branch: String): String = when (branch) {
    "stable" -> stringResource(R.string.olympus_branch_stable)
    "beta" -> stringResource(R.string.olympus_branch_beta)
    "dev" -> stringResource(R.string.olympus_branch_dev)
    "all" -> stringResource(R.string.olympus_branch_all)
    else -> branch
}

@Composable
private fun EverestVersionRow(
    version: EverestVersion,
    installed: Boolean,
    latestStable: Boolean,
    onInstall: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (installed) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.olympus_everest_version, version.version),
                        style = MaterialTheme.typography.titleSmall
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        branchLabel(version.branch) +
                            (if (latestStable) " · " + stringResource(R.string.olympus_latest) else "") +
                            (if (installed) " · " + stringResource(R.string.olympus_installed) else ""),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Text(
                    listOf(version.date.take(10), version.author, version.description)
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            if (installed) {
                OutlinedButton(onClick = onInstall) { Text(stringResource(R.string.olympus_reinstall)) }
            } else {
                FilledTonalButton(onClick = onInstall) { Text(stringResource(R.string.olympus_install)) }
            }
        }
    }
}

// ==================== Shared ====================

@Composable
private fun TaskDialog(task: OlympusTaskProgress, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = { Text(task.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (task.detail.isNotBlank()) Text(task.detail, style = MaterialTheme.typography.bodyMedium)
                val fraction = task.fraction
                if (fraction != null) {
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    Text("${(fraction * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            if (task.cancellable) {
                TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
            }
        }
    )
}

@Composable
private fun CenterLoading(modifier: Modifier = Modifier.fillMaxSize()) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

@Composable
private fun EmptyMessage(message: String, action: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(message, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        action()
    }
}
