package io.github.mopedg.nasdrop.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Upload
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mopedg.nasdrop.core.Transfer
import io.github.mopedg.nasdrop.core.TransferKind
import io.github.mopedg.nasdrop.core.TransferManager
import io.github.mopedg.nasdrop.core.TransferStatus
import io.github.mopedg.nasdrop.core.countsFiles
import androidx.compose.material.icons.filled.Image

@Composable
fun TransfersPanel(manager: TransferManager, modifier: Modifier = Modifier) {
    val items by manager.items.collectAsState()
    if (items.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }

    val active = items.filter { it.status.isActive }
    val failed = items.count { it.status == TransferStatus.FAILED }
    // Deletes count files, not bytes: they don't take part in the overall bar.
    val withBytes = active.filter { !it.kind.countsFiles }
    val activeTotal = withBytes.sumOf { it.totalBytes.coerceAtLeast(0) }
    val activeDone = withBytes.sumOf { it.doneBytes }

    Card(modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                val summary = buildList {
                    if (active.isNotEmpty()) add("${active.size} laufen")
                    val done = items.count { it.status == TransferStatus.DONE }
                    if (done > 0) add("$done fertig")
                    if (failed > 0) add("$failed fehlgeschlagen")
                }.joinToString(" · ")
                Text("Aufgaben: $summary", style = MaterialTheme.typography.titleSmall)
                if (active.isNotEmpty()) {
                    val fraction = if (activeTotal > 0 && withBytes.size == active.size) activeDone.toFloat() / activeTotal else null
                    if (fraction != null) {
                        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
                    }
                }
            }
            IconButton(onClick = { expanded = !expanded }) {
                Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = "Details")
            }
        }
        if (expanded) {
            LazyColumn(Modifier.heightIn(max = 260.dp)) {
                items(items.reversed(), key = { it.id }) { t -> TransferRow(t, manager) }
            }
            if (items.any { !it.status.isActive }) {
                TextButton(onClick = manager::clearFinished, modifier = Modifier.padding(start = 8.dp)) {
                    Text("Erledigte ausblenden")
                }
            }
        }
    }
}

@Composable
private fun TransferRow(t: Transfer, manager: TransferManager) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            when (t.kind) {
                TransferKind.UPLOAD -> Icons.Filled.Upload
                TransferKind.DELETE -> Icons.Filled.Delete
                TransferKind.PREVIEWS -> Icons.Filled.Image
                else -> Icons.Filled.Download
            },
            contentDescription = when (t.kind) {
                TransferKind.UPLOAD -> "Hochladen"
                TransferKind.DELETE -> "Löschen"
                TransferKind.PREVIEWS -> "Vorschauen laden"
                else -> "Herunterladen"
            },
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(t.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            val status = when (t.status) {
                TransferStatus.QUEUED -> if (t.kind == TransferKind.DELETE) "Wartet auf Löschen …" else "Wartet …"
                TransferStatus.RUNNING -> if (t.kind == TransferKind.PREVIEWS) {
                    if (t.totalBytes < 0) "Sucht Bilder und PDFs …" else "Vorschauen: ${t.doneBytes} von ${t.totalBytes}"
                } else if (t.kind == TransferKind.DELETE) {
                    if (t.isDirectory) "Wird gelöscht … ${t.filesDeleted} ${if (t.filesDeleted == 1) "Datei" else "Dateien"}" else "Wird gelöscht …"
                } else {
                    buildString {
                        append(formatBytes(t.doneBytes))
                        if (t.totalBytes >= 0) append(" von ${formatBytes(t.totalBytes)}")
                    }
                }
                TransferStatus.WAITING_RETRY -> t.message ?: "Neuer Versuch gleich …"
                TransferStatus.DONE -> when (t.kind) {
                    TransferKind.UPLOAD -> "Hochgeladen"
                    TransferKind.DOWNLOAD -> "Heruntergeladen"
                    TransferKind.OPEN -> "Geöffnet"
                    TransferKind.PREVIEWS -> "${t.totalBytes.coerceAtLeast(0)} Vorschauen geladen"
                    TransferKind.DELETE ->
                        if (t.isDirectory) "Gelöscht (${t.filesDeleted} ${if (t.filesDeleted == 1) "Datei" else "Dateien"})" else "Gelöscht"
                }
                TransferStatus.FAILED -> "Fehler: ${t.message ?: ""}"
                TransferStatus.CANCELLED ->
                    if (t.kind == TransferKind.DELETE && t.filesDeleted > 0) "Abgebrochen (${t.filesDeleted} schon gelöscht)" else "Abgebrochen"
            }
            Text(
                status,
                style = MaterialTheme.typography.bodySmall,
                color = if (t.status == TransferStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (t.status == TransferStatus.RUNNING) {
                val p = if (t.kind == TransferKind.DELETE) null else t.progress
                if (p != null) {
                    LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                }
            }
        }
        when {
            t.status.isActive -> IconButton(onClick = { manager.cancel(t.id) }) {
                Icon(Icons.Filled.Close, contentDescription = "Abbrechen")
            }
            t.status == TransferStatus.FAILED -> IconButton(onClick = { manager.retry(t.id) }) {
                Icon(Icons.Filled.Replay, contentDescription = "Nochmal versuchen")
            }
        }
    }
}
