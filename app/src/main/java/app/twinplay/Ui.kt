package app.twinplay

import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.Canvas
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import java.util.Locale
import kotlin.math.roundToInt

private val Accent = Color(0xFF8AB4FF)
private val Panel = Color(0xFF141414)

private val TwinColors: ColorScheme = darkColorScheme(
    primary = Accent,
    onPrimary = Color(0xFF0A1A33),
    background = Color.Black,
    surface = Panel,
    onSurface = Color.White,
    secondaryContainer = Color(0xFF2B3A55),
    onSecondaryContainer = Color.White
)

@Composable
fun TwinTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = TwinColors, content = content)
}

@Composable
fun TwinApp(vm: TwinViewModel) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .safeDrawingPadding()
    ) {
        if (vm.loadedA && vm.loadedB) PlayerScreen(vm) else PickScreen(vm)
    }
}

// ============================================================================
// Pick screen
// ============================================================================

@Composable
fun PickScreen(vm: TwinViewModel) {
    val pickA = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.load(Slot.A, uri)
    }
    val pickB = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.load(Slot.B, uri)
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            "TwinPlay",
            color = Color.White,
            fontSize = 36.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Play two videos at once, frame-synced with audio, to compare them.",
            color = Color(0xFFB0B0B0),
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(32.dp))
        SlotButton("A", vm.nameA, vm.loadedA) { pickA.launch(arrayOf("video/*")) }
        Spacer(Modifier.height(12.dp))
        SlotButton("B", vm.nameB, vm.loadedB) { pickB.launch(arrayOf("video/*")) }
        vm.errorText?.let {
            Spacer(Modifier.height(16.dp))
            Text(it, color = Color(0xFFFF8A80), textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun SlotButton(label: String, name: String, loaded: Boolean, onClick: () -> Unit) {
    val text = if (loaded) "Video $label: $name" else "Choose video $label"
    if (loaded) {
        OutlinedButton(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
        ) { Text(text, maxLines = 1) }
    } else {
        Button(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
        ) { Text(text) }
    }
}

// ============================================================================
// Player screen
// ============================================================================

@Composable
fun PlayerScreen(vm: TwinViewModel) {
    Column(Modifier.fillMaxSize()) {
        LayoutBar(vm)
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            VideoStage(vm)
            if (vm.isBuffering && vm.userPlay) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(32.dp),
                    strokeWidth = 3.dp,
                    color = Accent
                )
            }
        }
        Controls(vm)
    }
}

