package app.setcast.data

object TracklistExport {
    fun time(ms: Long): String {
        val s = ms.coerceAtLeast(0) / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
        else "%02d:%02d".format(s / 60, s % 60)
    }

    fun text(set: SetEntry): String = buildString {
        appendLine(set.title)
        set.tracks.sortedBy { it.offsetMs }.forEachIndexed { i, t ->
            appendLine("${i + 1}. ${time(t.offsetMs)}  ${t.name.ifBlank { "Unknown track" }}")
        }
    }.trimEnd()

    fun cue(set: SetEntry, fileName: String): String = buildString {
        appendLine("TITLE \"${clean(set.title)}\"")
        appendLine("FILE \"${clean(fileName)}\" MP4")
        set.tracks.sortedBy { it.offsetMs }.forEachIndexed { i, t ->
            appendLine("  TRACK %02d AUDIO".format(i + 1))
            val (performer, title) = performerAndTitle(t.name)
            appendLine("    TITLE \"${clean(title)}\"")
            if (performer != null) appendLine("    PERFORMER \"${clean(performer)}\"")
            val frames = t.offsetMs % 1000 * 75 / 1000
            val sec = t.offsetMs / 1000
            appendLine("    INDEX 01 %02d:%02d:%02d".format(sec / 60, sec % 60, frames))
        }
    }.trimEnd()

    private fun performerAndTitle(name: String): Pair<String?, String> {
        val parts = name.split(" - ", limit = 2)
        return if (parts.size == 2) parts[0].trim() to parts[1].trim() else null to name.ifBlank { "Unknown track" }
    }

    private fun clean(s: String) = s.replace('"', '\'').replace('\n', ' ')
}
