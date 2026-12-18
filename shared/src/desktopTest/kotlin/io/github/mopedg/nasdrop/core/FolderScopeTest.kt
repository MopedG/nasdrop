package io.github.mopedg.nasdrop.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FolderScopeTest {
    @Test
    fun unrestrictedShowsEverything() {
        val s = FolderScope(emptyList())
        assertEquals("/", s.home)
        assertTrue(s.contains("/irgendwas/tief"))
        assertEquals("/a", s.parent("/a/b"))
        assertNull(s.parent("/"))
        assertEquals(listOf("a" to "/a", "b" to "/a/b"), s.crumbs("/a/b"))
    }

    @Test
    fun singleFolderBecomesHome() {
        val s = FolderScope(listOf("/Intenso/Dokumente/"))
        assertEquals("/Intenso/Dokumente", s.home)
        assertFalse(s.isVirtualRoot("/"))
        assertFalse(s.contains("/"))
        assertFalse(s.contains("/Intenso"))
        assertFalse(s.contains("/Intenso/Dokumente2"))
        assertTrue(s.contains("/Intenso/Dokumente/Rechnungen"))
        assertNull(s.parent("/Intenso/Dokumente"))
        assertEquals("/Intenso/Dokumente", s.parent("/Intenso/Dokumente/Rechnungen"))
        assertEquals(emptyList(), s.crumbs("/Intenso/Dokumente"))
        assertEquals(listOf("Rechnungen" to "/Intenso/Dokumente/Rechnungen"), s.crumbs("/Intenso/Dokumente/Rechnungen"))
        assertEquals("/Intenso/Dokumente", s.startPath("/Intenso"))
        assertEquals("/Intenso/Dokumente/Rechnungen", s.startPath("/Intenso/Dokumente/Rechnungen"))
    }

    @Test
    fun severalFoldersGetVirtualHome() {
        val s = FolderScope(listOf("/Intenso/Dokumente", "/Intenso/Bilder", "/Intenso/Dokumente/Alt"))
        assertEquals(listOf("/Intenso/Bilder", "/Intenso/Dokumente"), s.folders)
        assertEquals("/", s.home)
        assertTrue(s.isVirtualRoot("/"))
        assertEquals(listOf("Bilder", "Dokumente"), s.virtualEntries().map { it.name })
        assertEquals("/", s.parent("/Intenso/Bilder"))
        assertFalse(s.contains("/Intenso"))
        assertEquals(
            listOf("Dokumente" to "/Intenso/Dokumente", "Alt" to "/Intenso/Dokumente/Alt"),
            s.crumbs("/Intenso/Dokumente/Alt"),
        )
    }

    @Test
    fun pickingTheTopLevelMeansEverything() {
        assertFalse(FolderScope(listOf("/", "/a")).isRestricted)
    }
}
