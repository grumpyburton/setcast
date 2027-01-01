package app.setcast.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.setcast.R
import app.setcast.SetCastApp
import app.setcast.data.*
import app.setcast.video.Artwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.util.UUID

/** Side by side on tablets, one at a time on phones. */
@Composable
internal fun ListDetail(layout: Layout, open: Boolean, onClose: () -> Unit, list: @Composable () -> Unit, detail: @Composable () -> Unit) {
    if (layout == Layout.TABLET) Row(Modifier.fillMaxSize()) {
        Box(Modifier.width(360.dp).fillMaxHeight()) { list() }
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Box(Modifier.weight(1f).fillMaxHeight()) { detail() }
    } else {
        BackHandler(open, onClose)
        if (open) detail() else list()
    }
}

@Composable
internal fun DetailBar(title: String, layout: Layout, onClose: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        if (layout != Layout.TABLET) IconButton(onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        actions()
    }
}

@Composable
internal fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

// region Servers

@Composable
fun ServersScreen(app: SetCastApp, layout: Layout, selected: String?, onSelect: (String?) -> Unit) {
    val settings by app.settings.flow.collectAsStateWithLifecycle()
    val saved by app.secrets.flow.collectAsStateWithLifecycle()
    val state by app.engine.state.collectAsStateWithLifecycle()
    val current = settings.servers.firstOrNull { it.id == selected } ?: if (layout == Layout.TABLET) settings.servers.first() else null
    ListDetail(layout, current != null, { onSelect(null) }, list = {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Servers", style = MaterialTheme.typography.headlineSmall)
            Hint("Turn on every server you want to stream to. Each one uses its own share of your upload speed.")
            settings.servers.forEach { s ->
                Surface(
                    onClick = { onSelect(s.id) }, shape = MaterialTheme.shapes.medium,
                    color = if (layout == Layout.TABLET && s.id == current?.id) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.name, style = MaterialTheme.typography.titleMedium)
                            Hint(
                                (if ("key:${s.id}" in saved) "Key saved" else "Needs a stream key") +
                                    if (s.id == settings.primaryId && settings.servers.size > 1) " · Main" else ""
                            )
                        }
                        Box(
                            Modifier.size(64.dp, 48.dp).toggleable(s.enabled, enabled = !state.live, role = Role.Switch) { on ->
                                app.settings.update { c -> c.copy(servers = c.servers.map { if (it.id == s.id) it.copy(enabled = on) else it }) }
                            }.semantics { contentDescription = "Stream to ${s.name}" },
                            Alignment.Center,
                        ) { DeckSwitch(s.enabled, !state.live) }
                    }
                }
            }
            OutlinedButton(enabled = !state.live, modifier = Modifier.fillMaxWidth().height(56.dp), shape = MaterialTheme.shapes.medium, onClick = {
                val id = UUID.randomUUID().toString()
                app.settings.update { it.copy(servers = it.servers + ServerProfile(id, "New server", "rtmp://")) }
                onSelect(id)
            }) { Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(8.dp)); Text("Add another server") }
        }
    }, detail = { current?.let { key(it.id) { ServerEditor(app, it, settings, layout, state.live) { onSelect(null) } } } })
}

