package app.setcast.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.net.Uri
import android.text.TextPaint
import android.text.TextUtils
import android.view.Surface
import app.setcast.data.Overlay
import app.setcast.data.OverlayPosition
import com.herohan.uvcapp.CameraHelper
import com.herohan.uvcapp.ICameraHelper
import com.pedro.encoder.input.sources.OrientationConfig
import com.pedro.encoder.input.sources.OrientationForced
import com.pedro.encoder.input.sources.video.VideoSource
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.max

/** Shows one still image. Always landscape, whichever way the device is held. */
class ArtworkSource(private val render: (Int, Int) -> Bitmap) : VideoSource() {
    @Volatile private var worker: Thread? = null

    override fun create(width: Int, height: Int, fps: Int, rotation: Int) = true

    override fun start(surfaceTexture: SurfaceTexture) {
        this.surfaceTexture = surfaceTexture
        if (isRunning()) return
        surfaceTexture.setDefaultBufferSize(width, height)
        val surface = Surface(surfaceTexture)
        val bitmap = render(width, height)
        worker = thread(name = "artwork") {
            val frame = 1_000_000_000L / fps.coerceAtLeast(1)
            var next = System.nanoTime()
            try {
                while (worker === Thread.currentThread()) {
                    runCatching {
                        // Not lockHardwareCanvas: Android aborts the app if the last source, such as YouTube's
                        // display, still holds the surface. This throws instead, and the next frame tries again.
                        val canvas = surface.lockCanvas(null)
                        try { canvas.drawBitmap(bitmap, 0f, 0f, null) } finally { surface.unlockCanvasAndPost(canvas) }
                    }
                    next = max(next + frame, System.nanoTime() - frame)
                    val wait = next - System.nanoTime()
                    if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt())
                }
            } catch (_: InterruptedException) {
            } finally {
                surface.release()
            }
        }
    }

    override fun stop() {
        val t = worker ?: return
        worker = null
        t.interrupt()
        t.join(500)
    }

    override fun release() = Unit
    override fun isRunning() = worker != null
    override fun getOrientationConfig() = OrientationConfig(forced = OrientationForced.LANDSCAPE)
}

fun UsbDevice.isVideo(): Boolean =
    (0 until interfaceCount).any { getInterface(it).interfaceClass == UsbConstants.USB_CLASS_VIDEO }

/** UVC webcam. Ignores USB devices without video so a connected mixer is left alone. */
class UsbCameraSource(private val onProblem: (String?) -> Unit) : VideoSource() {
    private var helper: ICameraHelper? = null
    private var surface: Surface? = null
    private var active: UsbDevice? = null

    override fun create(width: Int, height: Int, fps: Int, rotation: Int) = true

    override fun start(surfaceTexture: SurfaceTexture) {
        this.surfaceTexture = surfaceTexture
        if (isRunning()) return
        surface = Surface(surfaceTexture)
        helper = CameraHelper().apply { setStateCallback(callback) }
        onProblem("Waiting for a USB camera")
    }

    override fun stop() {
        surface?.let { s -> runCatching { helper?.removeSurface(s) } }
        runCatching { helper?.release() }
        helper = null
        active = null
        surface?.release()
        surface = null
    }

    override fun release() = Unit
    override fun isRunning() = helper != null
    override fun getOrientationConfig() = OrientationConfig(forced = OrientationForced.LANDSCAPE)

    private val callback = object : ICameraHelper.StateCallback {
        override fun onAttach(device: UsbDevice) {
            if (active == null && device.isVideo()) { active = device; helper?.selectDevice(device) }
        }
        override fun onDeviceOpen(device: UsbDevice, isFirstOpen: Boolean) { helper?.openCamera() }
        override fun onCameraOpen(device: UsbDevice) {
            val h = helper ?: return
            h.supportedSizeList?.minByOrNull { abs(it.width - width) + abs(it.height - height) }?.let {
                h.previewSize = it
                surfaceTexture?.setDefaultBufferSize(it.width, it.height)
            }
            h.startPreview()
            surface?.let { h.addSurface(it, false) }
            onProblem(null)
        }
        override fun onCameraClose(device: UsbDevice) { surface?.let { helper?.removeSurface(it) } }
        override fun onDeviceClose(device: UsbDevice) = Unit
        override fun onDetach(device: UsbDevice) {
            if (device == active) { active = null; onProblem("USB camera unplugged") }
        }
        override fun onCancel(device: UsbDevice) { active = null; onProblem("USB camera permission was refused") }
    }
}