@Composable
private fun LayoutBar(vm: TwinViewModel) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        LayoutMode.entries.forEach { mode ->
            FilterChip(
                selected = vm.layoutMode == mode,
                onClick = { vm.setLayout(mode) },
                label = { Text(mode.label) }
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Stage: the video area for each layout
// ---------------------------------------------------------------------------

@Composable
private fun VideoStage(vm: TwinViewModel) {
    when (vm.layoutMode) {
        LayoutMode.SIDE -> Row(Modifier.fillMaxSize()) {
            Cell(vm, Modifier.weight(1f).fillMaxHeight()) {
                VideoLayer(vm, Slot.A)
                Badge("A", vm.nameA, Alignment.TopStart)
            }
            Spacer(Modifier.width(2.dp))
            Cell(vm, Modifier.weight(1f).fillMaxHeight()) {
                VideoLayer(vm, Slot.B)
                Badge("B", vm.nameB, Alignment.TopStart)
            }
        }

        LayoutMode.STACK -> Column(Modifier.fillMaxSize()) {
            Cell(vm, Modifier.weight(1f).fillMaxWidth()) {
                VideoLayer(vm, Slot.A)
                Badge("A", vm.nameA, Alignment.TopStart)
            }
            Spacer(Modifier.height(2.dp))
            Cell(vm, Modifier.weight(1f).fillMaxWidth()) {
                VideoLayer(vm, Slot.B)
                Badge("B", vm.nameB, Alignment.TopStart)
            }
        }

        LayoutMode.WIPE -> WipeStage(vm)
        LayoutMode.FLIP -> FlipStage(vm)
    }
}

/** A clipped cell that handles shared pinch-zoom / pan / double-tap-reset. */
@Composable
private fun Cell(
    vm: TwinViewModel,
    modifier: Modifier,
    onTap: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val currentTap by rememberUpdatedState(onTap)
    Box(
        modifier
            .clipToBounds()
            .background(Color(0xFF050505))
            .pointerInput(Unit) {
                detectTransformGestures { centroid, pan, gestureZoom, _ ->
                    vm.transform(
                        centroid.x, centroid.y, gestureZoom, pan.x, pan.y,
                        size.width.toFloat(), size.height.toFloat()
                    )
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = { vm.resetZoom() },
                    onTap = { currentTap?.invoke() }
                )
            }
    ) {
        this.content()
    }
}

/** One video, letterboxed, with the shared zoom/pan applied. */
@Composable
private fun VideoLayer(vm: TwinViewModel, slot: Slot, modifier: Modifier = Modifier) {
    val player = if (slot == Slot.A) vm.playerA else vm.playerB
    val videoSize = if (slot == Slot.A) vm.sizeA else vm.sizeB
    Box(
        modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = vm.zoom
                scaleY = vm.zoom
                translationX = vm.panX * this.size.width
                translationY = vm.panY * this.size.height
            },
        contentAlignment = Alignment.Center
    ) {
        VideoSurface(player, ratioOf(videoSize))
    }
}

private fun ratioOf(size: VideoSize): Float {
    if (size.width <= 0 || size.height <= 0) return 16f / 9f
    return size.width * size.pixelWidthHeightRatio / size.height
}

@Composable
private fun VideoSurface(player: ExoPlayer, ratio: Float) {
    val context = LocalContext.current
    val textureView = remember { TextureView(context) }
    DisposableEffect(player, textureView) {
        player.setVideoTextureView(textureView)
        onDispose { player.clearVideoTextureView(textureView) }
    }
    AndroidView(
        factory = { textureView },
        modifier = Modifier.aspectRatio(ratio)
    )
}

@Composable
private fun BoxScope.Badge(
    label: String,
    name: String,
    alignment: Alignment
) {
    Row(
        Modifier
            .align(alignment)
            .padding(6.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0x99000000))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = Accent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        if (name.isNotEmpty()) {
            Spacer(Modifier.width(6.dp))
            Text(
                name,
                color = Color.White,
                fontSize = 11.sp,
                maxLines = 1,
                modifier = Modifier.widthIn(max = 140.dp)
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Wipe: A on the left of the divider, B on the right
// ---------------------------------------------------------------------------

private class RightOfShape(private val fraction: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rectangle(Rect(size.width * fraction, 0f, size.width, size.height))
}

@Composable
private fun WipeStage(vm: TwinViewModel) {
    var fraction by remember { mutableFloatStateOf(0.5f) }
    var widthPx by remember { mutableIntStateOf(1) }
    val handleHalfPx = with(LocalDensity.current) { 22.dp.toPx() }

    Cell(vm, Modifier.fillMaxSize().onSizeChanged { widthPx = it.width.coerceAtLeast(1) }) {
        VideoLayer(vm, Slot.A)
        Box(
            Modifier
                .fillMaxSize()
                .clip(RightOfShape(fraction))
        ) {
            VideoLayer(vm, Slot.B)
        }
        Badge("A", vm.nameA, Alignment.TopStart)
        Badge("B", vm.nameB, Alignment.TopEnd)

        // Divider + drag handle
        Box(
            Modifier
                .fillMaxHeight()
                .width(44.dp)
                .offset { IntOffset((fraction * widthPx - handleHalfPx).roundToInt(), 0) }
                .pointerInput(widthPx) {
                    detectHorizontalDragGestures { change, dragAmount ->
                        change.consume()
                        // keep a sliver of each side visible so neither TextureView is ever fully hidden
                        fraction = (fraction + dragAmount / widthPx).coerceIn(0.004f, 0.996f)
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .width(2.dp)
                    .background(Color.White)
            )
            Box(
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color.White),
                contentAlignment = Alignment.Center
            ) {
                Text("◀▶", color = Color.Black, fontSize = 11.sp)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Flip: tap to toggle between A and B on the very same frame
// ---------------------------------------------------------------------------

@Composable
private fun FlipStage(vm: TwinViewModel) {
    var showB by remember { mutableStateOf(false) }
    Cell(vm, Modifier.fillMaxSize(), onTap = { showB = !showB }) {
        VideoLayer(vm, Slot.A)
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = if (showB) 1f else 0.004f } // never exactly 0: a hidden TextureView stops consuming frames and would stall that player
        ) {
            VideoLayer(vm, Slot.B)
        }
        if (showB) Badge("B", vm.nameB, Alignment.TopStart) else Badge("A", vm.nameA, Alignment.TopStart)
        Text(
            "Tap to flip A / B",
            color = Color(0x99FFFFFF),
            fontSize = 11.sp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(6.dp)
        )
    }
}

// ============================================================================
// Controls
// ============================================================================

@Composable
private fun Controls(vm: TwinViewModel) {
    var expanded by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxWidth()
            .background(Panel)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        // Timeline
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(fmt(vm.positionMs - vm.rangeLo), color = Color.White, fontSize = 12.sp)
            Slider(
                value = vm.positionMs.toFloat(),
                onValueChange = {
                    vm.beginScrub()
                    vm.scrubTo(it.toLong())
                },
                onValueChangeFinished = { vm.endScrub() },
                valueRange = vm.rangeLo.toFloat()..maxOf(vm.rangeHi, vm.rangeLo + 1).toFloat(),
                enabled = vm.ready,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp)
            )
            Text(fmt(vm.rangeHi - vm.rangeLo), color = Color.White, fontSize = 12.sp)
        }

        if (vm.noOverlap) {
            Text(
                "The two videos don't overlap with this offset. Adjust the offset below.",
                color = Color(0xFFFFB74D),
                fontSize = 12.sp
            )
        }
        vm.errorText?.let { Text(it, color = Color(0xFFFF8A80), fontSize = 12.sp) }

        // Transport
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(onClick = { vm.stepFrame(-1) }, enabled = vm.ready, contentPadding = Compact) {
                Text("◀ Frame", fontSize = 12.sp)
            }
            Box(
                Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(if (vm.ready) Accent else Color(0xFF3A3A3A))
                    .clickable(enabled = vm.ready) { vm.togglePlay() },
                contentAlignment = Alignment.Center
            ) {
                PlayPauseIcon(playing = vm.userPlay, color = Color(0xFF0A1A33))
            }
            OutlinedButton(onClick = { vm.stepFrame(1) }, enabled = vm.ready, contentPadding = Compact) {
                Text("Frame ▶", fontSize = 12.sp)
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = { vm.toggleLoop() }) {
                Text(if (vm.loopEnabled) "Loop: on" else "Loop: off", fontSize = 12.sp)
            }
            TextButton(onClick = { vm.cycleAudio() }) { Text(vm.audioMode.label, fontSize = 12.sp) }
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "Sync & more ▲" else "Sync & more ▼", fontSize = 12.sp)
            }
        }

        if (expanded) Options(vm)
    }
}

