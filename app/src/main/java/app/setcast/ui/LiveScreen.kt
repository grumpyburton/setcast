package app.setcast.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.setcast.SetCastApp
import app.setcast.audio.InputStatus
import app.setcast.data.INPUT_APP
import app.setcast.data.Settings
import app.setcast.data.TracklistExport
import app.setcast.data.VideoKind
import app.setcast.data.YouTubeLinks
import app.setcast.stream.LinkStatus
import app.setcast.stream.LiveState
import app.setcast.stream.ServerState
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private enum class Sheet { AUDIO, PICTURE, RECORDING, TRACKS }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveScreen(app: SetCastApp, layout: Layout, actions: Actions) {
    val state by app.engine.state.collectAsStateWithLifecycle()
    val settings by app.settings.flow.collectAsStateWithLifecycle()
    var sheet by rememberSaveable { mutableStateOf<Sheet?>(null) }
    val open = { s: Sheet -> sheet = s }
    val gap = Arrangement.spacedBy(8.dp)

    when (layout) {
        Layout.PHONE -> Column(Modifier.fillMaxSize().padding(12.dp), gap) {
            Header(state)
            BoxWithConstraints(Modifier.weight(1f)) {
                // Fills the screen when there's room, scrolls on short ones.
                val rows = (if (state.live) state.servers.size else settings.servers.count { it.enabled }).coerceAtLeast(1)
                val strip = (maxHeight - 56.dp * rows - 8.dp).coerceAtLeast(400.dp)
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), gap) {
                    Alerts(app, state, settings)
                    Row(Modifier.height(strip), gap) {
                        Strip(app, settings, Modifier.weight(.42f).widthIn(max = 260.dp).fillMaxHeight())
                        Column(Modifier.weight(.58f).fillMaxHeight(), gap) {
                            Preview(app.engine, Modifier.fillMaxWidth())
                            AudioTile(app, settings, Modifier.fillMaxWidth()) { open(Sheet.AUDIO) }
                            PictureTile(settings, state.cameraUpright, Modifier.fillMaxWidth()) { open(Sheet.PICTURE) }
                            RecordTile(app, state, settings, Modifier.fillMaxWidth()) { open(Sheet.RECORDING) }
                            if (state.busy) {
                                TracksTile(app, state, Modifier.fillMaxWidth()) { open(Sheet.TRACKS) }
                                MarkTrack(app, Modifier.fillMaxWidth().weight(1f))
                            } else LevelAdvice(app, Modifier.weight(1f))
                        }
                    }
                    Servers(app, state, settings, actions)
                }
            }
            Fader(app, state, actions)
        }

        Layout.PHONE_LANDSCAPE -> Row(Modifier.fillMaxSize().padding(8.dp), gap) {
            Strip(app, settings, Modifier.width(176.dp).fillMaxHeight())
            Column(Modifier.weight(1f), gap) {
                Row(Modifier.weight(1f), gap) {
                    Column(Modifier.weight(1f), gap) {
                        Header(state)
                        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.TopCenter) { Preview(app.engine) }
                    }
                    Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), gap) {
                        Alerts(app, state, settings)
                        if (state.busy) MarkTrack(app, Modifier.fillMaxWidth().height(64.dp))
                        Servers(app, state, settings, actions)
                        AudioTile(app, settings, Modifier.fillMaxWidth()) { open(Sheet.AUDIO) }
                        PictureTile(settings, state.cameraUpright, Modifier.fillMaxWidth()) { open(Sheet.PICTURE) }
                        RecordTile(app, state, settings, Modifier.fillMaxWidth()) { open(Sheet.RECORDING) }
                        if (state.busy) TracksTile(app, state, Modifier.fillMaxWidth()) { open(Sheet.TRACKS) }
                    }
                }
                Fader(app, state, actions)
            }
        }

        Layout.TABLET -> Row(Modifier.fillMaxSize().padding(20.dp), Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(2.4f), Arrangement.spacedBy(14.dp)) {
                Alerts(app, state, settings)
                Row(Modifier.weight(1f), Arrangement.spacedBy(14.dp)) {
                    Column(Modifier.weight(2.4f).fillMaxHeight(), Arrangement.spacedBy(12.dp)) {
                        Header(state)
                        // The picture gives up height before the controls do.
                        Box(Modifier.weight(1f, fill = false), Alignment.TopCenter) { Preview(app.engine) }
                        Row(horizontalArrangement = gap) {
                            AudioTile(app, settings, Modifier.weight(1f).height(80.dp)) { open(Sheet.AUDIO) }
                            PictureTile(settings, state.cameraUpright, Modifier.weight(1f).height(80.dp)) { open(Sheet.PICTURE) }
                        }
                        Row(horizontalArrangement = gap) {
                            RecordTile(app, state, settings, Modifier.weight(1f).height(80.dp)) { open(Sheet.RECORDING) }
                            val on = settings.overlay.enabled
                            Tile(if (on) "OVERLAY ON" else "OVERLAY OFF", "Title and logo", Modifier.weight(1f).height(80.dp), { Led(if (on) Led.ON else Led.OFF) }) {
                                app.settings.update { it.copy(overlay = it.overlay.copy(enabled = !on)) }
                            }
                        }
                    }
                    Strip(app, settings, Modifier.weight(1f).widthIn(min = 200.dp).fillMaxHeight())
                }
                Fader(app, state, actions)
            }
            Column(Modifier.weight(1f).widthIn(min = 280.dp).fillMaxHeight(), Arrangement.spacedBy(12.dp)) {
                Servers(app, state, settings, actions)
                Column(
                    Modifier.weight(1f).fillMaxWidth().clip(MaterialTheme.shapes.large)
                        .background(MaterialTheme.colorScheme.surfaceContainer).verticalScroll(rememberScrollState()).padding(14.dp),
                ) { if (state.busy) Tracklist(app, state) else LevelAdvice(app, Modifier) }
                if (state.busy) MarkTrack(app, Modifier.fillMaxWidth().height(88.dp))
            }
        }
    }

    sheet?.let { current ->
        ModalBottomSheet(
            onDismissRequest = { sheet = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
                when (current) {
                    Sheet.AUDIO -> AudioControls(app, settings, actions)
                    Sheet.PICTURE -> PictureControls(app, state, settings, actions)
                    Sheet.RECORDING -> RecordControls(app, state, settings, actions)
                    Sheet.TRACKS -> Tracklist(app, state)
                }
            }
        }
    }
}

