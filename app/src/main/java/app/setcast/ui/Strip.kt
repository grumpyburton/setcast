package app.setcast.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.setcast.audio.Levels
import app.setcast.audio.SILENCE_DB
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Mixer scale: more room near 0 dB, where it matters. */
private val SCALE = listOf(0f to 1f, -6f to .8f, -12f to .6f, -24f to .4f, -40f to .2f, -60f to 0f)

fun meterPosition(db: Float): Float {
    if (db >= 0f) return 1f
    for (i in 0 until SCALE.size - 1) {
        val (hi, hp) = SCALE[i]; val (lo, lp) = SCALE[i + 1]
        if (db >= lo) return lp + (hp - lp) * (db - lo) / (hi - lo)
    }
    return 0f
}

/** Upright LED meters beside a gain fader, like the strip under a hand on the mixer. */
@Composable
fun ChannelStrip(levels: Levels, gainDb: Float, onGain: (Float) -> Unit, modifier: Modifier = Modifier) {
    val deck = LocalDeck.current
    var left by remember { mutableFloatStateOf(SILENCE_DB) }
    var right by remember { mutableFloatStateOf(SILENCE_DB) }
    var clipUntil by remember { mutableLongStateOf(0L) }
    var now by remember { mutableLongStateOf(0L) }
    LaunchedEffect(levels) {
        left = maxOf(levels.peakL, left - .8f)
        right = maxOf(levels.peakR, right - .8f)
        now = System.currentTimeMillis()
        if (levels.clipped) clipUntil = now + 3_000
    }
    val clipping = clipUntil > now
    val loudest = maxOf(left, right)
    Column(modifier.clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceContainer).padding(12.dp)) {
        Text(
            if (clipping) "CLIP · turn down" else "CLIP · clear",
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraSmall).background(if (clipping) deck.live else deck.well).padding(vertical = 6.dp),
            color = if (clipping) deck.onLive else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 1,
        )
        Row(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Meters(left, right, levels, Modifier.weight(1.6f).fillMaxHeight().clearAndSetSemantics {
                contentDescription = "Input level " + when {
                    clipping -> "too loud"
                    loudest < -50f -> "silent"
                    else -> "${loudest.roundToInt()} decibels"
                }
            })
            GainFader(gainDb, onGain, Modifier.weight(1f).fillMaxHeight())
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text("L  dB  R", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("%+.0f dB".format(gainDb), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun Meters(left: Float, right: Float, levels: Levels, modifier: Modifier) {
    val deck = LocalDeck.current
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    Canvas(modifier) {
        val middle = 26.dp.toPx()
        val bar = (size.width - middle) / 2
        val gap = 3.dp.toPx()
        val cells = (size.height / 13.dp.toPx()).toInt().coerceIn(12, 40)
        val h = (size.height - gap * (cells - 1)) / cells
        fun column(x: Float, peak: Float, rms: Float) {
            val p = meterPosition(peak); val body = meterPosition(maxOf(rms, peak - 6f))
            for (i in 0 until cells) {
                val at = (i + 1f) / cells
                val lit = when { at > .95f -> deck.live; at > .8f -> deck.warn; else -> deck.good }
                val isPeak = p >= at - .5f / cells && p < at + .5f / cells
                val on = isPeak || (body >= at - .5f / cells)
                drawRect(if (on) lit else deck.cellOff, Offset(x, size.height - (i + 1) * h - i * gap), Size(bar, h))
            }
        }
        column(0f, left, levels.rmsL)
        column(bar + middle, right, levels.rmsR)
        SCALE.forEach { (db, pos) ->
            val t = measurer.measure("${-db.roundToInt()}", style)
            val y = (size.height * (1 - pos) - t.size.height / 2f).coerceIn(0f, size.height - t.size.height)
            drawText(t, topLeft = Offset(bar + (middle - t.size.width) / 2, y))
        }
    }
}

private const val MAX_GAIN = 20f

/** Drag to set gain. Double tap returns to 0 dB. */
@Composable
private fun GainFader(gainDb: Float, onGain: (Float) -> Unit, modifier: Modifier) {
    val deck = LocalDeck.current
    var height by remember { mutableIntStateOf(1) }
    val cap = with(LocalDensity.current) { 48.dp.toPx() }
    var raw by remember { mutableFloatStateOf(gainDb) }
    val latest by rememberUpdatedState(onGain)
    LaunchedEffect(gainDb) { if (raw.roundToInt() != gainDb.roundToInt()) raw = gainDb }
    fun set(value: Float) { raw = value.coerceIn(-MAX_GAIN, MAX_GAIN); latest(raw.roundToInt().toFloat()) }
    Canvas(
        modifier.onSizeChanged { height = it.height }
            .draggable(rememberDraggableState { dy -> set(raw - dy / (height - cap).coerceAtLeast(1f) * MAX_GAIN * 2) }, Orientation.Vertical)
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { set(0f) }) }
            .semantics {
                contentDescription = "Gain"
                stateDescription = "${gainDb.roundToInt()} decibels"
                progressBarRangeInfo = ProgressBarRangeInfo(gainDb, -MAX_GAIN..MAX_GAIN)
                setProgress { set(it); true }
            },
    ) {
        val x = size.width - 24.dp.toPx()
        val track = 6.dp.toPx()
        drawRoundRect(deck.well, Offset(x - track / 2, 0f), Size(track, size.height), CornerRadius(track / 2))
        val zero = size.height / 2
        drawRect(Color(0xFF85827B), Offset(x - 14.dp.toPx(), zero - 1f), Size(28.dp.toPx(), 2f))
        val y = (size.height - cap) * (1 - (raw + MAX_GAIN) / (MAX_GAIN * 2))
        cap(deck, Offset(x - 22.dp.toPx(), y), Size(44.dp.toPx(), cap), horizontal = true)
    }
}

private fun DrawScope.cap(deck: DeckColors, at: Offset, size: Size, horizontal: Boolean) {
    val r = CornerRadius(4.dp.toPx())
    drawRoundRect(Color(0x66000000), at + Offset(0f, 3.dp.toPx()), size, r)
    drawRoundRect(deck.cap, at, size, r)
    val line = 3.dp.toPx()
    if (horizontal) drawRect(deck.capLine, Offset(at.x, at.y + size.height / 2 - line / 2), Size(size.width, line))
    else drawRect(deck.capLine, Offset(at.x + size.width / 2 - line / 2, at.y), Size(line, size.height))
}

private const val HOLD_MS = 1_500

/**
 * Slide right to go live. To end, pull left and keep it there; letting go springs back on air.
 * Accessibility services get plain actions instead of the gesture.
 */
@Composable
fun Crossfader(live: Boolean, onGoLive: () -> Unit, onEnd: () -> Unit, modifier: Modifier = Modifier) {
    val deck = LocalDeck.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val position = remember { Animatable(if (live) 1f else 0f) }
    val hold = remember { Animatable(0f) }
    var travel by remember { mutableFloatStateOf(1f) }
    var holding by remember { mutableStateOf<Job?>(null) }
    val isLive by rememberUpdatedState(live)
    val go by rememberUpdatedState(onGoLive)
    val end by rememberUpdatedState(onEnd)
    val capWidth = 96.dp
    val capPx = with(LocalDensity.current) { capWidth.toPx() }
    LaunchedEffect(live) { hold.snapTo(0f); position.animateTo(if (live) 1f else 0f, spring()) }

    fun release() {
        holding?.cancel(); holding = null
        scope.launch {
            if (!isLive && position.value > .85f) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                go()
                delay(300) // Stays put if the stream started, otherwise returns.
            }
            launch { hold.animateTo(0f, tween(150)) }
            position.animateTo(if (isLive) 1f else 0f, spring())
        }
    }
    val drag = rememberDraggableState { dx ->
        scope.launch { position.snapTo((position.value + dx / travel).coerceIn(0f, 1f)) }
        val atOff = position.value < .12f
        if (isLive && atOff && holding == null) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            holding = scope.launch {
                hold.animateTo(1f, tween(HOLD_MS, easing = LinearEasing))
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                end()
            }
        } else if (!atOff && holding != null) {
            holding?.cancel(); holding = null
            scope.launch { hold.animateTo(0f, tween(150)) }
        }
    }
    Column(
        modifier.clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceContainer)
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = if (live) "On air. End set" else "Off air. Go live"
                onClick(if (live) "End set" else "Go live") { if (isLive) end() else go(); true }
            }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val dim = MaterialTheme.colorScheme.onSurfaceVariant
        val on = MaterialTheme.colorScheme.onSurface
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text("OFF", style = MaterialTheme.typography.labelMedium, color = if (live) dim else on)
            Text(
                when {
                    hold.value > 0f -> "Keep holding to end"
                    live -> "Pull left and hold to end"
                    else -> "Slide right to go live"
                },
                style = MaterialTheme.typography.labelMedium, color = dim,
            )
            Text("ON AIR", style = MaterialTheme.typography.labelMedium, color = if (live) on else dim)
        }
        Box(
            Modifier.fillMaxWidth().height(60.dp).clip(MaterialTheme.shapes.small).background(deck.well)
                .onSizeChanged { travel = (it.width - capPx).coerceAtLeast(1f) }
                .drawBehind { drawRect(deck.live.copy(alpha = .6f), size = Size(size.width * hold.value, size.height)) }
                .draggable(drag, Orientation.Horizontal, onDragStopped = { release() }),
            contentAlignment = if (live) Alignment.CenterStart else Alignment.CenterEnd,
        ) {
            Text(
                if (live) "END SET" else "GO LIVE  ›", Modifier.padding(horizontal = 20.dp),
                style = MaterialTheme.typography.titleMedium, color = if (live) on else MaterialTheme.colorScheme.primary,
            )
            Canvas(Modifier.fillMaxSize()) {
                val pad = 4.dp.toPx()
                cap(deck, Offset(position.value * (size.width - capPx) + pad, pad), Size(capPx - pad * 2, size.height - pad * 2 - 2.dp.toPx()), horizontal = false)
            }
        }
    }
}

enum class Led { OFF, ON, ALERT, RETRY }

/** Retry is striped and off is hollow, so state doesn't rely on colour. */
@Composable
fun Led(state: Led) {
    val deck = LocalDeck.current
    Canvas(Modifier.size(10.dp, 22.dp)) {
        when (state) {
            Led.OFF -> drawRect(deck.well)
            Led.ON -> drawRect(deck.good)
            Led.ALERT -> drawRect(deck.live)
            Led.RETRY -> { drawRect(deck.well); for (i in 0..3) drawRect(deck.warn, Offset(0f, i * 6.dp.toPx()), Size(size.width, 3.dp.toPx())) }
        }
    }
}

/** A pad with a label above its current value. */
@Composable
fun Tile(label: String, value: String, modifier: Modifier = Modifier, lead: @Composable () -> Unit, onClick: () -> Unit) {
    val edge = LocalDeck.current.edge
    Row(
        modifier.heightIn(min = 56.dp).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainer)
            .drawBehind { drawRect(edge, Offset(0f, size.height - 2.dp.toPx()), Size(size.width, 2.dp.toPx())) }
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(24.dp), Alignment.Center) { lead() }
        Spacer(Modifier.width(10.dp))
        Column {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text(value, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
