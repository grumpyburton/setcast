package app.setcast.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import app.setcast.data.INPUT_APP
import app.setcast.data.INPUT_MIC
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class InputDevice(val key: String, val name: String, val isUsb: Boolean, val channels: Int)

class AudioDevices(context: Context) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val state = MutableStateFlow(list())
    val inputs: StateFlow<List<InputDevice>> = state

    init {
        manager.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) { state.value = list() }
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) { state.value = list() }
        }, Handler(Looper.getMainLooper()))
    }

    fun find(key: String): AudioDeviceInfo? =
        manager.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { keyOf(it) == key }

    fun supportsUnprocessed(): Boolean =
        manager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"

    private fun list(): List<InputDevice> =
        manager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .filter { it.type in EXTERNAL }
            .map { InputDevice(keyOf(it), label(it), it.type in USB, it.channelCounts.maxOrNull() ?: 2) }
            .distinctBy { it.key } +
            InputDevice(INPUT_MIC, "Built-in mic", false, 2) +
            InputDevice(INPUT_APP, "Another app", false, 2)

    private fun keyOf(d: AudioDeviceInfo) =
        if (d.type == AudioDeviceInfo.TYPE_BUILTIN_MIC) INPUT_MIC else "${d.type}:${d.productName}"

    private fun label(d: AudioDeviceInfo) = when (d.type) {
        in USB -> d.productName.toString().ifBlank { "USB audio" }
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired headset"
        else -> "Line in"
    }

    private companion object {
        val USB = setOf(AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY)
        val EXTERNAL = USB + setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL,
        )
    }
}
