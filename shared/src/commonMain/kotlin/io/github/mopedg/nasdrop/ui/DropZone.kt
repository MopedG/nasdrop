package io.github.mopedg.nasdrop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * The big upload area. On desktop the whole area is a click target and files can be dropped onto the
 * window; on Android it offers two buttons (photos/videos and other files).
 */
@Composable
fun DropZone(
    targetPath: String,
    hover: Boolean,
    onPickFiles: () -> Unit,
    onPickMedia: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val borderColor = if (hover) colors.primary else colors.outline
    val shape = RoundedCornerShape(20.dp)
    val isTouch = onPickMedia != null

    Column(
        modifier
            .fillMaxWidth()
            .heightIn(min = if (isTouch) 150.dp else 190.dp)
            .clip(shape)
            .background(if (hover) colors.primaryContainer else colors.surfaceVariant.copy(alpha = 0.45f))
            .drawBehind {
                drawRoundRect(
                    color = borderColor,
                    cornerRadius = CornerRadius(20.dp.toPx()),
                    style = Stroke(
                        width = (if (hover) 3 else 2).dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 12f)),
                    ),
                )
            }
            .then(if (isTouch) Modifier else Modifier.clickable(onClick = onPickFiles))
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            Icons.Filled.CloudUpload,
            contentDescription = null,
            tint = colors.primary,
            modifier = Modifier.size(if (isTouch) 40.dp else 56.dp),
        )
        Spacer(Modifier.size(8.dp))
        Text(
            when {
                hover -> "Loslassen zum Hochladen"
                isTouch -> "Dateien hochladen"
                else -> "Dateien hierher ziehen oder klicken"
            },
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            "Ziel: ${if (targetPath == "/") "Hauptordner" else targetPath}",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (onPickMedia != null) {
            Spacer(Modifier.size(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onPickMedia) {
                    Icon(Icons.Filled.PhotoLibrary, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Fotos & Videos")
                }
                FilledTonalButton(onClick = onPickFiles) {
                    Icon(Icons.AutoMirrored.Filled.InsertDriveFile, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Dateien")
                }
            }
        }
    }
}
