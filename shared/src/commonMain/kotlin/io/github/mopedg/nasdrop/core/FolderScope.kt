package io.github.mopedg.nasdrop.core

/**
 * Limits browsing to the folders the user picked for a connection.
 *
 * - no folders picked: the whole drive is visible, home is "/"
 * - one folder: that folder is home, nothing above it is shown
 * - several folders: home is a virtual list of exactly these folders (path "/")
 *
 * This only changes what the app shows. Real access rights are set per user in the FritzBox.
 */
class FolderScope(folders: List<String>) {
    /** Picked folders; a folder inside another picked folder is dropped, "/" means everything. */
    val folders: List<String> = folders.map(::normalize).distinct().let { all ->
        if ("/" in all) {
            emptyList()
        } else {
            all.filter { f -> all.none { other -> f.startsWith("$other/") } }
                .sortedWith(String.CASE_INSENSITIVE_ORDER)
        }
    }

    val isRestricted get() = folders.isNotEmpty()

    val home: String get() = if (folders.size == 1) folders[0] else "/"

    /** Home with several folders: lists the picked folders, holds no files itself. */
    fun isVirtualRoot(path: String) = folders.size > 1 && normalize(path) == "/"

    fun contains(path: String): Boolean {
        val p = normalize(path)
        return !isRestricted || isVirtualRoot(p) || rootOf(p) != null
    }

    fun parent(path: String): String? {
        val p = normalize(path)
        if (!isRestricted) return RemotePath.parent(p)
        if (p == home || isVirtualRoot(p)) return null
        if (p in folders) return "/"
        return RemotePath.parent(p)
    }

    /** Clickable path segments below home, e.g. "Dokumente › Rechnungen". */
    fun crumbs(path: String): List<Pair<String, String>> {
        val p = normalize(path)
        if (!isRestricted) return RemotePath.segments(p)
        val root = rootOf(p) ?: return emptyList()
        val below = RemotePath.segments(p).drop(RemotePath.segments(root).size)
        return if (folders.size == 1) below else listOf(RemotePath.name(root) to root) + below
    }

    /** Entries shown on the virtual home screen. */
    fun virtualEntries(): List<RemoteEntry> = folders.map {
        RemoteEntry(name = RemotePath.name(it), path = it, isDirectory = true, size = -1, modifiedMillis = null)
    }

    /** Where to start: the last opened folder if it is still visible, otherwise home. */
    fun startPath(last: String?): String = last?.takeIf { contains(it) }?.let(::normalize) ?: home

    private fun rootOf(path: String): String? =
        folders.filter { path == it || path.startsWith("$it/") }.maxByOrNull { it.length }

    companion object {
        fun normalize(path: String): String {
            val parts = path.split('/').filter { it.isNotEmpty() }
            return "/" + parts.joinToString("/")
        }
    }
}
