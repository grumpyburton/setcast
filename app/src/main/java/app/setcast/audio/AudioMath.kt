package app.setcast.audio

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

const val SILENCE_DB = -90f

fun dbToGain(db: Float): Float = 10f.pow(db / 20f)
fun gainToDb(gain: Float): Float = if (gain <= 0.00003f) SILENCE_DB else 20f * log10(gain)

/** Copies one stereo pair out of an interleaved buffer. A missing right channel repeats the left. */
fun extractStereo(input: FloatArray, frames: Int, channels: Int, offset: Int, out: FloatArray) {
    val left = if (offset < channels) offset else 0
    val right = if (left + 1 < channels) left + 1 else left
    for (i in 0 until frames) {
        out[i * 2] = input[i * channels + left]
        out[i * 2 + 1] = input[i * channels + right]
    }
}

fun toPcm16(input: FloatArray, samples: Int, out: ByteArray) {
    for (i in 0 until samples) {
        val v = (input[i] * 32767f).coerceIn(-32768f, 32767f).toInt()
        out[i * 2] = v.toByte()
        out[i * 2 + 1] = (v shr 8).toByte()
    }
}

/** Stereo-linked peak limiter: instant attack, smooth release, never exceeds [ceiling]. */
class Limiter(sampleRate: Int, private val ceiling: Float = dbToGain(-1f), releaseMs: Float = 120f) {
    private val recover = 1f - Math.exp(-1.0 / (sampleRate * releaseMs / 1000.0)).toFloat()
    private var gain = 1f

    fun process(buffer: FloatArray, frames: Int) {
        for (i in 0 until frames) {
            val peak = max(abs(buffer[i * 2]), abs(buffer[i * 2 + 1]))
            gain += (1f - gain) * recover
            if (peak * gain > ceiling) gain = ceiling / peak
            buffer[i * 2] *= gain
            buffer[i * 2 + 1] *= gain
        }
    }
}

data class Levels(
    val peakL: Float = SILENCE_DB,
    val peakR: Float = SILENCE_DB,
    val rmsL: Float = SILENCE_DB,
    val rmsR: Float = SILENCE_DB,
    /** True when the signal before the limiter reached full scale. */
    val clipped: Boolean = false,
)

fun measure(buffer: FloatArray, frames: Int): Levels {
    var pl = 0f; var pr = 0f; var sl = 0.0; var sr = 0.0
    for (i in 0 until frames) {
        val l = buffer[i * 2]; val r = buffer[i * 2 + 1]
        pl = max(pl, abs(l)); pr = max(pr, abs(r))
        sl += l * l; sr += r * r
    }
    val n = max(1, frames)
    return Levels(
        gainToDb(pl), gainToDb(pr),
        gainToDb(sqrt(sl / n).toFloat()), gainToDb(sqrt(sr / n).toFloat()),
        clipped = pl >= 0.999f || pr >= 0.999f,
    )
}

/**
 * Timestamps that advance by sample count but follow the system clock slowly. An audio interface
 * runs on its own crystal, so counting samples alone would drift from the video over a long set.
 */
class AudioClock(private val sampleRate: Int) {
    private var pts = Double.NaN

    /** [nowUs] is when the block finished. Returns the block's start time. */
    fun next(frames: Int, nowUs: Long): Long {
        val duration = frames * 1_000_000.0 / sampleRate
        val measured = nowUs - duration
        val expected = pts
        pts = when {
            expected.isNaN() || measured - expected > SNAP_US -> measured
            expected - measured > SNAP_US -> expected // Never go backwards: hold until the clock catches up.
            else -> expected + (measured - expected) * FOLLOW
        }
        val start = pts
        pts += if (!expected.isNaN() && expected - measured > SNAP_US) duration * 0.5 else duration
        return start.toLong()
    }

    private companion object {
        const val SNAP_US = 250_000.0
        const val FOLLOW = 0.005
    }
}
