package app.setcast.video

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.OrientationEventListener
import kotlin.math.abs

/**
 * How the device is physically held, in degrees from its natural position. Uses the motion sensor
 * so the picture stays upright even when the screen rotation is locked.
 */
class CameraRotation(private val context: Context, private val onChange: () -> Unit) {
    var degrees = 0
        private set
    private var running = false
    private var known = false

    private val listener = object : OrientationEventListener(context) {
        override fun onOrientationChanged(orientation: Int) {
            if (orientation == ORIENTATION_UNKNOWN) return // Lying flat: keep the last answer.
            val next = settle(degrees, orientation)
            if (next != degrees) { degrees = next; onChange() }
        }
    }

    fun start() {
        if (running) return // The sensor only reports changes, so restarting would lose the angle.
        running = true
        if (!known) {
            known = true
            val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
            degrees = (360 - display.rotation * 90) % 360
        }
        listener.enable()
    }

    fun stop() {
        running = false
        listener.disable()
    }

    /** Phone cameras are mounted sideways, many tablet cameras aren't. */
    fun isPortrait(front: Boolean): Boolean {
        val manager = context.getSystemService(CameraManager::class.java)
        val facing = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        val mounted = runCatching {
            manager.cameraIdList.map(manager::getCameraCharacteristics)
                .first { it.get(CameraCharacteristics.LENS_FACING) == facing }
                .get(CameraCharacteristics.SENSOR_ORIENTATION)
        }.getOrNull() ?: 90
        return portrait(mounted, degrees)
    }

    companion object {
        fun portrait(mounted: Int, held: Int) = (mounted + held) % 180 != 0

        /** Turns only once clearly past the halfway point, so a tilted stand doesn't make it flip. */
        fun settle(current: Int, reading: Int): Int {
            val nearest = ((reading + 45) / 90 % 4) * 90
            val off = abs(reading - nearest).let { minOf(it, 360 - it) }
            return if (off <= 30) nearest else current
        }
    }
}
