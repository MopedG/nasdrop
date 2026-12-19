package io.github.mopedg.nasdrop.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.mopedg.nasdrop.ui.AppState
import io.github.mopedg.nasdrop.ui.NasDropApp
import kotlinx.coroutines.MainScope
import java.awt.FileDialog
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetDragEvent
import java.awt.dnd.DropTargetDropEvent
import java.awt.dnd.DropTargetEvent
import java.io.File

fun main() = application {
    val state = remember { AppState(DesktopServices(), MainScope()) }

    Window(
        onCloseRequest = ::exitApplication,
        title = "NasDrop",
        state = rememberWindowState(width = 980.dp, height = 760.dp),
        // Escape ends a selection (the phone uses its back button for that).
        onPreviewKeyEvent = { e ->
            if (e.type == KeyEventType.KeyDown && e.key == Key.Escape && state.selection.isNotEmpty()) {
                state.clearSelection()
                true
            } else {
                false
            }
        },
    ) {
        DisposableEffect(window) {
            window.contentPane.dropTarget = FileDropTarget(state)
            onDispose { window.contentPane.dropTarget = null }
        }

        NasDropApp(
            state = state,
            onPickFiles = {
                val dialog = FileDialog(window, "Dateien zum Hochladen auswählen", FileDialog.LOAD).apply {
                    isMultipleMode = true
                    isVisible = true
                }
                state.upload(dialog.files.filter { it.isFile }.map(::FileSource))
            },
        )
    }
}

/** Accepts files dragged from Explorer onto the window. Called on the AWT event thread. */
private class FileDropTarget(private val state: AppState) : DropTarget() {
    override fun dragEnter(e: DropTargetDragEvent) {
        if (e.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
            state.dragHover = true
            e.acceptDrag(DnDConstants.ACTION_COPY)
        } else {
            e.rejectDrag()
        }
    }

    override fun dragExit(e: DropTargetEvent) {
        state.dragHover = false
    }

    override fun drop(e: DropTargetDropEvent) {
        state.dragHover = false
        if (!e.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
            e.rejectDrop()
            return
        }
        e.acceptDrop(DnDConstants.ACTION_COPY)
        val dropped = (e.transferable.getTransferData(DataFlavor.javaFileListFlavor) as List<*>).filterIsInstance<File>()
        e.dropComplete(true)

        val files = dropped.filter { it.isFile }
        if (dropped.any { it.isDirectory }) {
            state.message("Ordner werden noch nicht unterstützt – bitte die Dateien darin auswählen.")
        }
        state.upload(files.map(::FileSource))
    }
}
