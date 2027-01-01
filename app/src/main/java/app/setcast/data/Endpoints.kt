package app.setcast.data

import java.net.URI

object Endpoints {
    /** Returns a message to show, or null when the URL is usable. */
    fun problem(url: String): String? {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return "That isn't a valid address"
        return when {
            uri.scheme?.lowercase() !in setOf("rtmp", "rtmps") -> "Address must start with rtmp:// or rtmps://"
            uri.host.isNullOrEmpty() -> "Address is missing a server name"
            uri.rawUserInfo != null -> "Put the username and password in their own fields"
            uri.path.orEmpty().trim('/').isEmpty() -> "Address needs a path, such as /live"
            else -> null
        }
    }

    fun join(url: String, key: String): String {
        val base = url.trim().trimEnd('/')
        val k = key.trim().trimStart('/')
        return if (k.isEmpty()) base else "$base/$k"
    }

    /** Removes secrets from text that may be displayed. */
    fun redact(text: String, vararg secrets: String?): String =
        secrets.filterNotNull().filter { it.length >= 3 }.fold(text) { acc, s -> acc.replace(s, "•••") }
}
