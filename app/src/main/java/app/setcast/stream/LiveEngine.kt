package app.setcast.stream

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import app.setcast.audio.AudioDevices
import app.setcast.audio.DjAudioSource
import app.setcast.audio.InputConfig
import app.setcast.audio.InputStatus
import app.setcast.audio.dbToGain
import app.setcast.data.Endpoints
import app.setcast.data.INPUT_APP
import app.setcast.data.INPUT_MIC
import app.setcast.data.JsonStore
import app.setcast.data.SecretStore
import app.setcast.data.SetEntry
import app.setcast.data.Settings
import app.setcast.data.Track
import app.setcast.data.VideoKind
import app.setcast.data.YouTubeLinks
import app.setcast.record.SetRecorder
import app.setcast.video.Artwork
import app.setcast.video.ArtworkSource
import app.setcast.video.CameraRotation
import app.setcast.video.UsbCameraSource
import app.setcast.video.YouTubeSource
import com.pedro.common.ConnectChecker
import com.pedro.common.StreamingStatsReport
import com.pedro.encoder.input.gl.render.filters.`object`.ImageFilterRender
import com.pedro.encoder.input.sources.video.Camera2Source
import com.pedro.encoder.input.sources.video.VideoSource
import com.pedro.library.base.recording.RecordController
import com.pedro.library.util.Mpeg2TsMuxerRecordController
import com.pedro.library.util.QueueAwareBitrateAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.UUID

enum class LinkStatus { CONNECTING, LIVE, RETRYING, FAILED }

data class ServerState(
    val id: String,
    val name: String,
    val status: LinkStatus = LinkStatus.CONNECTING,
    val message: String? = null,
    val attempt: Int = 0,
    val everConnected: Boolean = false,
    val bitrate: Long = 0,
    val dropped: Long = 0,
    val lostAudioMs: Long = 0,
    /** elapsedRealtime of the next attempt while retrying. */
    val retryAt: Long = 0,
)

data class LiveState(
    val live: Boolean = false,
    val servers: List<ServerState> = emptyList(),
    val recording: Boolean = false,
    val setId: String? = null,
    /** elapsedRealtime when the current set began. */
    val startedAt: Long = 0,
    val videoTargetKbps: Int = 0,
    val videoProblem: String? = null,
    val alert: String? = null,
    /** The camera is held upright, so it only fills a strip of the landscape stream. */
    val cameraUpright: Boolean = false,
    /** The preview stopped to save battery because nobody has touched the app for a while. */
    val previewPaused: Boolean = false,
) {
    val busy get() = live || recording
    val onAir get() = servers.any { it.status == LinkStatus.LIVE }
}

private const val INPUT_LOST = "Audio input lost. Sending silence until it comes back."

internal const val PREVIEW_IDLE_MS = 5 * 60_000L

/** How long until an untouched preview should pause. Zero means now. It never pauses during a set. */
internal fun previewPauseIn(now: Long, lastTouch: Long, busy: Boolean): Long =
    if (busy) PREVIEW_IDLE_MS else (lastTouch + PREVIEW_IDLE_MS - now).coerceAtLeast(0)

