package app.setcast.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.setcast.R

/** A message the app shows, or a symptom, and what to do about it. */
private class Fix(val problem: String, val answer: String)

private class Topic(
    val title: String,
    val summary: String,
    val icon: ImageVector,
    val steps: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
    val fixes: List<Fix> = emptyList(),
    /** Phone and tablet versions share a name; Android picks one by screen width. */
    @param:DrawableRes val image: Int? = null,
    val imageText: String = "",
)

/** Works offline. The wording must match the labels on the screens it describes. */
private val topics = listOf(
    Topic(
        "Get ready to stream", "Stream key, sound, picture", Icons.Rounded.RocketLaunch,
        steps = listOf(
            "Sign in at mixcloud.com/live and copy your stream key. Going live needs a Mixcloud Pro account.",
            "Open Servers, tap Mixcloud, paste the key and tap Save.",
            "Open Live. Tap AUDIO and choose your mixer.",
            "Play a loud track and set the gain so the meters peak near the top of the green.",
            "Tap PICTURE and choose what viewers see.",
        ),
        notes = listOf("You're ready when Mixcloud says READY on the Live screen."),
        image = R.drawable.help_ready, imageText = "The Live screen, ready to stream",
    ),
    Topic(
        "Connect your mixer", "USB, wired or another app", Icons.Rounded.Usb,
        steps = listOf(
            "Plug the mixer or audio interface into the USB port. To charge at the same time, use a powered hub.",
            "On Live, tap AUDIO and choose the mixer by name.",
            "If Channels appears, choose the pair that carries your main mix.",
            "Play something and check that the meters move.",
        ),
        notes = listOf(
            "To stream from a DJ app on this device, choose Another app and accept Android's prompt. Some apps block this, which gives silence.",
            "If the mixer is unplugged mid-set, the stream carries on with silence. Plug it back in and the sound returns.",
        ),
    ),
    Topic(
        "Set your level", "Loud, but not distorted", Icons.Rounded.GraphicEq,
        steps = listOf(
            "Play the loudest part of a track at the volume you'll use.",
            "Drag the gain fader until the meters peak near the top of the green.",
            "If you see CLIP, turn the gain down.",
        ),
        notes = listOf("Leave Limiter on under AUDIO. It stops sudden peaks from distorting."),
        image = R.drawable.help_level, imageText = "Meters peaking near the top of the green, beside the gain fader",
    ),
    Topic(
        "Choose the picture", "Camera, artwork or YouTube", Icons.Rounded.Videocam,
        steps = listOf(
            "On Live, tap PICTURE.",
            "Choose Artwork, Camera, USB camera or YouTube.",
            "Check the preview. It shows what viewers will see.",
        ),
        notes = listOf(
            "Artwork: choose your image in Settings. 16:9 images fit best.",
            "Camera: hold a phone sideways so the picture fills the screen.",
            "YouTube: paste a link and tap Use this video. It plays without sound, so viewers hear only your set. Use only videos you have permission to stream.",
        ),
        image = R.drawable.help_picture, imageText = "The Picture choices",
    ),
    Topic(
        "Add your name and logo", "Text over the picture", Icons.Rounded.Title,
        steps = listOf(
            "Open Settings and find Text and logo.",
            "Turn on Show on stream.",
            "Enter your DJ or set name, and a second line if you want one.",
            "Choose a corner. Tap Add logo to use an image too.",
        ),
        image = R.drawable.help_overlay, imageText = "Text and logo in Settings",
    ),
    Topic(
        "Go live and end your set", "The slider at the bottom", Icons.Rounded.Sensors,
        steps = listOf(
            "On Live, drag the slider all the way right.",
            "Wait for ON AIR. The server line shows LIVE when Mixcloud is receiving you.",
            "To end, drag the slider left and hold it there for 1.5 seconds.",
        ),
        notes = listOf(
            "If you let go early, the set stays on air.",
            "You can use other apps while you're live. The notification shows your status and has a Stop button, which ends the set at once.",
            "If the connection drops, SetCast reconnects by itself.",
        ),
        image = R.drawable.help_onair, imageText = "The Live screen while on air",
    ),
    Topic(
        "Record your set", "Saved on this device", Icons.Rounded.FiberManualRecord,
        steps = listOf(
            "On Live, tap the REC tile.",
            "Leave Record while live on to record every stream.",
            "To record without going live, tap Record without streaming. Tap the tile again to stop.",
        ),
        notes = listOf("Recordings are MP4 files in Movies/SetCast. You need at least 2 GB free to start."),
        image = R.drawable.help_record, imageText = "The Recording choices",
    ),
    Topic(
        "Mark and share tracks", "Build a tracklist as you play", Icons.Rounded.Flag,
        steps = listOf(
            "While you're live or recording, tap MARK TRACK as each track starts.",
            "Tap a track in the tracklist to name it, now or after the set.",
            "After the set, open Sets and choose it.",
            "Tap Share as text to paste the tracklist elsewhere, or Share as cue sheet for software that reads cue files.",
        ),
        image = R.drawable.help_tracks, imageText = "A set with its recording and tracklist",
    ),
    Topic(
        "Stream to more than one place", "Any RTMP server", Icons.Rounded.Dns,
        steps = listOf(
            "Open Servers and tap Add another server.",
            "Enter a name, the server address and the stream key, then tap Save.",
            "Turn on every server you want to use.",
        ),
        notes = listOf(
            "Each server uses its own share of your upload speed.",
            "If one server fails, the others keep going.",
        ),
        image = R.drawable.help_servers, imageText = "A new server, filled in",
    ),
    Topic(
        "Fix a problem", "What each message means", Icons.Rounded.Build,
        fixes = listOf(
            Fix("The meters don't move", "Check the input under AUDIO, then the mixer's output and the gain. If your mixer isn't listed, unplug it and plug it back in."),
            Fix("AUDIO · CHECK", "Tap the tile to see why. Another app needs your permission again each time SetCast restarts."),
            Fix("Audio input lost", "Reconnect the mixer. If the device isn't charging either, check the hub and its power."),
            Fix("Stream key refused, or already in use", "Copy the key again from mixcloud.com/live and save it under Servers. Make sure nothing else is streaming with it."),
            Fix("RETRYING", "SetCast is reconnecting. Check your Wi-Fi or mobile data."),
            Fix("Slow network", "The picture is reduced so the sound stays clear. Move closer to the router, or choose a lower quality in Settings before your next set."),
            Fix("No sound from the other app", "Check that it's playing. Some apps block capture. Use a mixer instead."),
            Fix("Preview paused to save battery", "SetCast stops the preview after 5 minutes without a touch. Tap anywhere to bring it back. It never pauses while you're live or recording."),
            Fix("Camera unavailable", "Close other apps that use the camera, then choose Camera again."),
            Fix("This video can't be embedded", "Its owner doesn't allow it. Choose another video."),
            Fix("Not recording: less than 2 GB of storage free", "Free some space, then start recording again."),
        ),
    ),
)

