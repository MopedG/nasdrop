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

@Composable
fun TransfersPanel(manager: TransferManager, modifier: Modifier = Modifier) {
    val items by manager.items.collectAsState()
    if (items.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }

    val active = items.filter { it.status.isActive }
    val failed = items.count { it.status == TransferStatus.FAILED }
    val activeTotal = active.sumOf { it.totalBytes.coerceAtLeast(0) }
    val activeDone = active.sumOf { it.doneBytes }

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
                Text("Übertragungen: $summary", style = MaterialTheme.typography.titleSmall)
                if (active.isNotEmpty()) {
                    val fraction = if (activeTotal > 0) activeDone.toFloat() / activeTotal else null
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
        Column(Modifier.weight(1f)) {
            val arrow = if (t.kind == TransferKind.UPLOAD) "↑" else "↓"
            Text("$arrow ${t.name}", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            val status = when (t.status) {
                TransferStatus.QUEUED -> "Wartet …"
                TransferStatus.RUNNING -> buildString {
                    append(formatBytes(t.doneBytes))
                    if (t.totalBytes >= 0) append(" von ${formatBytes(t.totalBytes)}")
                }
                TransferStatus.WAITING_RETRY -> t.message ?: "Neuer Versuch gleich …"
                TransferStatus.DONE -> when (t.kind) {
                    TransferKind.UPLOAD -> "Hochgeladen"
                    TransferKind.DOWNLOAD -> "Heruntergeladen"
                    TransferKind.OPEN -> "Geöffnet"
                }
                TransferStatus.FAILED -> "Fehler: ${t.message ?: ""}"
                TransferStatus.CANCELLED -> "Abgebrochen"
            }
            Text(
                status,
                style = MaterialTheme.typography.bodySmall,
                color = if (t.status == TransferStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (t.status == TransferStatus.RUNNING) {
                val p = t.progress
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
