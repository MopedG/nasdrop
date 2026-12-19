package io.github.mopedg.nasdrop.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.mopedg.nasdrop.core.RemoteEntry
import io.github.mopedg.nasdrop.core.SortOrder
import java.time.Instant
import java.time.ZoneId

val SortOrder.label: String
    get() = when (this) {
        SortOrder.NAME -> "Name"
        SortOrder.NEWEST -> "Neueste zuerst"
        SortOrder.OLDEST -> "Älteste zuerst"
        SortOrder.LARGEST -> "Größte zuerst"
    }

enum class TypeFilter(val label: String, private val extensions: Set<String>) {
    ALL("Alle Arten", emptySet()),
    IMAGES("Bilder", setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "tif", "tiff", "dng", "cr2", "cr3", "nef", "arw", "raw")),
    VIDEOS("Videos", setOf("mp4", "mov", "m4v", "avi", "mkv", "3gp", "webm", "mts", "m2ts", "wmv")),
    DOCUMENTS(
        "Dokumente",
        setOf("pdf", "doc", "docx", "odt", "rtf", "txt", "md", "xls", "xlsx", "ods", "csv", "ppt", "pptx", "odp", "pages", "numbers", "key"),
    ),
    ;

    fun matches(entry: RemoteEntry) = this == ALL || entry.name.substringAfterLast('.', "").lowercase() in extensions
}

/** Filter by the date the files were last changed on the drive. */
sealed interface DateFilter {
    val label: String
    fun matches(millis: Long?, now: Long): Boolean

    data object All : DateFilter {
        override val label = "Jeder Zeitraum"
        override fun matches(millis: Long?, now: Long) = true
    }

    data class LastDays(val days: Int) : DateFilter {
        override val label get() = "Letzte $days Tage"
        override fun matches(millis: Long?, now: Long) = millis != null && millis >= now - days * 86_400_000L
    }

    data class Year(val year: Int) : DateFilter {
        override val label get() = year.toString()
        override fun matches(millis: Long?, now: Long) = millis != null && yearOf(millis) == year
    }
}

fun yearOf(millis: Long): Int = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).year

/** Years (newest first) in which files in [entries] were changed, for the date filter. */
fun yearsIn(entries: List<RemoteEntry>): List<Int> =
    entries.mapNotNull { e -> e.modifiedMillis?.takeIf { !e.isDirectory }?.let(::yearOf) }.distinct().sortedDescending()

/**
 * Sorts and filters a folder listing. Folders always come first and are never filtered out, so
 * you can still open them.
 */
fun arrange(
    entries: List<RemoteEntry>,
    sort: SortOrder,
    type: TypeFilter,
    date: DateFilter,
    now: Long = System.currentTimeMillis(),
): List<RemoteEntry> {
    val byName = compareBy(String.CASE_INSENSITIVE_ORDER) { e: RemoteEntry -> e.name }
    val order: Comparator<RemoteEntry> = when (sort) {
        SortOrder.NAME -> byName
        // Entries without a date go last either way.
        SortOrder.NEWEST -> compareBy<RemoteEntry> { it.modifiedMillis == null }.thenByDescending { it.modifiedMillis }.then(byName)
        SortOrder.OLDEST -> compareBy<RemoteEntry> { it.modifiedMillis == null }.thenBy { it.modifiedMillis }.then(byName)
        SortOrder.LARGEST -> compareByDescending<RemoteEntry> { it.size }.then(byName)
    }
    val (folders, files) = entries.partition { it.isDirectory }
    val folderOrder = if (sort == SortOrder.LARGEST) byName else order
    return folders.sortedWith(folderOrder) +
        files.filter { type.matches(it) && date.matches(it.modifiedMillis, now) }.sortedWith(order)
}

/** Chips under the path: sort order, date and type filter. */
@Composable
fun SortFilterBar(state: AppState, sort: SortOrder, modifier: Modifier = Modifier) {
    Row(
        modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChipMenu(
            label = sort.label,
            icon = { Icon(Icons.AutoMirrored.Filled.Sort, null, Modifier.size(18.dp)) },
            selected = sort != SortOrder.NAME,
        ) { close ->
            SortOrder.entries.forEach { option ->
                CheckItem(option.label, option == sort) { close(); state.setSortOrder(option) }
            }
        }
        val date = state.dateFilter
        ChipMenu(
            label = if (date == DateFilter.All) "Zeitraum" else date.label,
            icon = { Icon(Icons.Filled.DateRange, null, Modifier.size(18.dp)) },
            selected = date != DateFilter.All,
        ) { close ->
            val options = buildList {
                add(DateFilter.All)
                add(DateFilter.LastDays(7))
                add(DateFilter.LastDays(30))
                yearsIn(state.entries).forEach { add(DateFilter.Year(it)) }
                if (date is DateFilter.Year && none { it == date }) add(date)
            }
            options.forEachIndexed { i, option ->
                if (i == 3) HorizontalDivider()
                CheckItem(option.label, option == date) { close(); state.updateFilter(date = option) }
            }
        }
        val type = state.typeFilter
        ChipMenu(
            label = if (type == TypeFilter.ALL) "Art" else type.label,
            icon = { Icon(Icons.Filled.FilterList, null, Modifier.size(18.dp)) },
            selected = type != TypeFilter.ALL,
        ) { close ->
            TypeFilter.entries.forEach { option ->
                CheckItem(option.label, option == type) { close(); state.updateFilter(type = option) }
            }
        }
        if (state.isFiltered) {
            TextButton(onClick = state::resetFilter) {
                Icon(Icons.Filled.Close, null, Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Filter aus")
            }
        }
    }
}

@Composable
private fun ChipMenu(
    label: String,
    icon: @Composable () -> Unit,
    selected: Boolean,
    content: @Composable (close: () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = selected,
            onClick = { open = true },
            label = { Text(label) },
            leadingIcon = icon,
            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(18.dp)) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            content { open = false }
        }
    }
}

@Composable
private fun CheckItem(text: String, checked: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text) },
        leadingIcon = { if (checked) Icon(Icons.Filled.Check, null) else Spacer(Modifier.size(24.dp)) },
        onClick = onClick,
    )
}
