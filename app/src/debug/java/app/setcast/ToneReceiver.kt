package app.setcast

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.sin

/** Plays 1000 Hz left and 440 Hz right: adb shell am broadcast -n app.setcast/.ToneReceiver --ei seconds 30 --ef level 0.5 */
class ToneReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val seconds = intent.getIntExtra("seconds", 30)
        val level = intent.getFloatExtra("level", .5f)
        thread {
            val rate = 48_000
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                .setAudioFormat(
                    AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
                ).build()
            track.play()
            val block = FloatArray(4800 * 2)
            for (b in 0 until seconds * 10) {
                for (i in 0 until 4800) {
                    val t = (b * 4800L + i) / rate.toDouble()
                    block[i * 2] = (level * sin(2 * PI * 1000 * t)).toFloat()
                    block[i * 2 + 1] = (level * sin(2 * PI * 440 * t)).toFloat()
                }
                track.write(block, 0, block.size, AudioTrack.WRITE_BLOCKING)
            }
            track.release()
        }
    }
}
