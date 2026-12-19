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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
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
    val onMove: (RemoteEntry) -> Unit,
    val onMoveContents: (RemoteEntry) -> Unit = {},
    val onDelete: (RemoteEntry) -> Unit,
    val onLoadPreviews: (RemoteEntry) -> Unit = {},
    val canEdit: (RemoteEntry) -> Boolean,
    val canDelete: (RemoteEntry) -> Boolean = { true },
    /** Queued or running delete: shown dimmed and can't be used any more. */
    val isBeingDeleted: (RemoteEntry) -> Boolean = { false },
    /** Paths of the selected entries; while not empty, tapping selects instead of opening. */
    val selection: Set<String> = emptySet(),
    val onToggleSelect: (RemoteEntry) -> Unit = {},
) {
    val selecting: Boolean get() = selection.isNotEmpty()

    fun isSelected(entry: RemoteEntry) = entry.path in selection

    fun canSelect(entry: RemoteEntry) = canEdit(entry) && !isBeingDeleted(entry)

    /** A picked folder on the start screen has nothing to offer (no rename/delete, no download). */
    fun hasMenu(entry: RemoteEntry) = !isBeingDeleted(entry) && !selecting

    fun click(entry: RemoteEntry) {
        if (selecting) {
            if (canSelect(entry)) onToggleSelect(entry)
        } else {
            onOpen(entry)
        }
    }

    /** Long-press starts (or extends) a selection of several items. */
    fun longClick(entry: RemoteEntry) {
        if (canSelect(entry)) onToggleSelect(entry)
    }
}