@Composable
private fun Header(state: LiveState) {
    val deck = LocalDeck.current
    val shape = MaterialTheme.shapes.medium
    Row(Modifier.fillMaxWidth().height(60.dp), Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f).fillMaxHeight().clip(shape).background(deck.well).padding(horizontal = 14.dp), Alignment.CenterStart) {
            Text(
                elapsed(state), style = MaterialTheme.typography.displaySmall, maxLines = 1,
                color = if (state.busy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val (text, fill, ink) = when {
            state.onAir -> Triple("ON AIR", deck.live, deck.onLive)
            state.live && state.servers.any { it.everConnected } -> Triple("RETRYING", deck.warn, deck.onLive)
            state.live -> Triple("CONNECTING", deck.warn, deck.onLive)
            state.recording -> Triple("REC ONLY", deck.well, deck.live)
            else -> Triple("OFF AIR", deck.well, MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(
            Modifier.fillMaxHeight().clip(shape).background(fill).padding(horizontal = 14.dp).semantics { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.onAir) { Icon(Icons.Rounded.Sensors, null, tint = ink); Spacer(Modifier.width(8.dp)) }
            Text(text, style = MaterialTheme.typography.titleLarge, color = ink)
        }
    }
}

@Composable
private fun Strip(app: SetCastApp, settings: Settings, modifier: Modifier) {
    val levels by app.engine.audio.levels.collectAsStateWithLifecycle()
    ChannelStrip(levels, settings.gainDb, { v -> app.settings.update { it.copy(gainDb = v) } }, modifier)
}

@Composable
private fun Fader(app: SetCastApp, state: LiveState, actions: Actions) =
    Crossfader(state.live, actions.goLive, app.engine::stopLive, Modifier.fillMaxWidth())

@Composable
private fun AudioTile(app: SetCastApp, settings: Settings, modifier: Modifier, onClick: () -> Unit) {
    val status by app.engine.audio.status.collectAsStateWithLifecycle()
    val bad = status != InputStatus.OK && status != InputStatus.OFF
    val pair = if (settings.channelOffset > 0) ", ch ${settings.channelOffset + 1}–${settings.channelOffset + 2}" else ""
    Tile(
        if (bad) "AUDIO · CHECK" else "AUDIO", inputName(app, settings) + pair, modifier,
        { if (bad) Icon(Icons.Rounded.ErrorOutline, null, tint = LocalDeck.current.warn) else Icon(Icons.Rounded.GraphicEq, null) }, onClick,
    )
}

@Composable
private fun PictureTile(settings: Settings, upright: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Tile(if (upright) "TURN SIDEWAYS TO FILL" else "PICTURE", settings.videoKind.label, modifier, { Icon(if (upright) Icons.Rounded.ScreenRotation else Icons.Rounded.Videocam, null) }, onClick)
}

@Composable
private fun RecordTile(app: SetCastApp, state: LiveState, settings: Settings, modifier: Modifier, onClick: () -> Unit) {
    val (label, value) = when {
        state.recording -> "REC ON" to "${app.engine.recorder.freeBytes() / 1_000_000_000} GB free"
        !state.live && settings.recordWhileLive -> "REC ARMED" to "Starts on air"
        else -> "REC OFF" to "Not recording"
    }
    Tile(label, value, modifier, { Led(if (state.recording) Led.ALERT else Led.OFF) }, onClick)
}

@Composable
private fun TracksTile(app: SetCastApp, state: LiveState, modifier: Modifier, onClick: () -> Unit) {
    val sets by app.sets.flow.collectAsStateWithLifecycle()
    val tracks = sets.firstOrNull { it.id == state.setId }?.tracks.orEmpty()
    Tile(
        "TRACKLIST · ${tracks.size}", tracks.lastOrNull()?.let { "Last at ${TracklistExport.time(it.offsetMs)}" } ?: "Nothing marked", modifier,
        { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null) }, onClick,
    )
}

@Composable
private fun MarkTrack(app: SetCastApp, modifier: Modifier) {
    val haptics = LocalHapticFeedback.current
    Button(
        { app.engine.addTrack(); haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
        modifier.heightIn(min = 56.dp), shape = MaterialTheme.shapes.medium,
    ) {
        Icon(Icons.Rounded.Flag, null); Spacer(Modifier.width(10.dp)); Text("MARK TRACK", style = MaterialTheme.typography.titleMedium)
    }
}

/** Tells the DJ what to do about the level before going live. */
@Composable
private fun LevelAdvice(app: SetCastApp, modifier: Modifier) {
    val levels by app.engine.audio.levels.collectAsStateWithLifecycle()
    var loudest by remember { mutableFloatStateOf(-90f) }
    LaunchedEffect(levels) { loudest = maxOf(levels.peakL, levels.peakR, loudest - .05f) }
    val peak = loudest.roundToInt()
    val (good, text) = when {
        peak <= -50 -> false to "No sound yet. Play something to check your level."
        peak < -18 -> false to "Quiet. Turn the gain up. Loudest peak $peak dB."
        peak >= -1 -> false to "Too loud. Turn the gain down."
        else -> true to "Level looks good. Loudest peak $peak dB."
    }
    Row(modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (good) Icons.Rounded.Check else Icons.Rounded.GraphicEq, null, tint = if (good) LocalDeck.current.good else LocalDeck.current.warn)
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun elapsed(state: LiveState): String {
    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(state.startedAt) { while (state.startedAt > 0) { now = android.os.SystemClock.elapsedRealtime(); delay(500) } }
    return TracklistExport.time(if (state.startedAt > 0) now - state.startedAt else 0)
}

@Composable
private fun Notice(text: String, action: String? = null, onAction: () -> Unit = {}, onDismiss: (() -> Unit)? = null) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.medium) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f).padding(vertical = 14.dp), style = MaterialTheme.typography.bodyMedium)
            if (action != null) TextButton(onAction) { Text(action) }
            if (onDismiss != null) IconButton(onDismiss) { Icon(Icons.Rounded.Close, "Dismiss") }
        }
    }
}

