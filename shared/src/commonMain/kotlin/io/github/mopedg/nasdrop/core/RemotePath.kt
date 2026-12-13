package io.github.mopedg.nasdrop.core

object RemotePath {
    fun join(dir: String, name: String): String = if (dir.endsWith("/")) dir + name else "$dir/$name"

    fun parent(path: String): String? {
        val trimmed = path.trimEnd('/')
        if (trimmed.isEmpty()) return null
        val i = trimmed.lastIndexOf('/')
        return if (i <= 0) "/" else trimmed.substring(0, i)
    }

    fun name(path: String): String = path.trimEnd('/').substringAfterLast('/')

    /** "/a/b" -> [("a", "/a"), ("b", "/a/b")] */
    fun segments(path: String): List<Pair<String, String>> {
        val parts = path.split('/').filter { it.isNotEmpty() }
        return parts.mapIndexed { i, part -> part to "/" + parts.subList(0, i + 1).joinToString("/") }
    }

    /** "foto.jpg" -> "foto (1).jpg" if "foto.jpg" is taken. */
    fun uniqueName(name: String, taken: Set<String>): String {
        if (name !in taken) return name
        val dot = name.lastIndexOf('.')
        val (base, ext) = if (dot > 0) name.substring(0, dot) to name.substring(dot) else name to ""
        var n = 1
        while ("$base ($n)$ext" in taken) n++
        return "$base ($n)$ext"
    }
}

/** Accepts what people paste: "ftp://abc.myfritz.net:50021/", " abc.myfritz.net " ... */
fun parseHostInput(input: String): Pair<String, Int?> {
    var s = input.trim()
    s = s.substringAfter("://", s)
    s = s.substringBefore('/')
    s = s.substringAfter('@')
    val portMatch = Regex("^(.*):(\\d{1,5})$").find(s)
    return if (portMatch != null) {
        portMatch.groupValues[1] to portMatch.groupValues[2].toInt()
    } else {
        s to null
    }
}
