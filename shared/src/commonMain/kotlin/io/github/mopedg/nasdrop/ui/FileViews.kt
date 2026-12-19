package io.github.mopedg.nasdrop.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.mopedg.nasdrop.core.RemoteEntry

class EntryActions(
    val onOpen: (RemoteEntry) -> Unit,
    val onDownload: (RemoteEntry) -> Unit,
    val onRename: (RemoteEntry) -> Unit,
    val onDelete: (RemoteEntry) -> Unit,
    val canEdit: (RemoteEntry) -> Boolean,
) {
    /** A picked folder on the start screen has nothing to offer (no rename/delete, no download). */
    fun hasMenu(entry: RemoteEntry) = !entry.isDirectory || canEdit(entry)
}

/** Room at the bottom so the upload button does not cover the last row. */
private val BottomPadding = PaddingValues(bottom = 96.dp)

@Composable
fun FileList(state: AppState, entries: List<RemoteEntry>, actions: EntryActions) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = BottomPadding) {
        items(entries, key = { it.path }) { entry ->
            var menu by remember { mutableStateOf(false) }
            ListItem(
                modifier = Modifier.clickable { actions.onOpen(entry) },
                leadingContent = { EntryPreview(state, entry, size = 48.dp, iconSize = 24.dp) },
                headlineContent = { Text(entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                supportingContent = {
                    val details = listOfNotNull(
                        if (entry.isDirectory) null else formatBytes(entry.size),
                        formatDate(entry.modifiedMillis).ifEmpty { null },
                    ).joinToString(" · ")
                    if (details.isNotEmpty()) Text(details)
                },
                trailingContent = trailing@{
                    if (!actions.hasMenu(entry)) return@trailing
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "Aktionen für ${entry.name}")
                        }
                        EntryMenu(menu, { menu = false }, entry, actions)
                    }
                },
            )
        }
    }
}

/** Tiles with previews; long-press for the actions menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileGrid(state: AppState, entries: List<RemoteEntry>, actions: EntryActions) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 108.dp),
        modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
        contentPadding = BottomPadding,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(entries, key = { it.path }) { entry ->
            var menu by remember { mutableStateOf(false) }
            Box {
                Column(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .combinedClickable(
                            onClick = { actions.onOpen(entry) },
                            onLongClick = { if (actions.hasMenu(entry)) menu = true },
                            onLongClickLabel = "Aktionen",
                        )
                        .padding(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    EntryPreview(
                        state,
                        entry,
                        size = null,
                        iconSize = 40.dp,
                        modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                    )
                    Text(
                        entry.name,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 4.dp, start = 2.dp, end = 2.dp),
                    )
                }
                EntryMenu(menu, { menu = false }, entry, actions)
            }
        }
    }
}

@Composable
private fun EntryMenu(expanded: Boolean, onDismiss: () -> Unit, entry: RemoteEntry, actions: EntryActions) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        if (!entry.isDirectory) {
            DropdownMenuItem(
                text = { Text("Öffnen") },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null) },
                onClick = { onDismiss(); actions.onOpen(entry) },
            )
            DropdownMenuItem(
                text = { Text("Herunterladen") },
                leadingIcon = { Icon(Icons.Filled.Download, null) },
                onClick = { onDismiss(); actions.onDownload(entry) },
            )
        }
        if (actions.canEdit(entry)) {
            DropdownMenuItem(
                text = { Text("Umbenennen") },
                leadingIcon = { Icon(Icons.Filled.Edit, null) },
                onClick = { onDismiss(); actions.onRename(entry) },
            )
            DropdownMenuItem(
                text = { Text("Löschen") },
                leadingIcon = { Icon(Icons.Filled.Delete, null) },
                onClick = { onDismiss(); actions.onDelete(entry) },
            )
        }
    }
}

/**
 * Preview picture for photos and PDFs, otherwise the file type icon.
 * @param size fixed square size, or null to fill [modifier].
 */
@Composable
fun EntryPreview(
    state: AppState,
    entry: RemoteEntry,
    size: Dp?,
    iconSize: Dp,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val connectionId = state.activeConnection?.id
    val wantsPreview = connectionId != null && previewKind(entry) != PreviewKind.NONE
    val bitmap: ImageBitmap? by produceState(
        initialValue = if (wantsPreview) state.thumbnails.cached(connectionId!!, entry) else null,
        connectionId,
        entry,
    ) {
        if (wantsPreview && value == null) value = state.thumbnails.load(connectionId!!, entry)
    }

    Box(
        (if (size != null) modifier.size(size) else modifier)
            .clip(RoundedCornerShape(10.dp))
            .background(if (entry.isDirectory) colors.primaryContainer else colors.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val image = bitmap
        if (image != null) {
            Image(image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(
                iconFor(entry),
                contentDescription = null,
                tint = if (entry.isDirectory) colors.onPrimaryContainer else colors.onSurfaceVariant,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

/** Phone: small "Hochladen" button with a choice between the photo picker and the file picker. */
@Composable
fun UploadButton(onPickMedia: () -> Unit, onPickFiles: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        ExtendedFloatingActionButton(
            onClick = { menu = true },
            icon = { Icon(Icons.Filled.Upload, null) },
            text = { Text("Hochladen") },
        )
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text("Fotos & Videos") },
                leadingIcon = { Icon(Icons.Filled.PhotoLibrary, null) },
                onClick = { menu = false; onPickMedia() },
            )
            DropdownMenuItem(
                text = { Text("Dateien") },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.InsertDriveFile, null) },
                onClick = { menu = false; onPickFiles() },
            )
        }
    }
}
