package io.github.mopedg.nasdrop.ui

import io.github.mopedg.nasdrop.core.RemoteEntry
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The last known contents of recently opened folders, also kept on disk. Opening a folder (or the
 * app) shows them at once while the real listing loads in the background.
 */
class ListingCache(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Per connection id: folder path -> entries, most recently used last. */
    private val byConnection = HashMap<String, LinkedHashMap<String, List<RemoteEntry>>>()

    @Volatile
    private var dirty = HashSet<String>()

    fun get(connectionId: String, path: String): List<RemoteEntry>? = synchronized(this) {
        folders(connectionId)[path]
    }

    fun put(connectionId: String, path: String, entries: List<RemoteEntry>) = synchronized(this) {
        val folders = folders(connectionId)
        if (folders[path] == entries) return@synchronized
        if (entries.size > MAX_ENTRIES) folders.remove(path) else folders[path] = entries
        dirty += connectionId
    }

    /** Writes changed folders to disk. Blocking; call from a background thread. */
    fun save() {
        val toWrite = synchronized(this) {
            val ids = dirty
            dirty = HashSet()
            ids.associateWith { HashMap(folders(it)) }
        }
        for ((id, folders) in toWrite) {
            runCatching {
                dir.mkdirs()
                val tmp = File(dir, "$id.json.tmp")
                tmp.writeText(json.encodeToString(folders as Map<String, List<RemoteEntry>>))
                tmp.renameTo(File(dir, "$id.json"))
            }
        }
    }

    private fun folders(connectionId: String): LinkedHashMap<String, List<RemoteEntry>> =
        byConnection.getOrPut(connectionId) {
            val map = object : LinkedHashMap<String, List<RemoteEntry>>(32, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<RemoteEntry>>?) = size > MAX_FOLDERS
            }
            runCatching {
                val file = File(dir, "$connectionId.json")
                if (file.exists()) map.putAll(json.decodeFromString<Map<String, List<RemoteEntry>>>(file.readText()))
            }
            map
        }

    private companion object {
        const val MAX_FOLDERS = 80
        const val MAX_ENTRIES = 5_000
    }
}
