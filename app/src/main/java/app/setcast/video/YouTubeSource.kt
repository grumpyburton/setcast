package app.setcast.video

import android.annotation.SuppressLint
import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Surface
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.pedro.encoder.input.sources.OrientationConfig
import com.pedro.encoder.input.sources.OrientationForced
import com.pedro.encoder.input.sources.video.VideoSource

/**
 * Plays YouTube's own embedded player, muted, on a private display that draws into the stream.
 * [videoId] must come from YouTubeLinks.id, because it is placed in the page.
 */
class YouTubeSource(
    private val context: Context,
    private val videoId: String,
    private val onProblem: (String?) -> Unit,
) : VideoSource() {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var session: Session? = null

    override fun create(width: Int, height: Int, fps: Int, rotation: Int) = true

    override fun start(surfaceTexture: SurfaceTexture) {
        this.surfaceTexture = surfaceTexture
        if (isRunning()) return
        surfaceTexture.setDefaultBufferSize(width, height)
        val s = Session(Surface(surfaceTexture), width, height)
        session = s
        onMain(s::open)
    }

    override fun stop() {
        val s = session ?: return
        session = null
        onMain(s::close)
    }

    override fun release() = Unit
    override fun isRunning() = session != null
    override fun getOrientationConfig() = OrientationConfig(forced = OrientationForced.LANDSCAPE)

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    /** One run of the player. Used on the main thread only. */
    private inner class Session(private val surface: Surface, private val w: Int, private val h: Int) {
        private var display: VirtualDisplay? = null
        private var window: Presentation? = null
        private var web: WebView? = null
        private var playing = false
        private var gaveUp = false
        private var retryAt = 0L
        private val check = Runnable { watch() }

        fun open() {
            if (session !== this) { surface.release(); return }
            onProblem("Loading YouTube")
            try {
                val d = context.getSystemService(DisplayManager::class.java).createVirtualDisplay(
                    "SetCast YouTube", w, h, DisplayMetrics.DENSITY_DEFAULT, surface,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
                )
                display = d
                window = Presentation(context, d.display, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
                window?.show()
                load()
                watch()
            } catch (_: Exception) {
                giveUp("YouTube can't play on this device. Choose another picture.")
            }
        }

        fun close() {
            main.removeCallbacks(check)
            dropPlayer()
            runCatching { window?.dismiss() }
            window = null
            display?.release()
            display = null
            surface.release()
        }

        private fun dropPlayer() {
            val old = web ?: return
            web = null
            (old.parent as? ViewGroup)?.removeView(old)
            old.destroy()
        }

        @SuppressLint("SetJavaScriptEnabled")
        private fun load() {
            val target = window ?: return
            dropPlayer()
            playing = false
            retryAt = SystemClock.elapsedRealtime() + SLOW_MS
            val view = WebView(target.context)
            web = view
            view.setBackgroundColor(Color.BLACK)
            view.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
                allowFileAccess = false
                allowContentAccess = false
            }
            view.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.isForMainFrame
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    if (web === view) { dropPlayer(); retrySoon() }
                    return true // Otherwise Android closes the whole app, and the set with it.
                }
            }
            // Reachable from YouTube's frame too, so it accepts nothing but numbers.
            view.addJavascriptInterface(Bridge(view), "SetCast")
            target.setContentView(view)
            view.loadDataWithBaseURL(ORIGIN, page(videoId), "text/html", "utf-8", null)
        }

        private fun watch() {
            if (session !== this || gaveUp) return
            if (!playing && SystemClock.elapsedRealtime() >= retryAt) {
                onProblem(RETRYING)
                load()
            }
            main.postDelayed(check, 1_000)
        }

        private fun retrySoon() {
            playing = false
            retryAt = SystemClock.elapsedRealtime() + RETRY_MS
            onProblem(RETRYING)
        }

        private fun giveUp(message: String) {
            gaveUp = true
            onProblem(message)
        }

        private fun onState(state: Int) {
            when (state) {
                PLAYING -> { playing = true; onProblem(null) }
                ENDED -> retrySoon()
                // Buffering and ads can take a while, so give them time before reloading.
                else -> if (playing) { playing = false; retryAt = SystemClock.elapsedRealtime() + SLOW_MS }
            }
        }

        private fun onError(code: Int) = when (code) {
            2, 100 -> giveUp("YouTube can't find this video. Check the link.")
            101, 150 -> giveUp("This video can't be embedded. Try another link.")
            else -> retrySoon()
        }

        private inner class Bridge(private val owner: WebView) {
            private fun post(block: () -> Unit) {
                main.post { if (session === this@Session && web === owner && !gaveUp) block() }
            }
            @JavascriptInterface fun state(value: Int) = post { onState(value) }
            @JavascriptInterface fun error(code: Int) = post { onError(code) }
        }
    }

    private companion object {
        // YouTube refuses players that don't say which site or app they are in.
        const val ORIGIN = "https://app.setcast"
        const val RETRYING = "YouTube stopped. Trying again."
        const val RETRY_MS = 10_000L
        const val SLOW_MS = 45_000L
        const val ENDED = 0
        const val PLAYING = 1

        fun page(id: String) = """
            <!DOCTYPE html><html><head>
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <meta name="referrer" content="strict-origin-when-cross-origin">
            <style>html,body{margin:0;height:100%;background:#000;overflow:hidden}#p{width:100%;height:100%;border:0}</style>
            </head><body><div id="p"></div><script>
            function onYouTubeIframeAPIReady(){
              new YT.Player('p',{width:'100%',height:'100%',videoId:'$id',
                playerVars:{autoplay:1,mute:1,controls:0,playsinline:1,rel:0,disablekb:1,origin:'$ORIGIN'},
                events:{
                  onReady:function(e){e.target.mute();e.target.playVideo()},
                  onStateChange:function(e){SetCast.state(e.data);if(e.data===2)e.target.playVideo()},
                  onError:function(e){SetCast.error(e.data)}
                }})
            }
            </script><script src="https://www.youtube.com/iframe_api" onerror="SetCast.error(-1)"></script></body></html>
        """.trimIndent()
    }
}
