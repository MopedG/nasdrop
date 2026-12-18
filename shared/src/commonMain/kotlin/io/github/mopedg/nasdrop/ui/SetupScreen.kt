package io.github.mopedg.nasdrop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.github.mopedg.nasdrop.core.CertificateInfo
import io.github.mopedg.nasdrop.core.NasConnection
import io.github.mopedg.nasdrop.core.parseHostInput
import kotlinx.coroutines.launch
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupScreen(state: AppState, editing: NasConnection?, snackbar: SnackbarHostState) {
    val scope = rememberCoroutineScope()
    val hasConnections = state.store.state.value.connections.isNotEmpty()

    var name by remember { mutableStateOf(editing?.name ?: "Meine FritzBox") }
    var host by remember { mutableStateOf(editing?.host ?: "") }
    var port by remember { mutableStateOf(editing?.port?.toString() ?: "21") }
    var user by remember { mutableStateOf(editing?.username ?: "") }
    var password by remember { mutableStateOf(editing?.password ?: "") }
    var showPassword by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var certPrompt by remember { mutableStateOf<Pair<NasConnection, CertificateInfo>?>(null) }
    var showHelp by remember { mutableStateOf(editing == null) }

    fun buildConnection(pinned: String?): NasConnection? {
        val (parsedHost, parsedPort) = parseHostInput(host)
        val portNumber = parsedPort ?: port.trim().toIntOrNull()
        if (parsedHost.isBlank()) {
            error = "Bitte die MyFRITZ!-Adresse eintragen."
            return null
        }
        if (portNumber == null || portNumber !in 1..65535) {
            error = "Der Port muss eine Zahl zwischen 1 und 65535 sein."
            return null
        }
        if (user.isBlank()) {
            error = "Bitte den Benutzernamen eintragen."
            return null
        }
        return NasConnection(
            id = editing?.id ?: UUID.randomUUID().toString(),
            name = name.trim().ifEmpty { parsedHost },
            host = parsedHost,
            port = portNumber,
            username = user.trim(),
            password = password,
            pinnedCertSha256 = pinned,
            visibleFolders = editing?.visibleFolders.orEmpty(),
        )
    }

    fun connect(connection: NasConnection) {
        busy = true
        error = null
        scope.launch {
            when (val result = state.testConnection(connection)) {
                TestResult.Ok -> state.finishSetup(connection)
                is TestResult.NeedsCertificate -> certPrompt = connection to result.info
                is TestResult.Failed -> error = result.message
            }
            busy = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (editing == null) "FritzBox verbinden" else "Verbindung bearbeiten") },
                navigationIcon = {
                    if (hasConnections) {
                        IconButton(onClick = state::cancelSetup) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Zurück")
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 520.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Trag hier die Zugangsdaten deiner FritzBox ein. Danach kannst du von überall Dateien " +
                        "auf die angeschlossene Festplatte hochladen und herunterladen.",
                    style = MaterialTheme.typography.bodyMedium,
                )

                TextButton(onClick = { showHelp = !showHelp }) {
                    Text("Wie richte ich meine FritzBox dafür ein?")
                    Icon(if (showHelp) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null)
                }
                if (showHelp) SetupHelp()

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name (frei wählbar)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text("MyFRITZ!-Adresse") },
                    placeholder = { Text("abc123xyz.myfritz.net") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it.filter(Char::isDigit).take(5) },
                    label = { Text("Port") },
                    supportingText = { Text("Steht in der FritzBox bei der FTPS-Freigabe, meist 21.") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = user,
                    onValueChange = { user = it },
                    label = { Text("Benutzername") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Passwort") },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (showPassword) "Passwort verbergen" else "Passwort anzeigen",
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }

                Button(
                    onClick = { buildConnection(editing?.pinnedCertSha256)?.let(::connect) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) {
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.size(12.dp))
                        Text("Verbinde …")
                    } else {
                        Text("Verbinden")
                    }
                }
                Text(
                    "Deine Zugangsdaten werden verschlüsselt nur auf diesem Gerät gespeichert.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    certPrompt?.let { (connection, info) ->
        CertificateDialog(
            info = info,
            changed = connection.pinnedCertSha256 != null,
            onAccept = {
                certPrompt = null
                connect(connection.copy(pinnedCertSha256 = info.sha256))
            },
            onDismiss = { certPrompt = null },
        )
    }
}

@Composable
private fun SetupHelp() {
    val steps = listOf(
        "In der FritzBox (fritz.box) unter System → FRITZ!Box-Benutzer einen Benutzer anlegen: " +
            "„Zugang auch aus dem Internet erlaubt“ und nur „Zugang zu NAS-Inhalten“ (Lesen + Schreiben) anhaken.",
        "Unter Heimnetz → USB / Speicher: „Speicher (NAS) aktiv“ und „Zugriff über FTP aktiv“ einschalten.",
        "Unter Internet → Freigaben → FRITZ!Box-Dienste: „Internetzugriff auf USB-Speicher über FTPS“ " +
            "einschalten (nur verschlüsselt) und den Port merken.",
        "Unter Internet → MyFRITZ!-Konto steht deine MyFRITZ!-Adresse. Die hier eintragen.",
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 8.dp)) {
        steps.forEachIndexed { i, step ->
            Row {
                Text("${i + 1}.", modifier = Modifier.widthIn(min = 22.dp), style = MaterialTheme.typography.bodyMedium)
                Text(step, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
fun CertificateDialog(info: CertificateInfo, changed: Boolean, onAccept: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (changed) "Zertifikat hat sich geändert" else "Ist das deine FritzBox?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (changed) {
                    Text(
                        "Die FritzBox weist sich mit einem anderen Zertifikat aus als beim letzten Mal. " +
                            "Das passiert z. B. nach einem Update oder Zurücksetzen der FritzBox. " +
                            "Wenn du dir das nicht erklären kannst, tippe auf „Abbrechen“.",
                    )
                } else {
                    Text(
                        "Deine FritzBox verwendet ein eigenes Zertifikat. Die Verbindung ist trotzdem verschlüsselt. " +
                            "Bestätige einmalig, dass du dich gerade mit deiner eigenen FritzBox verbindest – " +
                            "danach merkt sich die App dieses Zertifikat und warnt dich, falls es sich ändert.",
                    )
                }
                Text("Fingerabdruck (SHA-256):", style = MaterialTheme.typography.labelMedium)
                Text(
                    info.prettyFingerprint,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { Button(onClick = onAccept) { Text("Ja, vertrauen") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}
