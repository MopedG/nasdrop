package io.github.mopedg.nasdrop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import io.github.mopedg.nasdrop.core.RemoteEntry
import io.github.mopedg.nasdrop.core.RemotePath

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    state: AppState,
    snackbar: SnackbarHostState,
    onPickFiles: () -> Unit,
    onPickMedia: (() -> Unit)?,
) {
    val stored by state.store.state.collectAsState()
    val active = state.activeConnection
    var showNewFolder by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var toDelete by remember { mutableStateOf<RemoteEntry?>(null) }
    var toRename by remember { mutableStateOf<RemoteEntry?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    ConnectionSwitcher(
                        title = active?.name ?: "NasDrop",
                        connections = stored.connections.map { it.id to it.name },
                        activeId = active?.id,
                        onSelect = state::selectConnection,
                        onAdd = state::addConnection,
                    )
                },
                actions = {
                    if (state.canWriteHere) {
                        IconButton(onClick = { showNewFolder = true }) {
                            Icon(Icons.Filled.CreateNewFolder, contentDescription = "Neuer Ordner")
                        }
                    }
                    IconButton(onClick = state::refresh) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Aktualisieren")
                    }
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "Mehr")
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Sichtbare Ordner auswählen") },
                                leadingIcon = { Icon(Icons.Filled.FolderOpen, null) },
                                onClick = { menu = false; state.openFolderSettings() },
                            )
                            DropdownMenuItem(
                                text = { Text("Verbindung bearbeiten") },
                                leadingIcon = { Icon(Icons.Filled.Edit, null) },
                                onClick = { menu = false; state.editActiveConnection() },
                            )
                            DropdownMenuItem(
                                text = { Text("Weitere FritzBox hinzufügen") },
                                leadingIcon = { Icon(Icons.Filled.Add, null) },
                                onClick = { menu = false; state.addConnection() },
                            )
                            DropdownMenuItem(
                                text = { Text("Verbindung entfernen") },
                                leadingIcon = { Icon(Icons.Filled.LinkOff, null) },
                                onClick = { menu = false; confirmRemove = true },
                            )
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Breadcrumbs(
                crumbs = state.folderScope.crumbs(state.currentPath),
                onNavigate = { state.openDir(it) },
                onHome = { state.openDir(state.folderScope.home) },
            )

            if (state.pendingShare.isNotEmpty()) {
                ShareBanner(
                    count = state.pendingShare.size,
                    target = state.currentPath,
                    onUpload = state::uploadShareHere,
                    onCancel = state::cancelShare,
                    canUploadHere = state.canWriteHere,
                )
            } else if (!state.canWriteHere) {
                Text(
                    "Öffne einen Ordner, um Dateien hochzuladen.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            } else {
                DropZone(
                    targetPath = state.currentPath,
                    hover = state.dragHover,
                    onPickFiles = onPickFiles,
                    onPickMedia = onPickMedia,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            TransfersPanel(state.transfers, Modifier.padding(horizontal = 16.dp))

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.loading && state.entries.isEmpty() ->
                        CircularProgressIndicator(Modifier.align(Alignment.Center))

                    state.browseError != null && state.entries.isEmpty() ->
                        Column(
                            Modifier.align(Alignment.Center).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(state.browseError ?: "", textAlign = TextAlign.Center)
                            Spacer(Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = state::refresh) { Text("Nochmal versuchen") }
                                if (state.currentPath != state.folderScope.home) {
                                    OutlinedButton(onClick = { state.openDir(state.folderScope.home) }) { Text("Zum Anfang") }
                                }
                            }
                        }

                    state.entries.isEmpty() ->
                        Text(
                            "Dieser Ordner ist leer.",
                            Modifier.align(Alignment.Center),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                    else -> FileList(
                        entries = state.entries,
                        onClick = { if (it.isDirectory) state.openDir(it.path) else state.open(it) },
                        onDownload = state::download,
                        onRename = { toRename = it },
                        onDelete = { toDelete = it },
                        canEdit = { !state.isProtected(it) },
                    )
                }
                if (state.loading && state.entries.isNotEmpty()) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
                }
            }
        }
    }

    if (showNewFolder) {
        TextInputDialog(
            title = "Neuer Ordner",
            label = "Name",
            initial = "",
            confirm = "Erstellen",
            onConfirm = { showNewFolder = false; state.createFolder(it) },
            onDismiss = { showNewFolder = false },
        )
    }
    toRename?.let { entry ->
        TextInputDialog(
            title = "Umbenennen",
            label = "Neuer Name",
            initial = entry.name,
            confirm = "Umbenennen",
            onConfirm = { toRename = null; state.rename(entry, it) },
            onDismiss = { toRename = null },
        )
    }
    toDelete?.let { entry ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text(if (entry.isDirectory) "Ordner löschen?" else "Löschen?") },
            text = {
                Text(
                    if (entry.isDirectory) {
                        "Der Ordner „${entry.name}“ wird mit allen Dateien und Unterordnern darin von der Festplatte " +
                            "gelöscht. Das kann nicht rückgängig gemacht werden."
                    } else {
                        "„${entry.name}“ wird von der Festplatte gelöscht. Das kann nicht rückgängig gemacht werden."
                    },
                )
            },
            confirmButton = {
                Button(onClick = { toDelete = null; state.delete(entry) }) { Text("Löschen") }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Abbrechen") } },
        )
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Verbindung entfernen?") },
            text = { Text("„${active?.name}“ wird aus der App entfernt. Die Dateien auf der Festplatte bleiben erhalten.") },
            confirmButton = {
                Button(onClick = { confirmRemove = false; state.removeActiveConnection() }) { Text("Entfernen") }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Abbrechen") } },
        )
    }
    state.certificatePrompt?.let { info ->
        CertificateDialog(
            info = info,
            changed = active?.pinnedCertSha256 != null,
            onAccept = state::acceptCertificate,
            onDismiss = state::dismissCertificate,
        )
    }
}