/** Round tick shown on previews while selecting. */
@Composable
fun SelectionMark(selected: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(if (selected) colors.primary else Color.White.copy(alpha = 0.85f))
            .border(1.5.dp, if (selected) colors.primary else colors.outline, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Icon(Icons.Filled.Check, contentDescription = "Ausgewählt", tint = colors.onPrimary, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun PreviewWithMark(state: AppState, entry: RemoteEntry, actions: EntryActions, size: Dp, iconSize: Dp) {
    Box {
        EntryPreview(state, entry, size = size, iconSize = iconSize)
        if (actions.selecting && actions.canSelect(entry)) {
            SelectionMark(actions.isSelected(entry), Modifier.align(Alignment.BottomEnd).offset(x = 4.dp, y = 4.dp))
        }
    }
}

/** Room at the bottom so the upload button does not cover the last row. */
private val BottomPadding = PaddingValues(bottom = 96.dp)

private fun details(entry: RemoteEntry, deleting: Boolean): String =
    if (deleting) {
        "Wird gelöscht …"
    } else {
        listOfNotNull(
            if (entry.isDirectory) null else formatBytes(entry.size),
            formatDate(entry.modifiedMillis).ifEmpty { null },
        ).joinToString(" · ")
    }

@Composable
fun FileList(state: AppState, entries: List<RemoteEntry>, actions: EntryActions) {
    if (isModern) {
        ModernFileList(state, entries, actions)
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = BottomPadding) {
        items(entries, key = { it.path }) { entry ->
            var menu by remember { mutableStateOf(false) }
            val deleting = actions.isBeingDeleted(entry)
            ListItem(
                modifier = Modifier
                    .alpha(if (deleting) 0.4f else 1f)
                    .combinedClickable(
                        enabled = !deleting,
                        onClick = { actions.click(entry) },
                        onLongClick = { actions.longClick(entry) },
                        onLongClickLabel = "Auswählen",
                    ),
                colors = if (actions.isSelected(entry)) {
                    ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                } else {
                    ListItemDefaults.colors()
                },
                leadingContent = { PreviewWithMark(state, entry, actions, size = 48.dp, iconSize = 24.dp) },
                headlineContent = { Text(entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                supportingContent = {
                    val details = details(entry, deleting)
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

/** One rounded group with thin separators, like a settings list. */
@Composable
private fun ModernFileList(state: AppState, entries: List<RemoteEntry>, actions: EntryActions) {
    val colors = MaterialTheme.colorScheme
    val radius = 14.dp
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
    ) {
        itemsIndexed(entries, key = { _, e -> e.path }) { index, entry ->
            var menu by remember { mutableStateOf(false) }
            val deleting = actions.isBeingDeleted(entry)
            val first = index == 0
            val last = index == entries.lastIndex
            val shape = RoundedCornerShape(
                topStart = if (first) radius else 0.dp,
                topEnd = if (first) radius else 0.dp,
                bottomStart = if (last) radius else 0.dp,
                bottomEnd = if (last) radius else 0.dp,
            )
            val selected = actions.isSelected(entry)
            Column(Modifier.clip(shape).background(if (selected) colors.primaryContainer else colors.surfaceContainerHighest)) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 60.dp)
                        .combinedClickable(
                            enabled = !deleting,
                            onClick = { actions.click(entry) },
                            onLongClick = { actions.longClick(entry) },
                            onLongClickLabel = "Auswählen",
                        )
                        .alpha(if (deleting) 0.4f else 1f)
                        .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PreviewWithMark(state, entry, actions, size = 40.dp, iconSize = if (entry.isDirectory) 34.dp else 22.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            entry.name,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val details = details(entry, deleting)
                        if (details.isNotEmpty()) {
                            Text(details, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                    }
                    if (actions.hasMenu(entry)) {
                        Box {
                            IconButton(onClick = { menu = true }) {
                                Icon(
                                    Icons.Filled.MoreHoriz,
                                    contentDescription = "Aktionen für ${entry.name}",
                                    tint = colors.onSurfaceVariant,
                                )
                            }
                            EntryMenu(menu, { menu = false }, entry, actions)
                        }
                    } else if (entry.isDirectory) {
                        Spacer(Modifier.width(12.dp))
                    }
                    if (entry.isDirectory && !actions.selecting) {
                        Icon(
                            Icons.Filled.ChevronRight,
                            contentDescription = null,
                            tint = colors.outline,
                            modifier = Modifier.padding(end = 8.dp).size(20.dp),
                        )
                    }
                }
                if (!last) {
                    Box(Modifier.padding(start = 66.dp).fillMaxWidth().height(0.5.dp).background(colors.outlineVariant))
                }
            }
        }
    }
}

/** Tiles with previews; long-press selects (the actions are then in the top bar). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileGrid(state: AppState, entries: List<RemoteEntry>, actions: EntryActions) {
    val modern = isModern
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 108.dp),
        modifier = Modifier.fillMaxSize().padding(horizontal = if (modern) 12.dp else 8.dp),
        contentPadding = BottomPadding,
        horizontalArrangement = Arrangement.spacedBy(if (modern) 10.dp else 6.dp),
        verticalArrangement = Arrangement.spacedBy(if (modern) 12.dp else 6.dp),
    ) {
        items(entries, key = { it.path }) { entry ->
            val deleting = actions.isBeingDeleted(entry)
            val selected = actions.isSelected(entry)
            Box {
                Column(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .alpha(if (deleting) 0.4f else 1f)
                        .combinedClickable(
                            enabled = !deleting,
                            onClick = { actions.click(entry) },
                            onLongClick = { actions.longClick(entry) },
                            onLongClickLabel = "Auswählen",
                        )
                        .padding(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    EntryPreview(
                        state,
                        entry,
                        size = null,
                        iconSize = if (modern && entry.isDirectory) 56.dp else 40.dp,
                        modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                        tile = true,
                    )
                    Text(
                        entry.name,
                        style = if (modern) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 4.dp, start = 2.dp, end = 2.dp),
                    )
                    if (deleting) {
                        Text(
                            "Wird gelöscht …",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (actions.selecting && actions.canSelect(entry)) {
                    SelectionMark(selected, Modifier.align(Alignment.TopEnd).padding(10.dp))
                }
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
        if (entry.isDirectory) {
            DropdownMenuItem(
                text = { Text("Vorschauen laden") },
                leadingIcon = { Icon(Icons.Filled.Image, null) },
                onClick = { onDismiss(); actions.onLoadPreviews(entry) },
            )
        }
        if (actions.canEdit(entry)) {
            DropdownMenuItem(
                text = { Text("Umbenennen") },
                leadingIcon = { Icon(Icons.Filled.Edit, null) },
                onClick = { onDismiss(); actions.onRename(entry) },
            )
            DropdownMenuItem(
                text = { Text("Mehrere auswählen") },
                leadingIcon = { Icon(Icons.Filled.Checklist, null) },
                onClick = { onDismiss(); actions.longClick(entry) },
            )
            DropdownMenuItem(
                text = { Text("Verschieben …") },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.DriveFileMove, null) },
                onClick = { onDismiss(); actions.onMove(entry) },
            )
            if (entry.isDirectory) DropdownMenuItem(
                text = { Text("Inhalt verschieben …") },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.DriveFileMove, null) },
                onClick = { onDismiss(); actions.onMoveContents(entry) },
            )
            if (actions.canDelete(entry)) DropdownMenuItem(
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
    /** Grid tile: always on a filled background. */
    tile: Boolean = false,
) {
    val modern = isModern
    val colors = MaterialTheme.colorScheme
    val connectionId = state.activeConnection?.id
    val wantsPreview = connectionId != null && previewKind(entry) != PreviewKind.NONE
    val bitmap: ImageBitmap? by produceState(
        initialValue = if (wantsPreview) state.thumbnails.cached(connectionId!!, entry) else null,
        connectionId,
        entry,
        state.thumbnails.generation,
    ) {
        if (wantsPreview && value == null) value = state.thumbnails.load(connectionId!!, entry)
    }

    val background = when {
        // Modern: a plain blue folder symbol, like a file manager; on a tile it sits on a light card.
        modern && entry.isDirectory -> if (tile) colors.surfaceContainerHighest else Color.Transparent
        entry.isDirectory -> colors.primaryContainer
        else -> colors.surfaceVariant
    }
    Box(
        (if (size != null) modifier.size(size) else modifier)
            .clip(RoundedCornerShape(if (modern) 8.dp else 10.dp))
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        val image = bitmap
        if (image != null) {
            Image(image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(
                iconFor(entry),
                contentDescription = null,
                tint = when {
                    modern && entry.isDirectory -> colors.primary
                    entry.isDirectory -> colors.onPrimaryContainer
                    else -> colors.onSurfaceVariant
                },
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
        if (isModern) {
            ExtendedFloatingActionButton(
                onClick = { menu = true },
                icon = { Icon(Icons.Filled.Upload, null) },
                text = { Text("Hochladen") },
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                elevation = FloatingActionButtonDefaults.elevation(2.dp, 2.dp, 2.dp, 2.dp),
            )
        } else {
            ExtendedFloatingActionButton(
                onClick = { menu = true },
                icon = { Icon(Icons.Filled.Upload, null) },
                text = { Text("Hochladen") },
            )
        }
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
