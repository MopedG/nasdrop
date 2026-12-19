package io.github.mopedg.nasdrop.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mopedg.nasdrop.core.RemoteEntry
import io.github.mopedg.nasdrop.core.RemotePath
import io.github.mopedg.nasdrop.core.toUserMessage
import kotlinx.coroutines.CancellationException

/**
 * Pick the folder [items] (all from one folder) should be moved to. With [contents], [items] is one
 * folder whose contents are moved (the folder is deleted afterwards). Browses the whole drive, not only
 * the visible folders, so things can also be moved up to the top level of the drive.
 */
@Composable
fun MoveDialog(state: AppState, items: List<RemoteEntry>, start: String, contents: Boolean = false, onMove: (String) -> Unit, onDismiss: () -> Unit) {
    val entry = items.first()
    val folders = state.folderScope
    var path by remember { mutableStateOf(start) }
    var list by remember { mutableStateOf<List<RemoteEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(path) {
        list = null
        error = null
        try {
            list = state.listAllFolders(path)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.toUserMessage()
        }
    }
    val from = if (contents) entry.path else RemotePath.parent(entry.path) ?: "/"
    val inside = items.any { it.isDirectory && (path == it.path || path.startsWith(it.path.trimEnd('/') + "/")) }
    // "/" on the FritzBox only lists the drives; nothing can be stored there.
    val isTop = path == "/"
    val canMoveHere = !isTop && path != from && !inside
    val title = if (isTop) "Alle Laufwerke" else RemotePath.name(path)
    val outsideVisible = !isTop && !folders.contains(path)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when {
                    contents -> "Inhalt von „${entry.name}“ verschieben"
                    items.size == 1 -> "„${entry.name}“ verschieben"
                    else -> "${items.size} Elemente verschieben"
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val parent = RemotePath.parent(path)
                    IconButton(onClick = { parent?.let { path = it } }, enabled = parent != null) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Übergeordneter Ordner")
                    }
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                HorizontalDivider()
                Box(Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 360.dp)) {
                    val folderList = list
                    when {
                        error != null -> Text(error ?: "", Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error)
                        folderList == null -> CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp))
                        folderList.isEmpty() -> Text(
                            "Keine Unterordner",
                            Modifier.padding(12.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        else -> LazyColumn {
                            items(folderList, key = { it.path }) { folder ->
                                // A folder being moved can't be a target (nor anything inside it).
                                val blocked = items.any { it.path == folder.path }
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .alpha(if (blocked) 0.4f else 1f)
                                        .clickable(enabled = !blocked) { path = folder.path }
                                        .padding(horizontal = 8.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Filled.Folder, null, tint = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(12.dp))
                                    Text(folder.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    when {
                        isTop -> "Öffne die Festplatte oder einen Ordner darin."
                        contents && inside -> "Der Inhalt kann nicht in den Ordner selbst oder einen Unterordner davon verschoben werden."
                        path == from -> if (items.size == 1) "„${entry.name}“ liegt schon hier." else "Die liegen schon hier."
                        inside -> "Ein Ordner kann nicht in sich selbst verschoben werden."
                        outsideVisible && items.all { it.isDirectory } ->
                            "Ziel: $path\nLiegt außerhalb deiner sichtbaren Ordner – " +
                                (if (items.size == 1) "der verschobene Ordner wird" else "die verschobenen Ordner werden") +
                                " automatisch sichtbar gemacht."
                        outsideVisible -> "Ziel: $path\nLiegt außerhalb deiner sichtbaren Ordner – verschobene Ordner werden " +
                            "automatisch sichtbar gemacht, Dateien zeigt die App dort aber nicht an."
                        else -> "Ziel: $path"
                    } + if (contents && canMoveHere) "\n„${entry.name}“ wird danach gelöscht, wenn er leer ist." else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(onClick = { onMove(path) }, enabled = canMoveHere) {
                Text(if (canMoveHere) "Nach „$title“ verschieben" else "Hierher verschieben", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}
