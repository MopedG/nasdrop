package io.github.mopedg.nasdrop.ui

import io.github.mopedg.nasdrop.core.DownloadTarget
import io.github.mopedg.nasdrop.core.PlatformServices
import io.github.mopedg.nasdrop.core.RemoteEntry
import io.github.mopedg.nasdrop.core.SecureStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Starts the app state like the apps do, with a saved connection (not reachable). */
class AppStateTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dir: File = Files.createTempDirectory("nasdrop-test").toFile()

    @AfterTest
    fun tearDown() {
        scope.cancel()
        dir.deleteRecursively()
    }

    private fun services(saved: String?) = object : PlatformServices {
        override val secureStorage = object : SecureStorage {
            override fun load() = saved
            override fun save(data: String) = Unit
        }
        override val cacheDir = dir
        override fun createDownloadTarget(fileName: String): DownloadTarget = error("not used")
        override fun openLocalFile(file: File, displayName: String) = Unit
    }

    private val saved = """
        {"connections":[{"id":"a","name":"Box","host":"127.0.0.1","port":1,"username":"u","password":"p",
        "visibleFolders":["/Platte/Bilder","/Platte/Dokumente"]}],"selectedId":"a"}
    """.trimIndent()

    @Test
    fun startsWithASavedConnection() {
        val state = AppState(services(saved), scope)
        assertEquals(Screen.Browser, state.screen)
        assertTrue(state.selection.isEmpty())
    }

    @Test
    fun startsWithoutConnections() {
        val state = AppState(services(null), scope)
        assertTrue(state.screen is Screen.Setup)
    }

    @Test
    fun pickedFoldersCanBeSelectedAndBackEndsSelection() {
        val state = AppState(services(saved), scope)
        // The start screen lists the picked folders; they can be renamed, moved and deleted too.
        val picked = RemoteEntry("Bilder", "/Platte/Bilder", isDirectory = true, size = -1, modifiedMillis = null)
        assertTrue(state.isPicked(picked))
        state.toggleSelection(picked)
        assertEquals(setOf(picked.path), state.selection)

        val file = RemoteEntry("a.jpg", "/Platte/Bilder/a.jpg", isDirectory = false, size = 1, modifiedMillis = null)
        state.toggleSelection(file)
        assertEquals(setOf(picked.path, file.path), state.selection)
        assertTrue(state.navigateBack())
        assertTrue(state.selection.isEmpty())
    }
}
