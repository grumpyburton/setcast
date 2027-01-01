package app.setcast.ui

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.setcast.audio.Levels
import app.setcast.audio.SILENCE_DB
import app.setcast.stream.LiveEngine
import kotlin.math.roundToInt

@Composable
fun Preview(engine: LiveEngine, modifier: Modifier = Modifier) {
    val state by engine.state.collectAsStateWithLifecycle()
    Box(modifier.aspectRatio(16f / 9f).clip(MaterialTheme.shapes.medium)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                SurfaceView(context).apply {
                    contentDescription = "Stream preview"
                    // Scaled to fit by the system. Otherwise each layout change, such as a notice appearing,
                    // would resize the surface and restart the picture source.
                    holder.setFixedSize(1280, 720)
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) = Unit
                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) =
                            engine.attachPreview(holder.surface, width, height)
                        override fun surfaceDestroyed(holder: SurfaceHolder) = engine.detachPreview()
                    })
                }
            },
        )
        // Any touch in the app resumes it. This is clickable for screen readers, which don't send touches.
        if (state.previewPaused) Surface(engine::onTouch, Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(16.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                Text("Preview paused to save battery", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                Text("Tap to resume", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun Float.onScale() = ((this + 60f) / 60f).coerceIn(0f, 1f)

/** Peak bar with an RMS core. Levels rise at once and fall slowly, like a mixer's LEDs. */
@Composable
fun StereoMeter(levels: Levels, modifier: Modifier = Modifier) {
    val deck = LocalDeck.current
    var left by remember { mutableFloatStateOf(SILENCE_DB) }
    var right by remember { mutableFloatStateOf(SILENCE_DB) }
    var clipUntil by remember { mutableLongStateOf(0L) }
    var now by remember { mutableLongStateOf(0L) }
    LaunchedEffect(levels) {
        left = maxOf(levels.peakL, left - 1.2f)
        right = maxOf(levels.peakR, right - 1.2f)
        now = System.currentTimeMillis()
        if (levels.clipped) clipUntil = now + 2_000
    }
    val clipping = clipUntil > now
    val loudest = maxOf(left, right)
    Column(
        modifier.clearAndSetSemantics {
            contentDescription = "Input level " + when {
                clipping -> "too loud"
                loudest < -50 -> "silent"
                else -> "${loudest.roundToInt()} decibels"
            }
        },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        listOf(Triple("L", left, levels.rmsL), Triple("R", right, levels.rmsR)).forEach { (name, peak, rms) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.width(18.dp), style = Numeric, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Canvas(Modifier.weight(1f).height(14.dp)) {
                    val cells = 48
                    val gap = 2.dp.toPx()
                    val w = (size.width - gap * (cells - 1)) / cells
                    for (i in 0 until cells) {
                        val at = (i + 1f) / cells
                        val db = at * 60f - 60f
                        val on = when { db > -3f -> deck.live; db > -12f -> deck.warn; else -> deck.good }
                        val color = when {
                            at <= rms.onScale() -> on
                            at <= peak.onScale() -> on.copy(alpha = .55f)
                            else -> deck.cellOff
                        }
                        drawRect(color, Offset(i * (w + gap), 0f), Size(w, size.height))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 18.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                if (loudest <= -60f) "No signal" else "Peak ${loudest.roundToInt()} dB",
                style = Numeric, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (clipping) Text("CLIP · turn gain down", style = Numeric.copy(fontWeight = FontWeight.Bold), color = deck.live)
        }
    }
}

@Composable
fun Section(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        content()
    }
}

@Composable
fun SwitchRow(title: String, detail: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DeckSwitch(checked, enabled)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> Choices(options: List<T>, selected: T, label: (T) -> String, enabled: Boolean = true, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach {
            FilterChip(
                selected = it == selected, enabled = enabled, onClick = { onSelect(it) }, modifier = Modifier.heightIn(min = 48.dp),
                label = { Text(label(it), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
}

/** A chunky block switch. The parent row handles taps and accessibility. */
@Composable
fun DeckSwitch(on: Boolean, enabled: Boolean = true) {
    val deck = LocalDeck.current
    val x by animateFloatAsState(if (on) 1f else 0f, label = "switch")
    Canvas(Modifier.size(56.dp, 36.dp).alpha(if (enabled) 1f else .45f)) {
        val r = CornerRadius(5.dp.toPx())
        drawRoundRect(if (on) Color(0xFF1F6B36) else deck.well, cornerRadius = r)
        val pad = 4.dp.toPx(); val w = 20.dp.toPx()
        drawRoundRect(
            if (on) deck.cap else Color(0xFF8E8C87), Offset(pad + (size.width - w - pad * 2) * x, pad), Size(w, size.height - pad * 2), r,
        )
    }
}
