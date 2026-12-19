package io.github.mopedg.nasdrop.ui

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember

/**
 * @param onPickMedia Android: open the photo/video picker. Null on desktop.
 * @param onPickFiles open the system file picker.
 */
@Composable
fun NasDropApp(
    state: AppState,
    onPickFiles: () -> Unit,
    onPickMedia: (() -> Unit)? = null,
) {
    val stored by state.store.state.collectAsState()
    NasDropTheme(stored.design) {
        val snackbar = remember { SnackbarHostState() }
        LaunchedEffect(state) {
            state.messages.collect { text ->
                // Long messages (errors with advice) stay until dismissed, short ones go away by themselves.
                snackbar.showSnackbar(
                    text,
                    withDismissAction = text.length > 60,
                    duration = if (text.length > 60) SnackbarDuration.Indefinite else SnackbarDuration.Short,
                )
            }
        }
        Surface {
            when (val screen = state.screen) {
                is Screen.Setup -> SetupScreen(state, screen.editing, snackbar)
                Screen.Browser -> BrowserScreen(state, snackbar, onPickFiles, onPickMedia)
                Screen.Folders -> FolderPickerScreen(state, snackbar)
                Screen.Settings -> SettingsScreen(state, showNotificationOption = onPickMedia != null)
            }
        }
    }
}
