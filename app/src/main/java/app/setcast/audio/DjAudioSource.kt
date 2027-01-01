package app.setcast.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Process
import app.setcast.data.INPUT_APP
import app.setcast.data.INPUT_MIC
import com.pedro.common.TimeUtils
import com.pedro.encoder.Frame
import com.pedro.encoder.input.audio.GetMicrophoneData
import com.pedro.encoder.input.sources.audio.AudioSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.concurrent.thread

enum class InputStatus { OFF, OK, NO_PERMISSION, NEEDS_CONSENT, DISCONNECTED, FAILED }

data class InputConfig(val key: String = INPUT_MIC, val channelOffset: Int = 0)

/**
 * Captures DJ audio with no voice processing. It can run without a stream so levels can be set
 * first, and it sends silence whenever the input is missing so the stream never stalls.
 */
class DjAudioSource(private val context: Context, private val devices: AudioDevices) : AudioSource() {
    private val lock = Any()
    @Volatile private var consumer: GetMicrophoneData? = null
    @Volatile private var monitoring = false
    @Volatile private var config = InputConfig()
    @Volatile private var generation = 0
    @Volatile private var worker: Thread? = null

    @Volatile var gain = 1f
    @Volatile var limiterOn = true
    @Volatile var muted = false
    @Volatile var projection: MediaProjection? = null
        set(value) { field = value; generation++ }

    private val _levels = MutableStateFlow(Levels())
    val levels: StateFlow<Levels> = _levels
    private val _status = MutableStateFlow(InputStatus.OFF)
    val status: StateFlow<InputStatus> = _status
    /** Seconds of digital silence from a working input. Blocked apps deliver exact zeros. */
    private val _silentSeconds = MutableStateFlow(0)
    val silentSeconds: StateFlow<Int> = _silentSeconds

    fun configure(next: InputConfig) {
        if (next == config) return
        config = next
        generation++
    }

    /** Reopens the input, for example after a permission is granted. */
    fun refresh() { generation++ }

    fun setMonitoring(on: Boolean) { monitoring = on; ensureWorker() }

    override fun create(sampleRate: Int, isStereo: Boolean, echoCanceler: Boolean, noiseSuppressor: Boolean) =
        sampleRate == RATE && isStereo

    override fun start(getMicrophoneData: GetMicrophoneData) { consumer = getMicrophoneData; ensureWorker() }
    override fun stop() { consumer = null }
    override fun isRunning(): Boolean = consumer != null
    override fun release() { consumer = null }

    private fun needed() = monitoring || consumer != null

