package app.setcast.data

import java.net.URI

object YouTubeLinks {
    private val ID = Regex("[A-Za-z0-9_-]{11}")
    private val HOSTS = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtube-nocookie.com", "www.youtube-nocookie.com")
    private val PATHS = setOf("live", "embed", "shorts")

    /** The video id, or null when this isn't a link to one YouTube video. */
    fun id(link: String): String? {
        val text = link.trim()
        val uri = runCatching { URI(if ("://" in text) text else "https://$text") }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() !in setOf("http", "https")) return null
        val host = uri.host?.lowercase() ?: return null
        val path = uri.path.orEmpty().trim('/').split('/')
        val id = when {
            host == "youtu.be" -> path.first()
            host !in HOSTS -> null
            path.first() == "watch" -> uri.rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("v=") }?.substring(2)
            path.first() in PATHS -> path.getOrNull(1)
            else -> null
        }
        return id?.takeIf(ID::matches)
    }
}