@Composable
private fun Options(vm: TwinViewModel) {
    val pickA = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.load(Slot.A, uri)
    }
    val pickB = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.load(Slot.B, uri)
    }

    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 220.dp)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Offset
        val off = vm.offsetMs
        val offsetText = when {
            off > 0 -> "+$off ms (B ahead)"
            off < 0 -> "$off ms (B behind)"
            else -> "0 ms"
        }
        Text("B timing: $offsetText", color = Color.White, fontSize = 13.sp)
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf(-100L, -10L, -1L).forEach { d ->
                OutlinedButton(onClick = { vm.nudgeOffset(d) }, contentPadding = Compact) { Text("$d") }
            }
            OutlinedButton(onClick = { vm.setOffset(0) }, contentPadding = Compact) { Text("Reset") }
            listOf(1L, 10L, 100L).forEach { d ->
                OutlinedButton(onClick = { vm.nudgeOffset(d) }, contentPadding = Compact) { Text("+$d") }
            }
        }

        // Speed
        Text("Speed", color = Color.White, fontSize = 13.sp)
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(0.25f, 0.5f, 1f, 1.5f, 2f).forEach { s ->
                FilterChip(
                    selected = vm.speed == s,
                    onClick = { vm.setPlaybackRate(s) },
                    label = { Text(speedLabel(s)) }
                )
            }
        }

        // Sync health + zoom
        Text("Sync drift: ${vm.driftMs} ms", color = Color(0xFFB0B0B0), fontSize = 12.sp)
        if (vm.zoom > 1.01f) {
            OutlinedButton(onClick = { vm.resetZoom() }, contentPadding = Compact) {
                Text("Reset zoom (${String.format(Locale.US, "%.1f", vm.zoom)}x)")
            }
        } else {
            Text("Pinch to zoom both videos together, double-tap to reset", color = Color(0xFFB0B0B0), fontSize = 12.sp)
        }

        // Replace videos
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { pickA.launch(arrayOf("video/*")) }, contentPadding = Compact) { Text("Change A") }
            OutlinedButton(onClick = { pickB.launch(arrayOf("video/*")) }, contentPadding = Compact) { Text("Change B") }
        }
    }
}

private val Compact = PaddingValues(horizontal = 10.dp, vertical = 6.dp)

private fun speedLabel(s: Float): String =
    if (s == s.toInt().toFloat()) "${s.toInt()}x" else "${s}x"

private fun fmt(ms: Long): String {
    val v = ms.coerceAtLeast(0L)
    val minutes = v / 60_000
    val seconds = (v / 1000) % 60
    val hundredths = (v % 1000) / 10
    return String.format(Locale.US, "%d:%02d.%02d", minutes, seconds, hundredths)
}

@Composable
private fun PlayPauseIcon(playing: Boolean, color: Color) {
    Canvas(Modifier.size(28.dp)) {
        val w = size.width
        val h = size.height
        if (playing) {
            val barW = w * 0.28f
            drawRoundRect(color, Offset(w * 0.14f, h * 0.1f), Size(barW, h * 0.8f), CornerRadius(3f, 3f))
            drawRoundRect(color, Offset(w * 0.58f, h * 0.1f), Size(barW, h * 0.8f), CornerRadius(3f, 3f))
        } else {
            val path = Path().apply {
                moveTo(w * 0.22f, h * 0.1f)
                lineTo(w * 0.9f, h * 0.5f)
                lineTo(w * 0.22f, h * 0.9f)
                close()
            }
            drawPath(path, color)
        }
    }
}
