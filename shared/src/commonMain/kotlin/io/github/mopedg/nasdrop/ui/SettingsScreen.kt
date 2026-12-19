package io.github.mopedg.nasdrop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.mopedg.nasdrop.core.Design

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(state: AppState, showNotificationOption: Boolean) {
    val stored by state.store.state.collectAsState()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Einstellungen") },
                navigationIcon = {
                    IconButton(onClick = state::closeSettings) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Zurück")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Section("Aussehen") {
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    DesignOption("Standard", Design.CLASSIC, stored.design, state::setDesign, Modifier.weight(1f))
                    DesignOption("Modern", Design.MODERN, stored.design, state::setDesign, Modifier.weight(1f))
                }
            }
            if (showNotificationOption) {
                Section(
                    "Benachrichtigungen",
                    footer = "Aus: Während etwas läuft, zeigt Android trotzdem einen kleinen Hinweis an – " +
                        "sonst würde die App im Hintergrund beendet. Er enthält dann aber keinen Fortschritt " +
                        "und verschwindet am Ende ohne Meldung.",
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { state.setProgressNotification(!stored.progressNotification) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Fortschritt anzeigen", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "Hochladen, Herunterladen und Löschen als Benachrichtigung mit Fortschrittsbalken",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(checked = stored.progressNotification, onCheckedChange = state::setProgressNotification)
                    }
                }
            }
        }
    }
}

/** A titled block of settings; a white rounded group in the modern design. */
@Composable
private fun Section(title: String, footer: String? = null, content: @Composable () -> Unit) {
    Column {
        Text(
            if (isModern) title.uppercase() else title,
            style = if (isModern) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleSmall,
            color = if (isModern) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = if (isModern) 16.dp else 4.dp, bottom = 6.dp),
        )
        Box(
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        ) { content() }
        if (footer != null) {
            Text(
                footer,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp),
            )
        }
    }
}

@Composable
private fun DesignOption(label: String, design: Design, current: Design, onSelect: (Design) -> Unit, modifier: Modifier) {
    val selected = design == current
    val accent = MaterialTheme.colorScheme.primary
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = { onSelect(design) })
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        DesignPreview(
            design,
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.78f)
                .border(
                    if (selected) BorderStroke(2.dp, accent) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    RoundedCornerShape(12.dp),
                ),
        )
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (selected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** A small drawing of a file list in [design], independent of the design currently in use. */
@Composable
private fun DesignPreview(design: Design, modifier: Modifier) {
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    val modern = design == Design.MODERN
    val page = when {
        modern && dark -> Color.Black
        modern -> Color(0xFFF2F2F7)
        dark -> Color(0xFF1A1C1E)
        else -> Color(0xFFFDFCFF)
    }
    val card = when {
        modern && dark -> Color(0xFF1C1C1E)
        modern -> Color.White
        else -> page
    }
    val bar = if (modern) page else if (dark) Color(0xFF1A1C1E) else Color(0xFFFDFCFF)
    val accent = when {
        modern && dark -> Color(0xFF0A84FF)
        modern -> Color(0xFF007AFF)
        dark -> Color(0xFF9CC9FF)
        else -> Color(0xFF0B61A4)
    }
    val folder = if (modern) accent else if (dark) Color(0xFF00497D) else Color(0xFFD0E4FF)
    val line = if (dark) Color(0xFF4A4A4E) else Color(0xFFD0D0D6)
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(page).padding(8.dp)) {
        // Title bar
        Box(Modifier.fillMaxWidth().height(if (modern) 6.dp else 10.dp).background(bar))
        if (modern) {
            Box(Modifier.padding(top = 2.dp, bottom = 6.dp).width(46.dp).height(9.dp).clip(CircleShape).background(line))
        } else {
            Box(Modifier.padding(bottom = 8.dp).width(40.dp).height(6.dp).clip(CircleShape).background(line))
        }
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(if (modern) 8.dp else 0.dp))
                .background(card),
        ) {
            repeat(4) { i ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = if (modern) 6.dp else 2.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val isFolder = i < 2
                    Box(
                        Modifier
                            .size(if (modern) 12.dp else 14.dp)
                            .clip(RoundedCornerShape(if (modern) 3.dp else 4.dp))
                            .background(if (isFolder) folder else line),
                    )
                    Spacer(Modifier.width(6.dp))
                    Box(Modifier.weight(1f).height(5.dp).clip(CircleShape).background(line))
                    Spacer(Modifier.width(14.dp))
                }
                if (modern && i < 3) Box(Modifier.padding(start = 24.dp).fillMaxWidth().height(0.5.dp).background(line))
            }
        }
        Spacer(Modifier.weight(1f))
        Box(
            Modifier
                .align(Alignment.End)
                .width(if (modern) 34.dp else 30.dp)
                .height(12.dp)
                .clip(if (modern) CircleShape else RoundedCornerShape(4.dp))
                .background(if (modern) accent else folder),
        )
    }
}
