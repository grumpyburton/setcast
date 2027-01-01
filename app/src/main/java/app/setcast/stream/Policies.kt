package app.setcast.stream

object ReconnectPolicy {
    /** Before the first successful connection a bad key looks like a dropped socket, so give up early. */
    const val MAX_FIRST_ATTEMPTS = 4

    fun delayMs(attempt: Int): Long = (2_000L shl (attempt - 1).coerceIn(0, 4)).coerceAtMost(30_000L)

    fun shouldRetry(reason: String, everConnected: Boolean, attempt: Int): Boolean {
        if (reason.contains("malformed", ignoreCase = true)) return false
        // After a drop, servers often still hold the old session and answer BadName. Keep trying.
        if (everConnected) return true
        val rejected = listOf("BadName", "Connect.Rejected", "Publish.Failed").any { reason.contains(it) }
        return !rejected && attempt <= MAX_FIRST_ATTEMPTS
    }

    fun describe(reason: String): String = when {
        reason.contains("BadName") -> "Stream key refused, or already in use"
        reason.contains("Rejected") || reason.contains("Publish.Failed") -> "The server refused the stream"
        reason.contains("malformed", true) -> "Server address isn't valid"
        reason.contains("UnknownHost", true) || reason.contains("resolve host", true) -> "Can't find the server. Check your internet connection"
        reason.contains("timeout", true) || reason.contains("timed out", true) -> "The server didn't respond"
        reason.contains("refused", true) -> "Nothing is accepting streams at that address"
        reason.contains("Certificate", true) || reason.contains("SSL", true) -> "Secure connection failed"
        else -> "Connection lost"
    }
}

/** Audio keeps its full bitrate. Only video gives way when the network can't keep up. */
data class BitrateBudget(val videoBps: Int, val audioBps: Int) {
    private val floorVideo = minOf(videoBps, 250_000)
    val total: Int get() = videoBps + audioBps
    val minimum: Int get() = floorVideo + audioBps
    /** RootEncoder announces both rates as 0, which leaves servers to guess. Values are in kbps. */
    fun metadata(): Map<String, Any> = mapOf("audiodatarate" to audioBps / 1000.0, "videodatarate" to videoBps / 1000.0)
    fun videoFor(totalBps: Int): Int = (totalBps - audioBps).coerceIn(floorVideo, videoBps)
}

/** Keeps one encoder running while at least one destination needs it. */
class Fanout<C : Any>(
    private val startEncoder: () -> Unit,
    private val stopEncoder: () -> Unit,
    private val connect: (C) -> Unit,
    private val disconnect: (C) -> Unit,
) {
    private val map = java.util.concurrent.ConcurrentHashMap<String, C>()
    val clients: Collection<C> get() = map.values
    operator fun get(id: String): C? = map[id]

    fun add(id: String, client: C) {
        check(!map.containsKey(id)) { "Already streaming to this server" }
        val first = map.isEmpty()
        map[id] = client
        if (first) {
            try { startEncoder() } catch (e: Exception) { map.remove(id); throw e }
        }
        connect(client)
    }

    fun remove(id: String) {
        val client = map.remove(id) ?: return
        disconnect(client)
        if (map.isEmpty()) stopEncoder()
    }

    fun clear() = map.keys.toList().forEach(::remove)
}

/**
 * When a server's send queue backs up, skip video until it drains so the rest of the queue is free for audio.
 * Video resumes at a keyframe because anything earlier would show as a broken picture.
 */
class VideoGate {
    private var skipping = false
    @Volatile var skipped = 0L
        private set

    fun allow(queuedFrames: Int, keyframe: Boolean): Boolean {
        if (queuedFrames >= SKIP_AT) skipping = true
        else if (skipping && keyframe && queuedFrames <= RESUME_AT) skipping = false
        if (skipping) skipped++
        return !skipping
    }

    companion object {
        /** About two seconds of audio and video. */
        const val SKIP_AT = 160
        const val RESUME_AT = 40
        /** A slow connection can block for many seconds. This leaves room for about a minute of audio. */
        const val QUEUE_FRAMES = 3_000
    }
}