@Composable
private fun ServerEditor(app: SetCastApp, server: ServerProfile, settings: Settings, layout: Layout, live: Boolean, onClose: () -> Unit) {
    val mixcloud = server.id == MIXCLOUD_ID
    var name by rememberSaveable { mutableStateOf(server.name) }
    var url by rememberSaveable { mutableStateOf(server.url) }
    var user by rememberSaveable { mutableStateOf(server.username) }
    // Not saveable: secrets must not end up in saved instance state.
    var key by remember { mutableStateOf(app.secrets.streamKey(server.id)) }
    var password by remember { mutableStateOf(app.secrets.password(server.id)) }
    var advanced by rememberSaveable { mutableStateOf(!mixcloud) }
    var confirmDelete by remember { mutableStateOf(false) }
    val problem = Endpoints.problem(url)
    val changed = name != server.name || url != server.url || user != server.username ||
        key != app.secrets.streamKey(server.id) || password != app.secrets.password(server.id)
    fun save() {
        app.secrets.setStreamKey(server.id, key)
        app.secrets.setPassword(server.id, password)
        app.settings.update { c ->
            c.copy(servers = c.servers.map {
                if (it.id == server.id) it.copy(name = name.trim().ifBlank { "Server" }, url = url.trim(), username = user.trim(), enabled = it.enabled || key.isNotBlank()) else it
            })
        }
        onClose()
    }

    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp).widthIn(max = 640.dp)) {
        // Outside the scroll area so the keyboard never hides Save.
        DetailBar(server.name, layout, onClose) {
            if (!mixcloud && !live) IconButton({ confirmDelete = true }) { Icon(Icons.Rounded.Delete, "Delete server") }
            Button(::save, Modifier.height(48.dp), enabled = !live && changed && problem == null, shape = MaterialTheme.shapes.medium) { Text("Save") }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (live) Hint("Stop the stream to change servers.")
        if (mixcloud) {
            Hint("Copy your stream key from mixcloud.com/live. Going live needs a Mixcloud Pro account.")
            val context = LocalContext.current
            TextButton({ runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.mixcloud.com/live/"))) } }) {
                Text("Open Mixcloud Live")
            }
        } else OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true, enabled = !live)
        SecretField("Stream key", key, !live) { key = it }
        if (mixcloud) TextButton({ advanced = !advanced }) { Text(if (advanced) "Hide server address" else "Show server address") }
        if (advanced) {
            OutlinedTextField(
                url, { url = it }, Modifier.fillMaxWidth(), label = { Text("Server address") }, singleLine = true, enabled = !live,
                isError = problem != null && url != "rtmp://", supportingText = { if (problem != null && url != "rtmp://") Text(problem) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
            )
            if (mixcloud && url != MIXCLOUD_URL) TextButton({ url = MIXCLOUD_URL }) { Text("Restore Mixcloud address") }
        }
        if (!mixcloud) {
            OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), label = { Text("Username (if needed)") }, singleLine = true, enabled = !live)
            SecretField("Password (if needed)", password, !live) { password = it }
        }
        if (settings.servers.size > 1) SwitchRow(
            "Main server", "Its connection decides the picture quality on slow networks", server.id == settings.primaryId, !live && server.id != settings.primaryId,
        ) { app.settings.update { it.copy(primaryId = server.id) } }
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete ${server.name}?") }, text = { Text("Its stream key is removed from this device.") },
        confirmButton = {
            TextButton({
                app.secrets.forget(server.id)
                app.settings.update { c -> c.copy(servers = c.servers - server, primaryId = if (c.primaryId == server.id) MIXCLOUD_ID else c.primaryId) }
                onClose()
            }) { Text("Delete") }
        },
        dismissButton = { TextButton({ confirmDelete = false }) { Text("Cancel") } },
    )
}

/** Holds its own text state: a plain value field can reorder fast input, which would break a key. */
@Composable
fun SecretField(label: String, value: String, enabled: Boolean = true, onChange: (String) -> Unit) {
    var visible by remember { mutableStateOf(false) }
    val text = remember { TextFieldState(value) }
    val latest by rememberUpdatedState(onChange)
    LaunchedEffect(text) { snapshotFlow { text.text.toString() }.collect { latest(it) } }
    OutlinedSecureTextField(
        text, Modifier.fillMaxWidth(), label = { Text(label) }, enabled = enabled,
        textObfuscationMode = if (visible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        trailingIcon = {
            IconButton({ visible = !visible }) {
                Icon(if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (visible) "Hide" else "Show")
            }
        },
    )
}

// endregion
// region Sets

@Composable
fun SetsScreen(app: SetCastApp, layout: Layout) {
    val sets by app.sets.flow.collectAsStateWithLifecycle()
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val current = sets.firstOrNull { it.id == selected } ?: if (layout == Layout.TABLET) sets.firstOrNull() else null
    if (sets.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("No sets yet", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(8.dp))
            Hint("Your streams, recordings and tracklists show up here.")
        }
        return
    }
    ListDetail(layout, current != null, { selected = null }, list = {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text("Sets", style = MaterialTheme.typography.headlineSmall) }
            items(sets, key = { it.id }) { s ->
                Surface(
                    onClick = { selected = s.id }, shape = MaterialTheme.shapes.medium,
                    color = if (layout == Layout.TABLET && s.id == current?.id) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(s.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Hint(describe(s))
                    }
                }
            }
        }
    }, detail = { current?.let { key(it.id) { SetDetail(app, it, layout) { selected = null } } } })
}

private fun describe(s: SetEntry): String = listOfNotNull(
    DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(s.startedAt)),
    if (s.endedAt == null) "Running now" else (s.endedAt - s.startedAt).takeIf { it > 0 }?.let(TracklistExport::time),
    s.tracks.size.takeIf { it > 0 }?.let { if (it == 1) "1 track" else "$it tracks" },
).joinToString(" · ")