@Composable
private fun ConnectionSwitcher(
    title: String,
    connections: List<Pair<String, String>>,
    activeId: String?,
    onSelect: (String) -> Unit,
    onAdd: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.clip(RoundedCornerShape(8.dp)).clickable { open = true }.padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Filled.ArrowDropDown, contentDescription = "FritzBox wechseln")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            connections.forEach { (id, name) ->
                DropdownMenuItem(
                    text = { Text(name) },
                    leadingIcon = { if (id == activeId) Icon(Icons.Filled.Check, null) else Spacer(Modifier.size(24.dp)) },
                    onClick = { open = false; onSelect(id) },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("FritzBox hinzufügen") },
                leadingIcon = { Icon(Icons.Filled.Add, null) },
                onClick = { open = false; onAdd() },
            )
        }
    }
}

@Composable
private fun Breadcrumbs(
    crumbs: List<Pair<String, String>>,
    onNavigate: (String) -> Unit,
    onHome: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onHome) {
            Icon(Icons.Filled.Home, contentDescription = "Startordner")
        }
        crumbs.forEachIndexed { i, (label, full) ->
            Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            val last = i == crumbs.lastIndex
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

@Composable
private fun ShareBanner(
    count: Int,
    target: String,
    onUpload: () -> Unit,
    onCancel: () -> Unit,
    canUploadHere: Boolean,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (count == 1) "1 Datei zum Hochladen" else "$count Dateien zum Hochladen",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(if (canUploadHere) "Öffne den Zielordner und tippe auf „Hier hochladen“." else "Öffne zuerst einen Ordner.")
            Text("Ziel: $target", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onUpload, enabled = canUploadHere) {
                    Icon(Icons.AutoMirrored.Filled.DriveFileMove, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Hier hochladen")
                }
                TextButton(onClick = onCancel) { Text("Abbrechen") }
            }
        }
    }
}

@Composable
private fun FileList(
    entries: List<RemoteEntry>,
    onClick: (RemoteEntry) -> Unit,
    onDownload: (RemoteEntry) -> Unit,
    onRename: (RemoteEntry) -> Unit,
    onDelete: (RemoteEntry) -> Unit,
    canEdit: (RemoteEntry) -> Boolean,
) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        items(entries, key = { it.path }) { entry ->
            var menu by remember { mutableStateOf(false) }
            ListItem(
                modifier = Modifier.clickable { onClick(entry) },
                leadingContent = {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (entry.isDirectory) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            iconFor(entry),
                            contentDescription = null,
                            tint = if (entry.isDirectory) MaterialTheme.colorScheme.onPrimaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                headlineContent = { Text(entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                supportingContent = {
                    val details = listOfNotNull(
                        if (entry.isDirectory) null else formatBytes(entry.size),
                        formatDate(entry.modifiedMillis).ifEmpty { null },
                    ).joinToString(" · ")
                    if (details.isNotEmpty()) Text(details)
                },
                trailingContent = trailing@{
                    // A picked folder on the start screen has no actions (no rename/delete, no download).
                    if (entry.isDirectory && !canEdit(entry)) return@trailing
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "Aktionen für ${entry.name}")
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (!entry.isDirectory) {
                                DropdownMenuItem(
                                    text = { Text("Öffnen") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null) },
                                    onClick = { menu = false; onClick(entry) },
                                )
                                DropdownMenuItem(
                                    text = { Text("Herunterladen") },
                                    leadingIcon = { Icon(Icons.Filled.Download, null) },
                                    onClick = { menu = false; onDownload(entry) },
                                )
                            }
                            if (canEdit(entry)) DropdownMenuItem(
                                text = { Text("Umbenennen") },
                                leadingIcon = { Icon(Icons.Filled.Edit, null) },
                                onClick = { menu = false; onRename(entry) },
                            )
                            if (canEdit(entry)) DropdownMenuItem(
                                text = { Text("Löschen") },
                                leadingIcon = { Icon(Icons.Filled.Delete, null) },
                                onClick = { menu = false; onDelete(entry) },
                            )
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun TextInputDialog(
    title: String,
    label: String,
    initial: String,
    confirm: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text(label) }, singleLine = true)
        },
        confirmButton = {
            Button(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}