@Composable
private fun Alerts(app: SetCastApp, state: LiveState, settings: Settings) {
    val converting by app.engine.recorder.converting.collectAsStateWithLifecycle()
    val silent by app.engine.audio.silentSeconds.collectAsStateWithLifecycle()
    state.alert?.let { Notice(it, onDismiss = { app.engine.alert(null) }) }
    state.videoProblem?.let { Notice(it) }
    if (converting > 0) Notice("Saving your recording as MP4")
    if (settings.inputKey == INPUT_APP && silent >= 5) Notice("No sound from the other app. If it's playing, it may block capture.")
    if (state.live && settings.adaptiveBitrate && state.videoTargetKbps in 1 until settings.preset.kbps)
        Notice("Slow network. Picture quality lowered to protect the sound.")
}

@Composable
private fun inputName(app: SetCastApp, settings: Settings): String {
    val inputs by app.engine.devices.inputs.collectAsStateWithLifecycle()
    return inputs.firstOrNull { it.key == settings.inputKey }?.name ?: settings.inputKey.substringAfter(':')
}

@Composable
private fun Servers(app: SetCastApp, state: LiveState, settings: Settings, actions: Actions) {
    val saved by app.secrets.flow.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
        if (state.live) state.servers.forEach { ServerLine(it) { app.engine.retryServer(it.id) } }
        else settings.servers.filter { it.enabled }.forEach { s ->
            val ready = "key:${s.id}" in saved
            ServerRow(s.name, if (ready) "READY" else "NEEDS A STREAM KEY", Led.OFF, !ready) {
                if (ready) Icon(Icons.Rounded.Check, null, Modifier.padding(end = 8.dp))
                else TextButton({ actions.openServer(s.id) }) { Text("Add key") }
            }
        }
        if (!state.live && settings.servers.none { it.enabled })
            ServerRow("No server chosen", "", Led.OFF, true) { TextButton({ actions.openServer(null) }) { Text("Choose") } }
    }
}

