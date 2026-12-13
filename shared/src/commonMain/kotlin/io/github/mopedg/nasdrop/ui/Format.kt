package io.github.mopedg.nasdrop.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.mopedg.nasdrop.core.RemoteEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "?"
    if (bytes < 1024) return "$bytes B"
    val units = listOf("KB", "MB", "GB", "TB")
    var value = bytes / 1024.0
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) {
        value /= 1024
        unit++
    }
    return String.format(Locale.GERMANY, if (value < 10) "%.1f %s" else "%.0f %s", value, units[unit])
}

private val dateFormat = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY)

fun formatDate(millis: Long?): String = millis?.let { synchronized(dateFormat) { dateFormat.format(Date(it)) } } ?: ""

fun iconFor(entry: RemoteEntry): ImageVector {
    if (entry.isDirectory) return Icons.Filled.Folder
    return when (entry.name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "dng", "raw" -> Icons.Filled.Image
        "mp4", "mov", "mkv", "avi", "webm", "3gp", "m4v" -> Icons.Filled.Movie
        "mp3", "m4a", "wav", "flac", "ogg", "aac", "opus" -> Icons.Filled.AudioFile
        "pdf" -> Icons.Filled.PictureAsPdf
        "doc", "docx", "odt", "txt", "rtf", "md" -> Icons.Filled.Description
        "xls", "xlsx", "ods", "csv" -> Icons.Filled.TableChart
        "zip", "rar", "7z", "tar", "gz" -> Icons.Filled.FolderZip
        else -> Icons.AutoMirrored.Filled.InsertDriveFile
    }
}
