package io.github.mopedg.nasdrop.ui

import io.github.mopedg.nasdrop.core.RemoteEntry
import io.github.mopedg.nasdrop.core.SortOrder
import kotlin.test.Test
import kotlin.test.assertEquals

class SortFilterTest {
    private val day = 86_400_000L
    private val now = 1_800_000_000_000L
    private fun file(name: String, ageDays: Long?, size: Long = 1) =
        RemoteEntry(name, "/d/$name", isDirectory = false, size = size, modifiedMillis = ageDays?.let { now - it * day })
    private fun dir(name: String, ageDays: Long) =
        RemoteEntry(name, "/d/$name", isDirectory = true, size = -1, modifiedMillis = now - ageDays * day)

    private val all = listOf(
        file("b.jpg", 3, size = 10), file("a.pdf", 400, size = 30), file("c.mp4", 20, size = 20),
        file("ohne.jpg", null), dir("Z", 1), dir("A", 50),
    )

    private fun names(l: List<RemoteEntry>) = l.map { it.name }

    @Test
    fun sortsFoldersFirst() {
        assertEquals(listOf("A", "Z", "a.pdf", "b.jpg", "c.mp4", "ohne.jpg"), names(arrange(all, SortOrder.NAME, TypeFilter.ALL, DateFilter.All, now)))
        assertEquals(listOf("Z", "A", "b.jpg", "c.mp4", "a.pdf", "ohne.jpg"), names(arrange(all, SortOrder.NEWEST, TypeFilter.ALL, DateFilter.All, now)))
        assertEquals(listOf("A", "Z", "a.pdf", "c.mp4", "b.jpg", "ohne.jpg"), names(arrange(all, SortOrder.OLDEST, TypeFilter.ALL, DateFilter.All, now)))
        assertEquals(listOf("A", "Z", "a.pdf", "c.mp4", "b.jpg", "ohne.jpg"), names(arrange(all, SortOrder.LARGEST, TypeFilter.ALL, DateFilter.All, now)))
    }

    @Test
    fun filtersFilesButKeepsFolders() {
        assertEquals(listOf("A", "Z", "b.jpg", "ohne.jpg"), names(arrange(all, SortOrder.NAME, TypeFilter.IMAGES, DateFilter.All, now)))
        assertEquals(listOf("A", "Z", "b.jpg", "c.mp4"), names(arrange(all, SortOrder.NAME, TypeFilter.ALL, DateFilter.LastDays(30), now)))
        assertEquals(listOf("A", "Z", "b.jpg"), names(arrange(all, SortOrder.NAME, TypeFilter.IMAGES, DateFilter.LastDays(7), now)))
        val year = yearOf(now - 400 * day)
        assertEquals(listOf("A", "Z", "a.pdf"), names(arrange(all, SortOrder.NAME, TypeFilter.ALL, DateFilter.Year(year), now)))
        val expected = listOf(3L, 20L, 400L).map { yearOf(now - it * day) }.distinct().sortedDescending()
        assertEquals(expected, yearsIn(all))
    }
}