    private fun ensureWorker() = synchronized(lock) {
        if (needed() && worker == null) worker = thread(name = "dj-audio") { run() }
    }

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val out = Output()
        while (true) {
            synchronized(lock) {
                if (!needed()) {
                    worker = null
                    _status.value = InputStatus.OFF
                    _levels.value = Levels()
                    return
                }
            }
            val gen = generation
            val input = open(config)
            if (input == null) {
                out.silence(1_000) { gen == generation && needed() }
                continue
            }
            try {
                capture(input, gen, out)
            } catch (_: Exception) {
                _status.value = InputStatus.FAILED
                out.silence(1_000) { gen == generation && needed() }
            } finally {
                runCatching { input.record.stop() }
                input.record.release()
            }
        }
    }

    private class Input(val record: AudioRecord, val channels: Int, val float: Boolean, val device: AudioDeviceInfo?)

    private fun capture(input: Input, gen: Int, out: Output) {
        val offset = config.channelOffset
        input.record.startRecording()
        check(input.record.recordingState == AudioRecord.RECORDSTATE_RECORDING)
        val raw = FloatArray(BLOCK * input.channels)
        val shorts = if (input.float) null else ShortArray(raw.size)
        val stereo = FloatArray(BLOCK * 2)
        var blocks = 0
        var zeroBlocks = 0
        while (gen == generation && needed()) {
            val n = if (shorts == null) input.record.read(raw, 0, raw.size, AudioRecord.READ_BLOCKING)
            else input.record.read(shorts, 0, shorts.size).also { for (i in 0 until it) raw[i] = shorts[i] / 32768f }
            if (n <= 0) {
                _status.value = InputStatus.DISCONNECTED
                out.silence(500) { gen == generation && needed() }
                return
            }
            // Android reroutes to the built-in mic when a device is unplugged. Never put that on air.
            val routed = input.device?.let { input.record.routedDevice }
            if (routed != null && routed.id != input.device.id) {
                _status.value = InputStatus.DISCONNECTED
                out.silence(500) { gen == generation && needed() }
                return
            }
            val frames = n / input.channels
            zeroBlocks = if ((0 until n).all { raw[it] == 0f }) zeroBlocks + 1 else 0
            _silentSeconds.value = zeroBlocks * BLOCK / RATE
            if (blocks++ == 0) _status.value = InputStatus.OK
            extractStereo(raw, frames, input.channels, offset, stereo)
            out.emit(stereo, frames)
        }
    }

    @SuppressLint("MissingPermission")
    private fun open(cfg: InputConfig): Input? {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            _status.value = InputStatus.NO_PERMISSION
            return null
        }
        val capture = if (cfg.key == INPUT_APP) {
            val p = projection ?: run { _status.value = InputStatus.NEEDS_CONSENT; return null }
            AudioPlaybackCaptureConfiguration.Builder(p)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
        } else null
        val device = if (capture == null) devices.find(cfg.key) else null
        if (capture == null && device == null && cfg.key != INPUT_MIC) {
            _status.value = InputStatus.DISCONNECTED
            return null
        }
        val most = device?.channelCounts?.maxOrNull() ?: 2
        val layouts = buildList {
            if (most > 2) add(most)
            add(2)
            add(1)
        }
        for (float in listOf(true, false)) for (channels in layouts) {
            build(float, channels, capture, device)?.let {
                return Input(it, channels, float, device.takeIf { cfg.key != INPUT_MIC })
            }
        }
        _status.value = InputStatus.FAILED
        return null
    }

    @SuppressLint("MissingPermission")
    private fun build(
        float: Boolean, channels: Int, capture: AudioPlaybackCaptureConfiguration?, device: AudioDeviceInfo?,
    ): AudioRecord? = runCatching {
        val encoding = if (float) AudioFormat.ENCODING_PCM_FLOAT else AudioFormat.ENCODING_PCM_16BIT
        val format = AudioFormat.Builder().setEncoding(encoding).setSampleRate(RATE).apply {
            when (channels) {
                1 -> setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                2 -> setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                else -> setChannelIndexMask((1 shl channels) - 1)
            }
        }.build()
        val frameBytes = channels * if (float) 4 else 2
        val builder = AudioRecord.Builder().setAudioFormat(format)
            .setBufferSizeInBytes(BLOCK * frameBytes * 8) // about 170 ms of headroom
        if (capture != null) builder.setAudioPlaybackCaptureConfig(capture)
        else builder.setAudioSource(
            if (devices.supportsUnprocessed()) MediaRecorder.AudioSource.UNPROCESSED
            else MediaRecorder.AudioSource.VOICE_RECOGNITION
        )
        val record = builder.build()
        if (record.state != AudioRecord.STATE_INITIALIZED || (device != null && !record.setPreferredDevice(device))) {
            record.release()
            null
        } else record
    }.getOrNull()

    /** Gain, limiter, metering and hand-off to the encoder. */
    private inner class Output {
        private val limiter = Limiter(RATE)
        private val clock = AudioClock(RATE)
        private val quiet = FloatArray(BLOCK * 2)
        private var meterBlocks = 0
        private var held = Levels()

        fun emit(stereo: FloatArray, frames: Int) {
            val g = if (muted) 0f else gain
            for (i in 0 until frames * 2) stereo[i] *= g
            val m = measure(stereo, frames)
            held = Levels(
                maxOf(held.peakL, m.peakL), maxOf(held.peakR, m.peakR), m.rmsL, m.rmsR, held.clipped || m.clipped,
            )
            if (++meterBlocks >= 2) { _levels.value = held; held = Levels(); meterBlocks = 0 }
            if (limiterOn) limiter.process(stereo, frames)
            val pts = clock.next(frames, TimeUtils.getCurrentTimeMicro())
            consumer?.let {
                val pcm = ByteArray(frames * 4)
                toPcm16(stereo, frames * 2, pcm)
                it.inputPCMData(Frame(pcm, 0, pcm.size, pts))
            }
        }

        fun silence(ms: Int, keepGoing: () -> Boolean) {
            _silentSeconds.value = 0
            val start = System.nanoTime()
            for (i in 1..(ms * RATE / 1000 / BLOCK)) {
                if (!keepGoing()) return
                quiet.fill(0f)
                emit(quiet, BLOCK)
                val wait = start + i * BLOCK * 1_000_000_000L / RATE - System.nanoTime()
                if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt())
            }
        }
    }

    companion object {
        const val RATE = 48_000
        const val BLOCK = 1024
    }
}