@Composable
private fun SetDetail(app: SetCastApp, set: SetEntry, layout: Layout, onClose: () -> Unit) {
    val context = LocalContext.current
    var confirmDelete by remember { mutableStateOf(false) }
    fun change(block: (SetEntry) -> SetEntry) = app.sets.update { all -> all.map { if (it.id == set.id) block(it) else it } }
    fun share(text: String) = context.startActivity(
        Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share tracklist")
    )
    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 720.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        DetailBar(set.title, layout, onClose) {
            if (set.endedAt != null) IconButton({ confirmDelete = true }) { Icon(Icons.Rounded.Delete, "Delete set") }
        }
        Hint(describe(set))
        var title by rememberSaveable { mutableStateOf(set.title) }
        OutlinedTextField(title, { title = it; change { s -> s.copy(title = it.ifBlank { "Untitled set" }) } }, Modifier.fillMaxWidth(), label = { Text("Title") }, singleLine = true)
        Section("Recording") {
            if (set.recordings.isEmpty()) Hint("No recording for this set.")
            set.recordings.forEachIndexed { i, uri ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val part = if (set.recordings.size > 1) " part ${i + 1}" else ""
                    FilledTonalButton({
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(uri), "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                    }, Modifier.heightIn(min = 48.dp), shape = MaterialTheme.shapes.medium) { Icon(Icons.Rounded.PlayArrow, null); Text("Play$part") }
                    OutlinedButton({
                        context.startActivity(Intent.createChooser(
                            Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, Uri.parse(uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share recording",
                        ))
                    }, Modifier.heightIn(min = 48.dp), shape = MaterialTheme.shapes.medium) { Icon(Icons.Rounded.Share, null); Spacer(Modifier.width(8.dp)); Text("Share$part") }
                }
            }
        }
        Section("Tracklist") {
            if (set.tracks.isEmpty()) Hint("No tracks were marked.")
            set.tracks.forEachIndexed { i, t ->
                var name by remember(set.id, t.offsetMs) { mutableStateOf(t.name) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(TracklistExport.time(t.offsetMs), Modifier.width(72.dp), style = Numeric)
                    OutlinedTextField(
                        name, { v -> name = v; change { s -> s.copy(tracks = s.tracks.mapIndexed { j, x -> if (j == i) x.copy(name = v) else x }) } },
                        Modifier.weight(1f), placeholder = { Text("Artist - Title") }, singleLine = true,
                    )
                    IconButton({ change { s -> s.copy(tracks = s.tracks.filterIndexed { j, _ -> j != i }) } }) { Icon(Icons.Rounded.Close, "Remove track") }
                }
            }
            if (set.tracks.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton({ share(TracklistExport.text(set)) }, Modifier.heightIn(min = 48.dp), shape = MaterialTheme.shapes.medium) { Text("Share as text") }
                OutlinedButton({ share(TracklistExport.cue(set, "${set.title}.mp4")) }, Modifier.heightIn(min = 48.dp), shape = MaterialTheme.shapes.medium) { Text("Share as cue sheet") }
            }
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete this set?") }, text = { Text("The tracklist is deleted. Recordings stay in Movies/SetCast.") },
        confirmButton = { TextButton({ app.sets.update { it.filterNot { s -> s.id == set.id } }; onClose() }) { Text("Delete") } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text("Cancel") } },
    )
}

// endregion
// region Settings

@Composable
fun SettingsScreen(app: SetCastApp) {
    val s by app.settings.flow.collectAsStateWithLifecycle()
    val state by app.engine.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun set(block: (Settings) -> Settings) = app.settings.update(block)
    var target by rememberSaveable { mutableStateOf("artwork") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val path = withContext(Dispatchers.IO) { Artwork.import(context, uri, target) }
            if (path == null) app.engine.alert("That image couldn't be opened")
            else if (target == "logo") set { it.copy(overlay = it.overlay.copy(logoPath = path, enabled = true)) }
            else set { it.copy(artworkPath = path) }
        }
    }
    fun pick(kind: String) { target = kind; picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }

    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 720.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall)
        Section("Quality") {
            if (state.busy) Hint("Stop streaming and recording to change quality.")
            Choices(VideoPreset.entries, s.preset, { it.label }, !state.busy) { p -> set { it.copy(preset = p) } }
            Hint("${s.preset.width}×${s.preset.height}, ${s.preset.fps} fps, ${s.preset.kbps} kbps. Mixcloud recommends 720p at 2500–3000 kbps.")
            Text("Audio", style = MaterialTheme.typography.labelLarge)
            Choices(listOf(192, 256, 320), s.audioKbps, { "$it kbps" }, !state.busy) { k -> set { it.copy(audioKbps = k) } }
            SwitchRow("Adapt to slow networks", "Lowers the picture first and never touches audio", s.adaptiveBitrate, !state.live) { on -> set { it.copy(adaptiveBitrate = on) } }
        }
        Section("Recording") {
            SwitchRow("Record while live", "Saves an MP4 in Movies/SetCast", s.recordWhileLive) { on -> set { it.copy(recordWhileLive = on) } }
        }
        Section("Artwork") {
            Hint("Shown when the picture source is Artwork. 16:9 images fit best.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton({ pick("artwork") }, Modifier.heightIn(min = 48.dp), shape = MaterialTheme.shapes.medium) { Text(if (s.artworkPath == null) "Choose image" else "Change image") }
                if (s.artworkPath != null) TextButton({ set { it.copy(artworkPath = null) } }, Modifier.heightIn(min = 48.dp), shape = MaterialTheme.shapes.medium) { Text("Remove") }
            }
        }
        Section("Text and logo") {
            val o = s.overlay
            fun overlay(block: (Overlay) -> Overlay) = set { it.copy(overlay = block(it.overlay)) }
            SwitchRow("Show on stream", null, o.enabled) { on -> overlay { it.copy(enabled = on) } }
            var title by rememberSaveable { mutableStateOf(o.title) }
            var sub by rememberSaveable { mutableStateOf(o.subtitle) }
            OutlinedTextField(title, { title = it; overlay { x -> x.copy(title = it) } }, Modifier.fillMaxWidth(), label = { Text("DJ or set name") }, singleLine = true)
            OutlinedTextField(sub, { sub = it; overlay { x -> x.copy(subtitle = it) } }, Modifier.fillMaxWidth(), label = { Text("Second line") }, singleLine = true)
            Choices(OverlayPosition.entries, o.position, { it.label }) { p -> overlay { it.copy(position = p) } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton({ pick("logo") }, Modifier.heightIn(min = 48.dp), shape = MaterialTheme.shapes.medium) { Text(if (o.logoPath == null) "Add logo" else "Change logo") }
                if (o.logoPath != null) TextButton({ overlay { it.copy(logoPath = null) } }, Modifier.heightIn(min = 48.dp), shape = MaterialTheme.shapes.medium) { Text("Remove") }
            }
        }
    }
}