@Composable
private fun ServerRow(name: String, status: String, led: Led, warn: Boolean, action: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 50.dp).clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainer).padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Led(led)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(vertical = 5.dp)) {
            Text(name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (status.isNotEmpty()) Text(
                status, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (warn) LocalDeck.current.warn else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        action()
    }
}

@Composable
private fun ServerLine(s: ServerState, onRetry: () -> Unit) {
    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(s.retryAt, s.status) {
        while (s.status == LinkStatus.RETRYING) { now = android.os.SystemClock.elapsedRealtime(); delay(500) }
    }
    when (s.status) {
        LinkStatus.LIVE -> ServerRow(s.name, "LIVE · ${(s.bitrate / 1000f).roundToInt()} kbps · ${s.dropped} dropped" + if (s.lostAudioMs > 0) " · ${(s.lostAudioMs + 999) / 1000} s of sound lost" else "", Led.ON, s.dropped > 0)
        LinkStatus.CONNECTING -> ServerRow(s.name, "CONNECTING", Led.RETRY, true)
        LinkStatus.RETRYING -> {
            val wait = ((s.retryAt - now + 999) / 1000).coerceAtLeast(0)
            ServerRow(s.name, (if (wait > 0) "RETRYING in $wait s" else "RETRYING NOW") + " · attempt ${s.attempt}", Led.RETRY, true)
        }
        LinkStatus.FAILED -> ServerRow(s.name, s.message ?: "FAILED", Led.ALERT, true) { TextButton(onRetry) { Text("Try again") } }
    }
}

@Composable
private fun RecordControls(app: SetCastApp, state: LiveState, settings: Settings, actions: Actions) {
    Section("Recording") {
        SwitchRow("Record while live", "Saves an MP4 in Movies/SetCast", settings.recordWhileLive) { on -> app.settings.update { it.copy(recordWhileLive = on) } }
        if (state.recording) Button(
            { app.engine.stopRecording() }, Modifier.fillMaxWidth().height(56.dp), shape = MaterialTheme.shapes.medium,
            colors = ButtonDefaults.buttonColors(containerColor = LocalDeck.current.live, contentColor = LocalDeck.current.onLive),
        ) { Text("Stop recording") }
        else FilledTonalButton({ actions.record() }, Modifier.fillMaxWidth().height(56.dp), shape = MaterialTheme.shapes.medium) {
            Text(if (state.live) "Start recording" else "Record without streaming")
        }
    }
}

@Composable
fun AudioControls(app: SetCastApp, settings: Settings, actions: Actions, showGain: Boolean = false) {
    val inputs by app.engine.devices.inputs.collectAsStateWithLifecycle()
    val status by app.engine.audio.status.collectAsStateWithLifecycle()
    Section("Audio") {
        Choices(inputs.map { it.key }, settings.inputKey, { key -> inputs.first { it.key == key }.name }) { key ->
            if (key == INPUT_APP) actions.captureApp() else app.engine.selectInput(key)
        }
        val problem = when (status) {
            InputStatus.NO_PERMISSION -> "Microphone access is off"
            InputStatus.NEEDS_CONSENT -> "Android asks before each capture"
            InputStatus.DISCONNECTED -> "Not connected. Viewers hear silence until it's back."
            InputStatus.FAILED -> "This input couldn't be opened"
            else -> null
        }
        if (problem != null) Notice(
            problem,
            action = when (status) { InputStatus.NO_PERMISSION, InputStatus.NEEDS_CONSENT -> "Allow"; else -> null },
            onAction = { if (status == InputStatus.NEEDS_CONSENT) actions.captureApp() else actions.askPermissions() },
        )
        if (settings.inputKey == INPUT_APP) Text(
            "The screen stays on, dimmed, because Android ends app capture when the device locks.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val channels = inputs.firstOrNull { it.key == settings.inputKey }?.channels ?: 2
        if (channels > 2) {
            Text("Channels", style = MaterialTheme.typography.labelLarge)
            Choices((0 until channels step 2).toList(), settings.channelOffset, { "${it + 1}–${it + 2}" }) { o ->
                app.settings.update { it.copy(channelOffset = o) }
            }
        }
        if (showGain) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Gain", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Text("%+.0f dB".format(settings.gainDb), style = Numeric)
            }
            Slider(
                settings.gainDb, { v -> app.settings.update { it.copy(gainDb = v.roundToInt().toFloat()) } }, valueRange = -20f..20f,
            )
        }
        SwitchRow("Limiter", "Stops peaks from distorting", settings.limiter) { on -> app.settings.update { it.copy(limiter = on) } }
    }
}

