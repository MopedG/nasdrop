package io.github.mopedg.nasdrop.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color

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
    NasDropTheme {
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
            }
        }
    }
}

@Composable
fun NasDropTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) {
        darkColorScheme(
            primary = Color(0xFF9CC9FF),
            onPrimary = Color(0xFF003258),
            primaryContainer = Color(0xFF00497D),
            onPrimaryContainer = Color(0xFFD0E4FF),
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF0B61A4),
            onPrimary = Color.White,
            primaryContainer = Color(0xFFD0E4FF),
            onPrimaryContainer = Color(0xFF001D36),
        )
    }
    MaterialTheme(colorScheme = colors, content = content)
}