@Composable
fun HelpScreen(layout: Layout) {
    var selected by rememberSaveable { mutableStateOf<Int?>(null) }
    val current = selected ?: if (layout == Layout.TABLET) 0 else null
    ListDetail(layout, current != null, { selected = null }, list = {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(8.dp)) {
            HelpHeader()
            topics.forEachIndexed { i, topic ->
                Surface(
                    onClick = { selected = i }, shape = MaterialTheme.shapes.medium,
                    color = if (layout == Layout.TABLET && i == current) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(topic.icon, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(16.dp))
                        Column {
                            Text(topic.title, style = MaterialTheme.typography.titleMedium)
                            Hint(topic.summary)
                        }
                    }
                }
            }
        }
    }, detail = { current?.let { key(it) { TopicDetail(topics[it], layout) { selected = null } } } })
}

@Composable
private fun HelpHeader() {
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        // The record is nearly black, so the logo needs a light tile.
        Image(
            painterResource(R.drawable.logo), null,
            Modifier.size(36.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.onSurface),
        )
        Text("Help", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
        Hint("SetCast $version")
    }
}

@Composable
private fun TopicDetail(topic: Topic, layout: Layout, onClose: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 720.dp),
        Arrangement.spacedBy(16.dp),
    ) {
        DetailBar(topic.title, layout, onClose)
        topic.steps.forEachIndexed { i, step ->
            Row {
                Box(Modifier.size(28.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.primary), Alignment.Center) {
                    Text("${i + 1}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimary)
                }
                Spacer(Modifier.width(14.dp))
                Text(step, Modifier.weight(1f).padding(top = 2.dp), style = MaterialTheme.typography.bodyLarge)
            }
        }
        if (topic.image != null) Image(
            painterResource(topic.image), topic.imageText,
            Modifier.heightIn(max = 420.dp).clip(MaterialTheme.shapes.medium),
        )
        topic.notes.forEach { Hint(it) }
        topic.fixes.forEach {
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
                Text(it.problem, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                Text(it.answer, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