object Artwork {
    /** Fills the frame with the user's image, or a plain titled card when none is set. */
    fun render(path: String?, title: String, width: Int, height: Int): Bitmap {
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val image = path?.let { BitmapFactory.decodeFile(it) }
        if (image != null) {
            val scale = max(width / image.width.toFloat(), height / image.height.toFloat())
            val w = image.width * scale; val h = image.height * scale
            canvas.drawBitmap(
                image, null, RectF((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2),
                Paint(Paint.FILTER_BITMAP_FLAG),
            )
            return out
        }
        canvas.drawColor(Color.rgb(20, 21, 24))
        val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, height * .25f, 0f, height * .75f, Color.rgb(255, 181, 71), Color.rgb(196, 92, 40), Shader.TileMode.CLAMP)
        }
        val count = 48
        val step = width / count.toFloat()
        for (i in 0 until count) {
            val h = height * (.06f + .3f * abs(kotlin.math.sin(i * .55f) * kotlin.math.cos(i * .21f)))
            canvas.drawRoundRect(i * step + step * .25f, height / 2f - h / 2, i * step + step * .75f, height / 2f + h / 2, step, step, bar)
        }
        if (title.isNotBlank()) {
            val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE; textSize = height * .07f; textAlign = Paint.Align.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
            canvas.drawText(TextUtils.ellipsize(title, text, width * .85f, TextUtils.TruncateAt.END).toString(), width / 2f, height * .84f, text)
        }
        return out
    }

    /** Transparent full-frame layer holding the logo and text. */
    fun overlay(o: Overlay, width: Int, height: Int): Bitmap {
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val margin = height * .045f
        val maxText = width * .55f
        fun paint(size: Float, weight: String) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = height * size
            typeface = Typeface.create(weight, Typeface.NORMAL)
            setShadowLayer(height * .008f, 0f, height * .002f, Color.argb(200, 0, 0, 0))
        }
        val lines = listOf(o.title to paint(.055f, "sans-serif-medium"), o.subtitle to paint(.036f, "sans-serif"))
            .filter { it.first.isNotBlank() }
            .map { (t, p) -> TextUtils.ellipsize(t, p, maxText, TextUtils.TruncateAt.END).toString() to p }
        val logo = o.logoPath?.let { BitmapFactory.decodeFile(it) }
        val logoH = if (logo != null) height * .13f else 0f
        val logoW = if (logo != null) (logoH * logo.width / logo.height).coerceAtMost(width * .3f) else 0f
        val gap = if (logo != null && lines.isNotEmpty()) margin * .5f else 0f
        val textH = lines.sumOf { it.second.fontSpacing.toDouble() }.toFloat()
        val textW = lines.maxOfOrNull { it.second.measureText(it.first) } ?: 0f
        val blockW = logoW + gap + textW
        val blockH = max(logoH, textH)
        val left = when (o.position) {
            OverlayPosition.TOP_LEFT, OverlayPosition.BOTTOM_LEFT -> margin
            else -> width - margin - blockW
        }
        val top = when (o.position) {
            OverlayPosition.TOP_LEFT, OverlayPosition.TOP_RIGHT -> margin
            else -> height - margin - blockH
        }
        if (logo != null) {
            val h = logoW * logo.height / logo.width
            val y = top + (blockH - h) / 2
            canvas.drawBitmap(logo, null, RectF(left, y, left + logoW, y + h), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        var y = top + (blockH - textH) / 2
        for ((text, p) in lines) {
            canvas.drawText(text, left + logoW + gap, y - p.fontMetrics.ascent, p)
            y += p.fontSpacing
        }
        return out
    }

    /** Copies a picked image into app storage, scaled down, so it survives reboots. */
    fun import(context: Context, uri: Uri, name: String): String? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, Rect(), bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1920) sample *= 2
        val bitmap = context.contentResolver.openInputStream(uri).use {
            BitmapFactory.decodeStream(it, Rect(), BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val file = File(context.filesDir, "$name-${System.currentTimeMillis()}.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        context.filesDir.listFiles { f -> f.name.startsWith("$name-") && f != file }?.forEach { it.delete() }
        file.path
    }.getOrNull()
}
