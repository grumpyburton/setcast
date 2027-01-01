package app.setcast.stream

import android.content.Context
import android.media.MediaCodec
import com.pedro.common.AudioCodec
import com.pedro.common.ConnectChecker
import com.pedro.common.VideoCodec
import com.pedro.encoder.input.sources.audio.AudioSource
import com.pedro.encoder.input.sources.video.VideoSource
import com.pedro.library.base.StreamBase
import com.pedro.library.util.streamclient.StreamBaseClient
import com.pedro.rtmp.rtmp.RtmpClient
import com.pedro.library.view.GlStreamInterface
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

/** Encodes once and sends the result to any number of RTMP servers. */
class FanoutStream(context: Context, video: VideoSource, audio: AudioSource, private val budget: BitrateBudget) : StreamBase(context, video, audio) {
    private class Parameters(val sps: ByteBuffer, val pps: ByteBuffer?, val vps: ByteBuffer?)
    private class Link(val client: RtmpClient, val url: String) { val gate = VideoGate() }

    @Volatile private var parameters: Parameters? = null
    private var sampleRate = 48_000
    private var stereo = true

    private val fanout = Fanout<Link>(
        startEncoder = { startStream("") },
        stopEncoder = { settle { stopStream() }; parameters = null },
        connect = { link ->
            link.client.connect(link.url)
            requestKeyframe()
        },
        disconnect = { it.client.disconnect() },
    )

    fun connect(id: String, url: String, user: String, password: String, checker: ConnectChecker) {
        val client = RtmpClient(checker).apply {
            tlsHostVerification = true // The library skips this check by default.
            shouldFailOnRead = false
            setAudioInfo(sampleRate, stereo)
            getVideoResolution().let { setVideoResolution(it.width, it.height) }
            setFps(getVideoFps())
            setCustomMetadata(budget.metadata())
            if (user.isNotEmpty()) setAuthorization(user, password)
            setBitrateExponentialFactor(0.4f)
            resizeCache(VideoGate.QUEUE_FRAMES)
        }
        parameters?.let { client.setVideoInfo(it.sps.duplicate(), it.pps?.duplicate(), it.vps?.duplicate()) }
        fanout.add(id, Link(client, url))
    }

    fun reconnect(id: String, delayMs: Long) { fanout[id]?.client?.reConnect(delayMs) }
    fun disconnect(id: String) = fanout.remove(id)
    fun disconnectAll() = fanout.clear()
    fun droppedFrames(id: String): Long = fanout[id]?.let { it.client.droppedVideoFrames + it.client.droppedAudioFrames + it.gate.skipped } ?: 0

    /** AAC-LC packs 1024 samples into each frame. */
    fun lostAudioMs(id: String): Long = (fanout[id]?.client?.droppedAudioFrames ?: 0) * 1024_000L / sampleRate

    /**
     * The library frees the preview on the caller's thread while its render thread may still be drawing, and
     * waits only 100 ms for that thread to end before a restart frees the same surfaces again. Either can
     * crash the app on a busy phone, so preview changes go through here.
     */
    fun closePreview() {
        if (!isOnPreview) return
        val renderer = renderer()
        if (renderer != null && !renderer.isShutdown)
            runCatching { renderer.submit { getGlInterface().deAttachPreview() }.get(RENDER_WAIT_S, TimeUnit.SECONDS) }
        settle { stopPreview() }
    }

    fun close() {
        closePreview()
        settle { release() }
    }

    fun settle(block: () -> Unit) {
        val renderer = renderer()
        block()
        if (renderer != null && renderer.isShutdown) renderer.awaitTermination(RENDER_WAIT_S, TimeUnit.SECONDS)
    }

    private fun renderer() = RENDERER.get(getGlInterface()) as ExecutorService?

    override fun onAudioInfoImp(sampleRate: Int, isStereo: Boolean) {
        this.sampleRate = sampleRate
        stereo = isStereo
    }

    override fun onVideoInfoImp(sps: ByteBuffer, pps: ByteBuffer?, vps: ByteBuffer?) {
        parameters = Parameters(sps, pps, vps)
        fanout.clients.forEach { it.client.setVideoInfo(sps.duplicate(), pps?.duplicate(), vps?.duplicate()) }
    }

    override fun getVideoDataImp(videoBuffer: ByteBuffer, info: MediaCodec.BufferInfo) {
        val keyframe = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
        fanout.clients.forEach {
            if (it.gate.allow(it.client.getItemsInCache(), keyframe)) it.client.sendVideo(videoBuffer.duplicate(), info)
        }
    }

    override fun getAudioDataImp(audioBuffer: ByteBuffer, info: MediaCodec.BufferInfo) =
        fanout.clients.forEach { it.client.sendAudio(audioBuffer.duplicate(), info) }

    override fun startStreamImp(endPoint: String) = Unit
    override fun stopStreamImp() = Unit
    override fun setVideoCodecImp(codec: VideoCodec) = Unit
    override fun setAudioCodecImp(codec: AudioCodec) = Unit
    override fun getStreamClient(): StreamBaseClient = error("Use the per-server functions")

    companion object {
        private const val RENDER_WAIT_S = 2L

        /** Private in RootEncoder 2.8.2. A unit test and a ProGuard rule guard the name. */
        internal val RENDERER = GlStreamInterface::class.java.getDeclaredField("executor").apply { isAccessible = true }
    }
}