/** Owns capture, encoding, streaming and recording. All functions run on the main thread. */
class LiveEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: JsonStore<Settings>,
    private val secrets: SecretStore,
    private val sets: JsonStore<List<SetEntry>>,
    val devices: AudioDevices,
) {
    private val main = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(LiveState())
    val state: StateFlow<LiveState> = _state
    val audio = DjAudioSource(context, devices)
    val recorder = SetRecorder(
        context, scope,
        onSaved = { id, uris ->
            sets.update { all -> all.map { if (it.id == id) it.copy(recordings = it.recordings + uris) else it } }
        },
        onFailed = { alert("Couldn't convert the recording to MP4. It's kept and will be tried again next launch.") },
    )

    private var stream: FanoutStream? = null
    private var preview: Triple<Surface, Int, Int>? = null
    private var recordingFile: File? = null
    private var ticker: Job? = null
    private var idle: Job? = null
    private var lastTouch = 0L
    private var adapter: QueueAwareBitrateAdapter? = null
    private var facingFront = false
    private var foreground = false
    private val rotation = CameraRotation(context) { applyRotation() }

    init {
        scope.launch {
            settings.flow.collect {
                audio.gain = dbToGain(it.gainDb)
                audio.limiterOn = it.limiter
                audio.configure(InputConfig(it.inputKey, it.channelOffset))
            }
        }
        scope.launch {
            settings.flow.distinctUntilChangedBy { listOf(it.videoKind, it.artworkPath, it.youtubeLink, it.overlay.title) }
                .collect { applyVideoSource() }
        }
        scope.launch { settings.flow.distinctUntilChangedBy { it.overlay }.collect { applyOverlay() } }
        // Touches in a sheet don't reach the activity, but the changes made there do.
        scope.launch { settings.flow.collect { onTouch() } }
        scope.launch {
            settings.flow.distinctUntilChangedBy { it.preset to it.audioKbps }.collect { if (!_state.value.busy) rebuild() }
        }
        scope.launch {
            var known = devices.inputs.value.filter { it.isUsb }.map { it.key }.toSet()
            devices.inputs.collect { list ->
                val usb = list.filter { it.isUsb }
                val added = usb.firstOrNull { it.key !in known }
                known = usb.map { it.key }.toSet()
                val current = settings.value.inputKey
                if (added != null && added.key != current) {
                    // Mid-set, only tell the DJ. Changing the source on air must be their choice.
                    if (_state.value.busy) alert("${added.name} connected. Choose it under Audio to use it.")
                    else settings.update { it.copy(inputKey = added.key, channelOffset = 0) }
                }
                audio.refresh()
            }
        }
        scope.launch {
            audio.status.collect {
                if (it == InputStatus.DISCONNECTED && _state.value.busy) alert(INPUT_LOST)
                // Clear only our own message, so a newer alert isn't hidden.
                else if (it == InputStatus.OK) _state.update { st -> if (st.alert == INPUT_LOST) st.copy(alert = null) else st }
            }
        }
        recorder.recoverLeftovers()
        // A set still marked open means the app was closed mid-set.
        sets.update { all -> all.map { if (it.endedAt == null) it.copy(endedAt = it.startedAt) else it } }
    }

    fun alert(message: String?) = _state.update { it.copy(alert = message) }

    private fun granted(permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    // region Preview and sources

    fun setForeground(on: Boolean) {
        foreground = on
        updateMonitoring()
    }

    private fun updateMonitoring() = audio.setMonitoring(foreground || _state.value.busy || audio.projection != null)

    fun onPermissionsChanged() {
        audio.refresh()
        applyVideoSource()
    }

    fun attachPreview(surface: Surface, width: Int, height: Int) {
        val next = Triple(surface, width, height)
        if (next == preview && stream?.isOnPreview == true) return
        detachPreview()
        preview = next
        val s = ensureStream() ?: return
        startVideo { s.startPreview(surface, width, height) }
        onRenderStarted()
        pauseWhenIdle()
    }

    /** Someone is using the app, so bring back a paused preview. */
    fun onTouch() {
        lastTouch = SystemClock.elapsedRealtime()
        if (_state.value.previewPaused) preview?.let { attachPreview(it.first, it.second, it.third) }
    }

    /** The preview uses as much power as a video app, and YouTube's display also keeps the screen on. */
    private fun pauseWhenIdle() {
        lastTouch = SystemClock.elapsedRealtime()
        idle = scope.launch {
            while (true) {
                val wait = previewPauseIn(SystemClock.elapsedRealtime(), lastTouch, _state.value.busy)
                if (wait == 0L) break
                delay(wait)
            }
            val paused = preview
            detachPreview()
            preview = paused // Kept so a touch can restart it.
            _state.update { it.copy(previewPaused = paused != null) }
        }
    }

    fun detachPreview() {
        idle?.cancel()
        idle = null
        if (_state.value.previewPaused) _state.update { it.copy(previewPaused = false) }
        preview = null
        stream?.closePreview()
        if (!_state.value.busy) rotation.stop()
    }

    private fun startVideo(block: () -> Unit) {
        try {
            block()
        } catch (_: Exception) {
            // Usually the camera is held by another app. Artwork always works.
            _state.update { it.copy(videoProblem = "Camera unavailable. Showing artwork instead.") }
            runCatching { stream?.changeVideoSource(artwork()) }
        }
    }

    private fun artwork(): VideoSource {
        val s = settings.value
        return ArtworkSource { w, h -> Artwork.render(s.artworkPath, if (s.overlay.enabled) "" else s.overlay.title, w, h) }
    }

    private fun desiredSource(): VideoSource {
        val kind = settings.value.videoKind
        if (kind.usesCamera && !granted(Manifest.permission.CAMERA)) {
            _state.update { it.copy(videoProblem = "Allow camera access to use the camera") }
            return artwork()
        }
        _state.update { it.copy(videoProblem = null) }
        return when (kind) {
            VideoKind.ARTWORK -> artwork()
            VideoKind.CAMERA -> Camera2Source(context).also { if (facingFront) it.switchCamera() }
            VideoKind.USB_CAMERA -> UsbCameraSource { problem -> main.post { _state.update { it.copy(videoProblem = problem) } } }
            VideoKind.YOUTUBE -> youtube()
        }
    }

    private fun youtube(): VideoSource {
        val id = YouTubeLinks.id(settings.value.youtubeLink)
        if (id == null) {
            _state.update { it.copy(videoProblem = "Add a YouTube link under Picture. Showing artwork for now.") }
            return artwork()
        }
        var source: YouTubeSource? = null
        return YouTubeSource(context, id) { problem ->
            // A replaced player may still have a message on its way.
            main.post { if (stream?.videoSource === source) _state.update { it.copy(videoProblem = problem) } }
        }.also { source = it }
    }

    private fun applyVideoSource() {
        val s = stream ?: return
        if (_state.value.busy) LiveService.start(context) // Adds the camera type while the app is visible.
        startVideo { s.changeVideoSource(desiredSource()) }
        applyRotation()
    }

    private fun applyRotation() {
        val s = stream ?: return
        val camera = s.videoSource is Camera2Source
        val upright = camera && rotation.isPortrait(facingFront)
        if (camera) {
            s.getGlInterface().setCameraOrientation(rotation.degrees)
            s.getGlInterface().setIsPortrait(upright)
        }
        if (upright != _state.value.cameraUpright) {
            _state.update { it.copy(cameraUpright = upright) }
            applyOverlay()
        }
    }

    fun flipCamera() {
        val camera = stream?.videoSource as? Camera2Source ?: return
        facingFront = !facingFront
        startVideo { camera.switchCamera() }
        applyRotation()
    }

    /** The library drops its layers and rotation whenever rendering restarts. */
    private fun onRenderStarted() {
        rotation.start()
        applyRotation()
        applyOverlay()
    }

    private fun applyOverlay() {
        val s = stream ?: return
        val o = settings.value.overlay
        val preset = settings.value.preset
        val gl = s.getGlInterface()
        gl.clearFilters()
        if (o.enabled && (o.title.isNotBlank() || o.subtitle.isNotBlank() || o.logoPath != null)) {
            gl.addFilter(ImageFilterRender().apply {
                // Drawn to the shape it ends up in, so text isn't squashed when the camera is upright.
                val width = if (_state.value.cameraUpright) preset.height * 9 / 16 else preset.width
                setImage(Artwork.overlay(o, width, preset.height))
                setScale(100f, 100f)
                setPosition(0f, 0f)
            })
        }
    }

    private fun ensureStream(): FanoutStream? {
        stream?.let { return it }
        val cfg = settings.value
        val p = cfg.preset
        fun prepared(source: VideoSource): FanoutStream? {
            val s = FanoutStream(context, source, audio, BitrateBudget(p.kbps * 1000, cfg.audioKbps * 1000))
            s.setRecordController(Mpeg2TsMuxerRecordController())
            // Repeats the last picture if a source pauses, as YouTube does when buffering, so servers
            // keep getting video. The library only reads this when rendering starts.
            s.getGlInterface().setForceRender(true, 10)
            val ok = runCatching {
                s.prepareVideo(p.width, p.height, p.kbps * 1000, p.fps, 2) &&
                    s.prepareAudio(DjAudioSource.RATE, true, cfg.audioKbps * 1000)
            }.getOrDefault(false)
            return if (ok) s else { runCatching { s.release() }; null }
        }
        val s = prepared(desiredSource()) ?: prepared(artwork())
        if (s == null) alert("This device can't encode ${p.label}. Choose another quality in Settings.")
        stream = s
        return s
    }

    private fun rebuild() {
        val surface = preview
        stream?.let { runCatching { it.close() } }
        stream = null
        surface?.let { attachPreview(it.first, it.second, it.third) }
    }

    // endregion
    // region Going live

    /** Returns what still needs fixing, or null when ready to go live. */
    fun blocker(): String? {
        val cfg = settings.value
        val chosen = cfg.servers.filter { it.enabled }
        return when {
            chosen.isEmpty() -> "Choose at least one server"
            else -> chosen.firstNotNullOfOrNull { s ->
                Endpoints.problem(s.url)?.let { "${s.name}: $it" }
                    ?: if (secrets.streamKey(s.id).isEmpty()) "Add your ${s.name} stream key" else null
            } ?: when {
                !granted(Manifest.permission.RECORD_AUDIO) -> "Allow microphone access to capture audio"
                cfg.inputKey == INPUT_APP && audio.projection == null -> "Allow audio capture for the other app"
                else -> null
            }
        }
    }

    fun goLive() {
        if (_state.value.live) return
        onTouch()
        blocker()?.let { alert(it); return }
        val s = ensureStream() ?: return
        val cfg = settings.value
        val chosen = cfg.servers.filter { it.enabled }.sortedByDescending { it.id == cfg.primaryId }
        beginSet()
        _state.update { st ->
            st.copy(live = true, alert = null, servers = chosen.map { ServerState(it.id, it.name) }, videoTargetKbps = cfg.preset.kbps)
        }
        LiveService.start(context)
        updateMonitoring()

        val budget = BitrateBudget(cfg.preset.kbps * 1000, cfg.audioKbps * 1000)
        adapter = if (!cfg.adaptiveBitrate) null else QueueAwareBitrateAdapter(budget.total, budget.minimum) { total ->
            val video = budget.videoFor(total)
            stream?.setVideoBitrateOnFly(video)
            _state.update { it.copy(videoTargetKbps = video / 1000) }
        }
        try {
            chosen.forEach { server ->
                val key = secrets.streamKey(server.id)
                s.connect(server.id, Endpoints.join(server.url, key), server.username, secrets.password(server.id), Checker(server.id, s))
            }
        } catch (_: Exception) {
            stopLive()
            alert("Couldn't start the encoder. Close other apps that use the camera or video, then try again.")
            return
        }
        onRenderStarted()
        if (cfg.recordWhileLive && !_state.value.recording) startRecording()
    }

    fun stopLive() {
        if (!_state.value.live) return
        // Stop the file first so the encoder is still running while it closes.
        stopRecording(endSet = false)
        stream?.disconnectAll()
        stream?.setVideoBitrateOnFly(settings.value.preset.kbps * 1000)
        adapter = null
        _state.update { it.copy(live = false, servers = emptyList()) }
        endSetIfIdle()
    }

    fun retryServer(id: String) {
        val s = stream ?: return
        val server = settings.value.servers.firstOrNull { it.id == id } ?: return
        if (!_state.value.live || server(id)?.status != LinkStatus.FAILED) return
        s.disconnect(id)
        setServer(id) { ServerState(id, it.name) }
        s.connect(id, Endpoints.join(server.url, secrets.streamKey(id)), server.username, secrets.password(id), Checker(id, s))
    }

    private fun server(id: String) = _state.value.servers.firstOrNull { it.id == id }
    private fun setServer(id: String, block: (ServerState) -> ServerState) =
        _state.update { st -> st.copy(servers = st.servers.map { if (it.id == id) block(it) else it }) }

    private inner class Checker(private val id: String, private val owner: FanoutStream) : ConnectChecker {
        private var closed = false
        private fun onMain(block: () -> Unit) {
            main.post { if (!closed && stream === owner && _state.value.live) block() }
        }

        override fun onConnectionStarted(url: String) = Unit
        override fun onConnectionSuccess() = onMain {
            setServer(id) { it.copy(status = LinkStatus.LIVE, message = null, attempt = 0, everConnected = true) }
            owner.requestKeyframe()
        }
        override fun onConnectionFailed(reason: String) = onMain {
            val current = server(id) ?: return@onMain
            if (current.status == LinkStatus.RETRYING && SystemClock.elapsedRealtime() < quietUntil) return@onMain
            val attempt = current.attempt + 1
            val text = ReconnectPolicy.describe(reason)
            if (ReconnectPolicy.shouldRetry(reason, current.everConnected, attempt)) {
                val wait = ReconnectPolicy.delayMs(attempt)
                quietUntil = SystemClock.elapsedRealtime() + wait
                setServer(id) { it.copy(status = LinkStatus.RETRYING, message = text, attempt = attempt, bitrate = 0, retryAt = quietUntil) }
                owner.reconnect(id, wait)
            } else fail(if (current.everConnected) text else "$text. Check the address and stream key.")
        }
        override fun onAuthError() = onMain { fail("Username or password not accepted") }
        override fun onAuthSuccess() = Unit
        override fun onDisconnect() = Unit
        override fun onStreamingStats(report: StreamingStatsReport) = onMain {
            setServer(id) { it.copy(bitrate = report.smoothedBitrate, dropped = owner.droppedFrames(id), lostAudioMs = owner.lostAudioMs(id)) }
            val lead = _state.value.servers.firstOrNull { it.status == LinkStatus.LIVE }?.id
            if (id == lead) adapter?.onStreamingStats(report)
        }

        /** One lost socket can report several errors. Only the first should schedule a retry. */
        private var quietUntil = 0L

        private fun fail(message: String) {
            closed = true
            setServer(id) { it.copy(status = LinkStatus.FAILED, message = message, bitrate = 0) }
            val everyoneFailed = _state.value.servers.all { it.status == LinkStatus.FAILED }
            if (everyoneFailed) {
                stopLive()
                alert(message)
            } else owner.disconnect(id)
        }
    }

    // endregion
    // region Recording and tracklist

    fun startRecording() {
        if (_state.value.recording) return
        onTouch()
        if (!granted(Manifest.permission.RECORD_AUDIO)) { alert("Allow microphone access to record"); return }
        val s = ensureStream() ?: return
        if (recorder.freeBytes() < MIN_START_BYTES) { alert("Not recording: less than 2 GB of storage free"); return }
        beginSet()
        val file = recorder.newFile(_state.value.setId!!)
        try {
            s.startRecord(file.path, listener = RecordController.Listener { })
        } catch (_: Exception) {
            alert("Couldn't start recording")
            endSetIfIdle()
            return
        }
        recordingFile = file
        if (!_state.value.live) onRenderStarted()
        _state.update { it.copy(recording = true) }
        LiveService.start(context)
        updateMonitoring()
    }

    fun stopRecording(endSet: Boolean = true) {
        val file = recordingFile ?: return
        recordingFile = null
        runCatching { stream?.run { settle { stopRecord() } } }
        _state.update { it.copy(recording = false) }
        recorder.finish(file)
        if (endSet) endSetIfIdle()
    }

    private fun beginSet() {
        if (_state.value.setId != null) return
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        val title = settings.value.overlay.title.ifBlank {
            "Set · " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(now))
        }
        sets.update { listOf(SetEntry(id, title, now)) + it }
        _state.update { it.copy(setId = id, startedAt = SystemClock.elapsedRealtime()) }
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                delay(10_000)
                if (_state.value.recording && recorder.freeBytes() < MIN_KEEP_BYTES) {
                    stopRecording()
                    alert("Recording stopped: storage is almost full. The stream is still running.")
                }
            }
        }
    }

    private fun endSetIfIdle() {
        val st = _state.value
        if (st.busy) return
        ticker?.cancel()
        onTouch() // The idle time starts when the set ends.
        sets.update { all -> all.map { if (it.id == st.setId) it.copy(endedAt = System.currentTimeMillis()) else it } }
        _state.update { it.copy(setId = null, startedAt = 0) }
        updateMonitoring()
    }

    fun addTrack(name: String = "") {
        val st = _state.value
        val id = st.setId ?: return
        val offset = SystemClock.elapsedRealtime() - st.startedAt
        sets.update { all -> all.map { if (it.id == id) it.copy(tracks = it.tracks + Track(offset, name.trim())) else it } }
    }

    // endregion
    // region App audio

    fun onProjection(projection: MediaProjection) {
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                if (audio.projection === projection) {
                    audio.projection = null
                    updateMonitoring()
                    if (_state.value.busy) alert("Android ended app audio capture. Choose Another app again to resume.")
                }
            }
        }, main)
        audio.projection = projection
        settings.update { it.copy(inputKey = INPUT_APP, channelOffset = 0) }
        updateMonitoring()
    }

    fun selectInput(key: String) {
        settings.update { it.copy(inputKey = key, channelOffset = 0) }
        if (key != INPUT_APP) releaseProjection()
    }

    fun releaseProjection() {
        val p = audio.projection ?: return
        audio.projection = null
        runCatching { p.stop() }
        updateMonitoring()
        if (settings.value.inputKey == INPUT_APP) settings.update { it.copy(inputKey = INPUT_MIC) }
    }

    // endregion

    private companion object {
        const val MIN_START_BYTES = 2_000_000_000L
        const val MIN_KEEP_BYTES = 500_000_000L
    }
}
