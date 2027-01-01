package app.setcast.data

import kotlinx.serialization.Serializable

const val MIXCLOUD_ID = "mixcloud"
const val MIXCLOUD_URL = "rtmp://rtmp.mixcloud.com/broadcast"
/** WebcamSydney's live view of Sydney Harbour. */
const val DEFAULT_YOUTUBE_LINK = "https://www.youtube.com/watch?v=5uZa3-RMFos"

@Serializable
data class ServerProfile(
    val id: String,
    val name: String,
    val url: String,
    val username: String = "",
    val enabled: Boolean = false,
)

@Serializable
enum class VideoPreset(val label: String, val width: Int, val height: Int, val fps: Int, val kbps: Int) {
    LOW("Data saver · 480p", 854, 480, 30, 1000),
    STANDARD("Mixcloud · 720p", 1280, 720, 30, 2500),
    HIGH("High · 720p", 1280, 720, 30, 3000),
    FULL("Full HD · 1080p", 1920, 1080, 30, 4500),
}

@Serializable
enum class VideoKind(val label: String) {
    ARTWORK("Artwork"), CAMERA("Camera"), USB_CAMERA("USB camera"), YOUTUBE("YouTube");

    val usesCamera get() = this == CAMERA || this == USB_CAMERA
}

@Serializable
enum class OverlayPosition(val label: String) {
    TOP_LEFT("Top left"), TOP_RIGHT("Top right"), BOTTOM_LEFT("Bottom left"), BOTTOM_RIGHT("Bottom right")
}

@Serializable
data class Overlay(
    val enabled: Boolean = false,
    val title: String = "",
    val subtitle: String = "",
    val logoPath: String? = null,
    val position: OverlayPosition = OverlayPosition.BOTTOM_LEFT,
)

/** Stable input keys. Real devices use "type:product name" because Android ids change on replug. */
const val INPUT_MIC = "mic"
const val INPUT_APP = "app"

@Serializable
data class Settings(
    val onboarded: Boolean = false,
    val servers: List<ServerProfile> =
        listOf(ServerProfile(MIXCLOUD_ID, "Mixcloud", MIXCLOUD_URL, enabled = true)),
    val primaryId: String = MIXCLOUD_ID,
    val preset: VideoPreset = VideoPreset.STANDARD,
    val audioKbps: Int = 320,
    val adaptiveBitrate: Boolean = true,
    val recordWhileLive: Boolean = true,
    val videoKind: VideoKind = VideoKind.ARTWORK,
    val artworkPath: String? = null,
    val youtubeLink: String = DEFAULT_YOUTUBE_LINK,
    val overlay: Overlay = Overlay(),
    val inputKey: String = INPUT_MIC,
    /** First channel of the stereo pair, zero based. */
    val channelOffset: Int = 0,
    val gainDb: Float = 0f,
    val limiter: Boolean = true,
)

@Serializable
data class Track(val offsetMs: Long, val name: String)

@Serializable
data class SetEntry(
    val id: String,
    val title: String,
    val startedAt: Long,
    val endedAt: Long? = null,
    val tracks: List<Track> = emptyList(),
    val recordings: List<String> = emptyList(),
)
