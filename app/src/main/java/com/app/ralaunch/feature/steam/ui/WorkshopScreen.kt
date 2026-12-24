package com.app.ralaunch.feature.steam.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.app.ralaunch.core.di.contract.IGameRepositoryServiceV3
import com.app.ralaunch.core.platform.runtime.GameLauncher
import com.app.ralaunch.core.theme.RaLaunchTheme
import com.app.ralaunch.feature.installer.GameDefinition
import com.app.ralaunch.feature.steam.data.SteamWorkshop
import com.app.ralaunch.feature.steam.data.TmlMods
import com.app.ralaunch.feature.steam.data.WorkshopMod
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import java.io.File

// The SDL process opens this activity in the launcher process, which owns the Steam session.
class WorkshopActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra("storageId") ?: return finish()
        setContent { RaLaunchTheme { WorkshopScreen(id, onBack = { finish() }) } }
    }
}

@Composable
internal fun WorkshopScreen(storageId: String, onBack: () -> Unit, onPlay: (() -> Unit)? = null) {
    val games = koinInject<IGameRepositoryServiceV3>()
    val steam = koinInject<SteamWorkshop>()
    val scope = rememberCoroutineScope()
    var store by remember { mutableStateOf<TmlMods?>(null) }
    var installed by remember { mutableStateOf(emptyList<String>()) }
    var enabled by remember { mutableStateOf(emptySet<String>()) }
    var packs by remember { mutableStateOf(emptyList<File>()) }
    var remote by remember { mutableStateOf(emptyList<WorkshopMod>()) }
    var tab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var packName by remember { mutableStateOf("") }
    val sorts = listOf("Relevância", "Populares", "Mais inscritos", "Atualizados", "Recentes")
    val categories = listOf("Categoria", "New Content", "Utilities", "Quality of Life", "Library",
        "Translation", "Gameplay Tweaks", "Audio Tweaks", "Visual Tweaks", "Custom World Gen")
    val sides = listOf("Lado", "Both", "Client", "Server", "NoSync")
    var order by remember { mutableIntStateOf(0) }
    var category by remember { mutableIntStateOf(0) }
    var side by remember { mutableIntStateOf(0) }
    var portuguese by remember { mutableStateOf(false) }
    var page by remember { mutableIntStateOf(1) }
    var syncFailed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var progress by remember { mutableFloatStateOf(0f) }

    fun runTask(action: suspend TmlMods.() -> Unit) {
        val local = store ?: return
        if (busy) return
        busy = true
        message = ""
        progress = 0f
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    local.action()
                    installed = local.installed()
                    enabled = local.enabled()
                    packs = local.packs()
                }
            } catch (e: TimeoutCancellationException) {
                message = "Tempo esgotado. Tente novamente."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message ?: "Falha na operação"
            } finally {
                busy = false
            }
        }
    }

    fun syncAll(play: Boolean = false) {
        runTask {
            syncFailed = false
            try {
                if (!play || steam.canSync()) {
                    steam.syncSubscribed(this) { title, fraction ->
                        message = title
                        progress = fraction
                    }
                    message = "Inscrições sincronizadas"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message ?: "Falha na sincronização"
                syncFailed = play
                return@runTask
            }
            if (play) withContext(Dispatchers.Main) { onPlay?.invoke() }
        }
    }

    fun browse(index: Int) {
        remote = emptyList()
        runTask {
            val tags = buildList {
                if (category != 0) add(categories[category])
                if (side != 0) add(sides[side])
                if (portuguese) add("Portuguese")
            }
            remote = steam.list(if (tab == 2) null else query.trim(), index,
                listOf(null, 3, 9, 21, 1)[order], tags)
            page = index
        }
    }

    LaunchedEffect(storageId) {
        val game = games.getById(storageId)
        val dir = game?.gameExePathFull?.let(::File)?.parentFile
        if (game?.gameId != GameDefinition.TMODLOADER.gameId || dir == null) {
            message = "Instalação do tModLoader não encontrada"
            return@LaunchedEffect
        }
        val data = game.gameEnvVars["XDG_DATA_HOME"] ?: withContext(Dispatchers.IO) {
            GameLauncher.prepareDataDirectory(game.gameExePathFull!!)
        }
        store = TmlMods(File(data, "Terraria/tModLoader/Mods"), dir)
        runTask {}
    }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text(if (onPlay == null) "Retomar" else "Voltar") }
                Text("Steam Workshop", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                if (onPlay != null) Button(enabled = !busy && store != null, onClick = { syncAll(play = true) }) { Text("Jogar") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                listOf("Instalados", "Buscar", "Inscrições", "Modpacks").forEachIndexed { i, label ->
                    FilterChip(selected = tab == i, enabled = !busy, onClick = {
                        tab = i
                        page = 1
                        if (i == 1 || i == 2) browse(1) else runTask {}
                    }, label = { Text(label) }, modifier = Modifier.padding(end = 6.dp))
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (progress > 0f && busy) Text("Download · ${(100 * progress).toInt()}%")
            if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.primary)
            if (syncFailed && onPlay != null) TextButton(enabled = !busy, onClick = onPlay) {
                Text("Jogar sem sincronizar")
            }
            if (onPlay == null) Text("Reinicie o tModLoader para aplicar as alterações.")
            key(tab, page) {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    when (tab) {
                        0 -> {
                            if (!busy && installed.isEmpty()) item { Text("Nenhum mod instalado. Use Buscar.") }
                            items(installed) { name ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(name, Modifier.weight(1f))
                                    Switch(name in enabled, enabled = !busy, onCheckedChange = {
                                        runTask { toggle(name, it) }
                                    })
                                }
                            }
                        }
                        3 -> {
                            item {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    OutlinedTextField(packName, { packName = it }, Modifier.weight(1f),
                                        label = { Text("Nome do modpack") }, singleLine = true)
                                    TextButton(enabled = !busy && packName.isNotBlank(), onClick = {
                                        val name = packName.trim()
                                        runTask { save(name) }
                                    }) { Text("Salvar ativos") }
                                }
                            }
                            items(packs) { pack ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(pack.nameWithoutExtension, Modifier.weight(1f))
                                    TextButton(enabled = !busy, onClick = {
                                        runTask { applyPack(pack); message = "Seleção aplicada" }
                                    }) { Text("Aplicar") }
                                }
                            }
                        }
                        else -> {
                            item {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (tab == 1) OutlinedTextField(query, { query = it }, Modifier.weight(1f),
                                        label = { Text("Nome do mod") }, enabled = !busy, singleLine = true)
                                    TextButton(enabled = !busy, onClick = { browse(1) }) {
                                        Text(if (tab == 1) "Buscar" else "Atualizar inscrições")
                                    }
                                }
                                if (tab == 2) Button(
                                    enabled = !busy && store != null,
                                    onClick = { syncAll() }
                                ) { Text("Baixar e instalar todos") }
                                if (tab == 1) Row(Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    WorkshopFilter(sorts, order, !busy) { order = it; browse(1) }
                                    WorkshopFilter(categories, category, !busy) { category = it; browse(1) }
                                    WorkshopFilter(sides, side, !busy) { side = it; browse(1) }
                                    FilterChip(portuguese, { portuguese = !portuguese; browse(1) },
                                        label = { Text("Português") }, enabled = !busy)
                                }
                                Text("Instale apenas mods de autores confiáveis. Mods executam código no jogo.",
                                    style = MaterialTheme.typography.bodySmall)
                                if (!busy && message.isEmpty() && remote.isEmpty()) {
                                    Text(if (tab == 2) "Nenhuma inscrição" else "Nenhum resultado")
                                }
                            }
                            items(remote) { mod ->
                                Card(Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                                        Text(mod.title, style = MaterialTheme.typography.titleMedium)
                                        Row {
                                            TextButton(enabled = !busy, onClick = {
                                                runTask {
                                                    steam.subscribe(mod, tab == 1)
                                                    if (tab == 2) remote = remote - mod
                                                    message = if (tab == 1) "Inscrição feita. Use Instalar para baixar."
                                                        else "Inscrição cancelada. Arquivos locais preservados."
                                                }
                                            }) { Text(if (tab == 1) "Inscrever-se" else "Cancelar inscrição") }
                                            TextButton(enabled = !busy && mod.manifest != 0L, onClick = {
                                                runTask {
                                                    steam.install(this, mod) { progress = it }
                                                    message = "${mod.title} instalado"
                                                }
                                            }) { Text("Instalar") }
                                        }
                                    }
                                }
                            }
                            item {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(enabled = page > 1 && !busy, onClick = { browse(page - 1) }) { Text("Anterior") }
                                    Text("$page")
                                    TextButton(enabled = !busy && remote.size == SteamWorkshop.PAGE_SIZE,
                                        onClick = { browse(page + 1) }) { Text("Próxima") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkshopFilter(labels: List<String>, index: Int, enabled: Boolean, select: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        FilterChip(index != 0, { expanded = true }, label = { Text(labels[index] + " ▾") }, enabled = enabled)
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            labels.forEachIndexed { i, label ->
                DropdownMenuItem(text = { Text(label) }, onClick = {
                    expanded = false
                    select(i)
                })
            }
        }
    }
}