@Composable
fun PictureControls(app: SetCastApp, state: LiveState, settings: Settings, actions: Actions) {
    Section("Picture") {
        Choices(VideoKind.entries, settings.videoKind, { it.label }) { actions.selectVideo(it) }
        if (settings.videoKind == VideoKind.CAMERA) FilledTonalButton(app.engine::flipCamera, Modifier.heightIn(min = 48.dp), shape = MaterialTheme.shapes.medium) {
            Icon(Icons.Rounded.Cameraswitch, null); Spacer(Modifier.width(8.dp)); Text("Switch front or back")
        }
        if (settings.videoKind == VideoKind.USB_CAMERA) Text(
            state.videoProblem ?: "Experimental. Using USB audio as well needs a powered hub.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (settings.videoKind == VideoKind.YOUTUBE) YouTubeLink(app, state, settings)
        SwitchRow("Text and logo", "Edit in Settings", settings.overlay.enabled) { on ->
            app.settings.update { it.copy(overlay = it.overlay.copy(enabled = on)) }
        }
    }
}

@Composable
private fun YouTubeLink(app: SetCastApp, state: LiveState, settings: Settings) {
    var link by rememberSaveable(settings.youtubeLink) { mutableStateOf(settings.youtubeLink) }
    val valid = YouTubeLinks.id(link) != null
    val apply = { if (valid) app.settings.update { it.copy(youtubeLink = link.trim()) } }
    OutlinedTextField(
        link, { link = it }, Modifier.fillMaxWidth(), label = { Text("YouTube link") }, singleLine = true,
        isError = link.isNotBlank() && !valid,
        supportingText = { Text(if (link.isNotBlank() && !valid) "That isn't a link to a YouTube video" else state.videoProblem ?: "Plays muted. Your mixer is still the sound.") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions { apply() },
    )
    if (valid && link.trim() != settings.youtubeLink) FilledTonalButton(apply, Modifier.heightIn(min = 48.dp), shape = MaterialTheme.shapes.medium) { Text("Use this video") }
    Text(
        "Only stream videos you have permission to use. Ads may appear on your stream.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
fun Tracklist(app: SetCastApp, state: LiveState) {
    val sets by app.sets.flow.collectAsStateWithLifecycle()
    val tracks = sets.firstOrNull { it.id == state.setId }?.tracks.orEmpty()
    var naming by remember { mutableStateOf<Int?>(null) }
    Text("TRACKLIST · ${tracks.size}, newest first", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(8.dp))
    if (tracks.isEmpty()) Text(
        "Tap Mark track as each one starts. Name them now or later.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    for (i in tracks.indices.reversed()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClickLabel = "Name track") { naming = i },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(TracklistExport.time(tracks[i].offsetMs), Modifier.width(68.dp), style = Numeric, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(tracks[i].name.ifBlank { "Tap to name" }, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
    naming?.let { i ->
        var name by remember(i) { mutableStateOf(tracks.getOrNull(i)?.name.orEmpty()) }
        fun save() {
            app.sets.update { all ->
                all.map { s -> if (s.id != state.setId) s else s.copy(tracks = s.tracks.mapIndexed { j, t -> if (j == i) t.copy(name = name.trim()) else t }) }
            }
            naming = null
        }
        AlertDialog(
            onDismissRequest = { naming = null }, title = { Text("Name this track") },
            text = {
                OutlinedTextField(
                    name, { name = it }, singleLine = true, label = { Text("Artist - Title") },
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions { save() },
                )
            },
            confirmButton = { TextButton(::save) { Text("Save") } }, dismissButton = { TextButton({ naming = null }) { Text("Cancel") } },
        )
    }
}
