package io.github.mopedg.nasdrop.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mopedg.nasdrop.core.FolderScope
import io.github.mopedg.nasdrop.core.RemoteEntry
import io.github.mopedg.nasdrop.core.RemotePath
import io.github.mopedg.nasdrop.core.toUserMessage
import kotlinx.coroutines.CancellationException

/** Lets the user tick the folders that should be visible; everything else is hidden. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FolderPickerScreen(state: AppState, snackbar: SnackbarHostState) {
    val selected = remember { mutableStateListOf<String>().apply { addAll(state.folderScope.folders) } }
    var path by remember { mutableStateOf("/") }
    var folders by remember { mutableStateOf<List<RemoteEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableStateOf(0) }

    LaunchedEffect(path, reload) {
        loading = true
        error = null
        try {
            folders = state.listAllFolders(path)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            folders = emptyList()
            error = e.toUserMessage()
        }
        loading = false
    }

    fun coveredBy(p: String): String? = selected.firstOrNull { p == it || p.startsWith("$it/") }

    fun toggle(p: String) {
        if (p in selected) {
            selected.remove(p)
        } else {
            selected.removeAll { it.startsWith("$p/") }
            selected.add(p)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Sichtbare Ordner") },
                navigationIcon = {
                    IconButton(onClick = state::closeFolderSettings) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Zurück")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { state.saveVisibleFolders(selected.toList()) },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) {
                    Text(
                        when (selected.size) {
                            0 -> "Ganze Festplatte anzeigen"
                            1 -> "Nur diesen Ordner anzeigen"
                            else -> "Nur diese ${selected.size} Ordner anzeigen"
                        },
                    )
                }
                if (selected.isNotEmpty()) {
                    OutlinedButton(
                        onClick = { state.saveVisibleFolders(emptyList()) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Auswahl aufheben – alles anzeigen") }
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Text(
                "Hake die Ordner an, die in der App erscheinen sollen. Alles andere wird ausgeblendet. " +
                    "Tippe auf einen Ordnernamen, um hineinzuschauen.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )

            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Column(Modifier.padding(vertical = 8.dp)) {
                    Text(
                        "Ausgewählt",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                    if (selected.isEmpty()) {
                        Text(
                            "Nichts ausgewählt – die ganze Festplatte wird angezeigt.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    FolderScope(selected.toList()).folders.forEach { folder ->
                        Row(
                            Modifier.fillMaxWidth().padding(start = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Folder, null, tint = MaterialTheme.colorScheme.primary)
                            Text(
                                folder,
                                modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            IconButton(onClick = { selected.remove(folder) }) {
                                Icon(Icons.Filled.Close, contentDescription = "$folder entfernen")
                            }
                        }
                    }
                }
            }

            PickerCrumbs(path) { path = it }
            HorizontalDivider()

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    error != null -> Column(
                        Modifier.align(Alignment.Center).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(error ?: "", textAlign = TextAlign.Center)
                        Button(onClick = { reload++ }, modifier = Modifier.padding(top = 12.dp)) {
                            Text("Nochmal versuchen")
                        }
                    }
                    folders.isEmpty() -> Text(
                        "Keine Unterordner.",
                        Modifier.align(Alignment.Center),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    else -> LazyColumn(Modifier.fillMaxSize()) {
                        items(folders, key = { it.path }) { folder ->
                            val cover = coveredBy(folder.path)
                            val inherited = cover != null && cover != folder.path
                            ListItem(
                                modifier = Modifier.clickable { path = folder.path },
                                leadingContent = {
                                    Checkbox(
                                        checked = cover != null,
                                        onCheckedChange = { toggle(folder.path) },
                                        enabled = !inherited,
                                    )
                                },
                                headlineContent = { Text(folder.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                supportingContent = if (inherited) {
                                    { Text("Enthalten in ${RemotePath.name(cover!!)}") }
                                } else {
                                    null
                                },
                                trailingContent = { Icon(Icons.Filled.ChevronRight, contentDescription = "Öffnen") },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerCrumbs(path: String, onNavigate: (String) -> Unit) {
    val segments = RemotePath.segments(path)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { onNavigate("/") }) {
            Icon(Icons.Filled.Home, contentDescription = "Oberste Ebene")
        }
        segments.forEachIndexed { i, (label, full) ->
            Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            val last = i == segments.lastIndex
            Text(
                label,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(enabled = !last) { onNavigate(full) }
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                fontWeight = if (last) FontWeight.SemiBold else FontWeight.Normal,
                color = if (last) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                maxLines = 1,
            )
        }
    }
}