// endregion
// region First run

@Composable
fun Onboarding(app: SetCastApp, actions: Actions, micGranted: Boolean) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    var key by remember { mutableStateOf("") }
    fun finish() = app.settings.update { it.copy(onboarded = true) }
    LaunchedEffect(micGranted) { if (step == 0 && micGranted) step = 1 }
    BackHandler(step > 0) { step-- }
    Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), Alignment.Center) {
        Column(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            when (step) {
                0 -> {
                    // Short windows, such as a phone held sideways, get a smaller banner so the button stays in view.
                    val short = LocalConfiguration.current.screenHeightDp < 480
                    Image(
                        painterResource(R.drawable.banner), "SetCast",
                        Modifier.heightIn(max = if (short) 56.dp else 220.dp).clip(MaterialTheme.shapes.medium),
                    )
                    Text("Stream your set to Mixcloud", style = MaterialTheme.typography.headlineMedium)
                    Text("SetCast needs the microphone permission for every audio input, including USB mixers. Notifications show when you're live.")
                    BigButton("Allow and continue") { actions.askPermissions() }
                    TextButton({ step = 1 }) { Text("Not now") }
                }
                1 -> {
                    Text("Add your stream key", style = MaterialTheme.typography.headlineMedium)
                    Text("Find it at mixcloud.com/live. It's encrypted on this device and never leaves it except to connect.")
                    SecretField("Mixcloud stream key", key) { key = it }
                    BigButton("Continue", key.isNotBlank()) { app.secrets.setStreamKey(MIXCLOUD_ID, key); step = 2 }
                    TextButton({ step = 2 }) { Text("Add it later") }
                }
                else -> {
                    val levels by app.engine.audio.levels.collectAsStateWithLifecycle()
                    val settings by app.settings.flow.collectAsStateWithLifecycle()
                    Text("Check your levels", style = MaterialTheme.typography.headlineMedium)
                    Text("Play something loud. Aim for the top of the green, and turn down if you see CLIP.")
                    StereoMeter(levels, Modifier.fillMaxWidth())
                    AudioControls(app, settings, actions, showGain = true)
                    BigButton("Done") { finish() }
                }
            }
        }
    }
}

@Composable
private fun BigButton(text: String, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, Modifier.fillMaxWidth().height(56.dp), enabled = enabled, shape = MaterialTheme.shapes.medium) { Text(text) }

// endregion
