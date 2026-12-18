package app.twinplay

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToLong

enum class Slot { A, B }

enum class AudioMode(val label: String) {
    A("Audio: A"),
    B("Audio: B"),
    BOTH("Audio: A + B"),
    MUTE("Muted");

    fun next(): AudioMode = entries[(ordinal + 1) % entries.size]
}

enum class LayoutMode(val label: String) {
    SIDE("Side by side"),
    STACK("Stacked"),
    WIPE("Wipe"),
    FLIP("Flip")
}

private data class Span(val lo: Long, val hi: Long)

/**
 * Owns the two players and keeps them locked together.
 *
 * Time model: "common time" t is always expressed on video A's timeline.
 * Video B is shifted by [offsetMs]: B position = t + offsetMs.
 * The playable range is the overlap of both videos after the shift.
 *
 * Sync strategy (runs every [TICK_MS]):
 *  - Both players only run when BOTH are ready (one buffering pauses both).
 *  - The player whose audio is being heard is the master (audio clock is the
 *    smoothest); the other one is the follower.
 *  - Small drift is corrected by nudging the follower's speed by up to 5 %.
 *  - Large drift (> [HARD_SEEK_MS]) is corrected by re-seeking the follower.
 */
class TwinViewModel(app: Application) : AndroidViewModel(app) {

    val playerA: ExoPlayer = createPlayer(app, handleAudioFocus = true)
    val playerB: ExoPlayer = createPlayer(app, handleAudioFocus = false)

    // ---- UI state ----------------------------------------------------------
    var loadedA by mutableStateOf(false)
        private set
    var loadedB by mutableStateOf(false)
        private set
    var nameA by mutableStateOf("")
        private set
    var nameB by mutableStateOf("")
        private set

    /** What the user wants (play pressed). Actual playback also waits for buffering. */
    var userPlay by mutableStateOf(false)
        private set
    var isBuffering by mutableStateOf(false)
        private set
    var ready by mutableStateOf(false)
        private set
    var noOverlap by mutableStateOf(false)
        private set

    var positionMs by mutableLongStateOf(0L)
        private set
    var rangeLo by mutableLongStateOf(0L)
        private set
    var rangeHi by mutableLongStateOf(1L)
        private set

    var offsetMs by mutableLongStateOf(0L)
        private set
    var speed by mutableFloatStateOf(1f)
        private set
    var loopEnabled by mutableStateOf(false)
        private set
    var audioMode by mutableStateOf(AudioMode.A)
        private set
    var layoutMode by mutableStateOf(LayoutMode.SIDE)
        private set

    /** How far the follower currently is from where it should be (for display). */
    var driftMs by mutableLongStateOf(0L)
        private set

    var sizeA by mutableStateOf(VideoSize.UNKNOWN)
        private set
    var sizeB by mutableStateOf(VideoSize.UNKNOWN)
        private set

    var errorText by mutableStateOf<String?>(null)
        private set

    // Shared zoom / pan (pan is a fraction of the cell size)
    var zoom by mutableFloatStateOf(1f)
        private set
    var panX by mutableFloatStateOf(0f)
        private set
    var panY by mutableFloatStateOf(0f)
        private set

    // ---- internals ---------------------------------------------------------
    private val handler = Handler(Looper.getMainLooper())
    private var scrubbing = false
    private var needsInitialSeek = false
    private var released = false

    private val masterIsA: Boolean get() = audioMode != AudioMode.B

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (released) return
            tick()
            handler.postDelayed(this, TICK_MS)
        }
    }

    init {
        playerA.addListener(listenerFor(Slot.A))
        playerB.addListener(listenerFor(Slot.B))
        applyAudio()
        handler.post(tickRunnable)
    }

    // ---- loading -----------------------------------------------------------
    fun load(slot: Slot, uri: Uri) {
        pause()
        errorText = null
        val player = player(slot)
        player.setMediaItem(MediaItem.fromUri(uri))
        player.prepare()
        player.playWhenReady = false
        val name = displayName(getApplication<Application>(), uri)
        when (slot) {
            Slot.A -> {
                nameA = name
                loadedA = true
                sizeA = VideoSize.UNKNOWN
            }
            Slot.B -> {
                nameB = name
                loadedB = true
                sizeB = VideoSize.UNKNOWN
            }
        }
        ready = false
        needsInitialSeek = true
        resetZoom()
    }

    /** Go back to the picker screen (keeps the other video loaded). */
    fun unload(slot: Slot) {
        pause()
        val player = player(slot)
        player.stop()
        player.clearMediaItems()
        when (slot) {
            Slot.A -> {
                loadedA = false
                nameA = ""
            }
            Slot.B -> {
                loadedB = false
                nameB = ""
            }
        }
        ready = false
    }

    // ---- transport ---------------------------------------------------------
    fun togglePlay() {
        if (userPlay) pause() else play()
    }

    fun play() {
        val span = computeSpan() ?: return
        if (commonTime() >= span.hi - 100) seekCommon(span.lo)
        userPlay = true
    }

    fun pause() {
        userPlay = false
        setPlayWhenReady(false)
    }

    fun beginScrub() {
        scrubbing = true
    }

    fun scrubTo(t: Long) {
        seekCommon(t)
    }

    fun endScrub() {
        scrubbing = false
    }

    fun stepFrame(direction: Int) {
        if (computeSpan() == null) return
        pause()
        val fps = playerA.videoFormat?.frameRate?.takeIf { it > 0f } ?: 30f
        val frameMs = 1000.0 / fps
        val t = commonTime()
        // Aim at the middle of the neighbouring frame interval so rounding never
        // lands on the same frame twice.
        val index = floor(t / frameMs).toLong()
        val target = ((index + direction) * frameMs + frameMs / 2.0).roundToLong()
        seekCommon(target)
    }

    fun setPlaybackRate(rate: Float) {
        speed = rate
        setSpeedOn(playerA, rate)
        setSpeedOn(playerB, rate)
    }

    fun toggleLoop() {
        loopEnabled = !loopEnabled
    }

    fun cycleAudio() {
        audioMode = audioMode.next()
        applyAudio()
    }

    fun setLayout(mode: LayoutMode) {
        layoutMode = mode
        resetZoom()
    }

    // ---- sync offset -------------------------------------------------------
    /** Positive = B is further along than A at the same moment ("B ahead"). */
    fun nudgeOffset(deltaMs: Long) = setOffset(offsetMs + deltaMs)

    fun setOffset(ms: Long) {
        val t = commonTime() // measured with the old offset
        offsetMs = ms.coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS)
        if (computeSpan() != null) seekCommon(t)
    }

    // ---- zoom --------------------------------------------------------------
    fun transform(
        centroidX: Float,
        centroidY: Float,
        gestureZoom: Float,
        panPxX: Float,
        panPxY: Float,
        width: Float,
        height: Float
    ) {
        if (width <= 0f || height <= 0f) return
        val s = zoom
        val ns = (s * gestureZoom).coerceIn(1f, MAX_ZOOM)
        val cx = centroidX - width / 2f
        val cy = centroidY - height / 2f
        var tx = panX * width
        var ty = panY * height
        tx = cx - (cx - tx) * ns / s + panPxX
        ty = cy - (cy - ty) * ns / s + panPxY
        val maxX = (ns - 1f) / 2f
        zoom = ns
        panX = (tx / width).coerceIn(-maxX, maxX)
        panY = (ty / height).coerceIn(-maxX, maxX)
    }

    fun resetZoom() {
        zoom = 1f
        panX = 0f
        panY = 0f
    }

    // ---- engine ------------------------------------------------------------
    private fun player(slot: Slot) = if (slot == Slot.A) playerA else playerB

    private fun commonTime(): Long =
        if (masterIsA) playerA.currentPosition else playerB.currentPosition - offsetMs

    private fun durationsKnown(): Boolean {
        val dA = playerA.duration
        val dB = playerB.duration
        return dA != C.TIME_UNSET && dB != C.TIME_UNSET && dA > 0 && dB > 0
    }

    private fun computeSpan(): Span? {
        if (!durationsKnown()) return null
        val lo = maxOf(0L, -offsetMs)
        val hi = minOf(playerA.duration, playerB.duration - offsetMs)
        return if (hi > lo) Span(lo, hi) else null
    }

    private fun seekCommon(t: Long) {
        val span = computeSpan()
        val tt = if (span != null) t.coerceIn(span.lo, span.hi) else t.coerceAtLeast(0L)
        playerA.seekTo(tt)
        playerB.seekTo((tt + offsetMs).coerceAtLeast(0L))
        positionMs = tt
    }

    private fun setPlayWhenReady(value: Boolean) {
        if (playerA.playWhenReady != value) playerA.playWhenReady = value
        if (playerB.playWhenReady != value) playerB.playWhenReady = value
    }

    private fun setSpeedOn(player: ExoPlayer, value: Float) {
        if (abs(player.playbackParameters.speed - value) > 0.0005f) {
            player.setPlaybackSpeed(value)
        }
    }

    private fun applyAudio() {
        when (audioMode) {
            AudioMode.A -> {
                playerA.volume = 1f
                playerB.volume = 0f
            }
            AudioMode.B -> {
                playerA.volume = 0f
                playerB.volume = 1f
            }
            AudioMode.BOTH -> {
                playerA.volume = 0.7f
                playerB.volume = 0.7f
            }
            AudioMode.MUTE -> {
                playerA.volume = 0f
                playerB.volume = 0f
            }
        }
    }

    private fun tick() {
        val bothLoaded = loadedA && loadedB
        val sa = playerA.playbackState
        val sb = playerB.playbackState
        isBuffering = bothLoaded && (sa == Player.STATE_BUFFERING || sb == Player.STATE_BUFFERING)

        val span = computeSpan()
        noOverlap = bothLoaded && durationsKnown() && span == null
        if (!bothLoaded || span == null) {
            ready = false
            setPlayWhenReady(false)
            return
        }
        ready = true
        rangeLo = span.lo
        rangeHi = span.hi

        if (needsInitialSeek && sa == Player.STATE_READY && sb == Player.STATE_READY) {
            needsInitialSeek = false
            seekCommon(span.lo)
        }

        if (userPlay) {
            val t = commonTime()
            val reachedEnd = sa == Player.STATE_ENDED || sb == Player.STATE_ENDED || t >= span.hi - 20
            if (reachedEnd && !needsInitialSeek) {
                if (loopEnabled) {
                    seekCommon(span.lo)
                } else {
                    pause()
                    positionMs = span.hi
                }
                return
            }
            val bothReady = sa == Player.STATE_READY && sb == Player.STATE_READY
            setPlayWhenReady(bothReady)
            if (bothReady) {
                correctDrift(t)
            } else {
                setSpeedOn(playerA, speed)
                setSpeedOn(playerB, speed)
            }
        } else {
            setPlayWhenReady(false)
            setSpeedOn(playerA, speed)
            setSpeedOn(playerB, speed)
        }

        if (!scrubbing) {
            positionMs = commonTime().coerceIn(span.lo, span.hi)
        }
    }

    private fun correctDrift(t: Long) {
        val master = if (masterIsA) playerA else playerB
        val follower = if (masterIsA) playerB else playerA
        setSpeedOn(master, speed)

        val target = if (masterIsA) t + offsetMs else t
        val drift = follower.currentPosition - target
        val absDrift = abs(drift)
        driftMs = drift

        when {
            absDrift > HARD_SEEK_MS -> {
                follower.seekTo(target.coerceAtLeast(0L))
                setSpeedOn(follower, speed)
            }
            absDrift > SOFT_MS -> {
                // Follower ahead (drift > 0) -> slow it down, behind -> speed it up.
                val factor = (1.0 - drift / 2000.0).coerceIn(0.95, 1.05)
                setSpeedOn(follower, (speed * factor).toFloat())
            }
            absDrift <= SETTLED_MS -> setSpeedOn(follower, speed)
            // between SETTLED_MS and SOFT_MS: leave the current correction as is
        }
    }

    private fun listenerFor(slot: Slot) = object : Player.Listener {
        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (slot == Slot.A) sizeA = videoSize else sizeB = videoSize
        }

        override fun onPlayerError(error: PlaybackException) {
            val which = if (slot == Slot.A) "Video A" else "Video B"
            errorText = "$which can't be played (${error.errorCodeName})"
            pause()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady &&
                (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ||
                    reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY)
            ) {
                pause()
            }
        }
    }

    override fun onCleared() {
        released = true
        handler.removeCallbacksAndMessages(null)
        playerA.release()
        playerB.release()
        super.onCleared()
    }

    companion object {
        private const val TICK_MS = 40L
        private const val HARD_SEEK_MS = 120L
        private const val SOFT_MS = 12L
        private const val SETTLED_MS = 6L
        private const val MAX_OFFSET_MS = 60_000L
        private const val MAX_ZOOM = 10f

        private fun createPlayer(context: Context, handleAudioFocus: Boolean): ExoPlayer {
            val renderers = DefaultRenderersFactory(context).setEnableDecoderFallback(true)
            val player = ExoPlayer.Builder(context, renderers)
                .setHandleAudioBecomingNoisy(true)
                .build()
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                handleAudioFocus
            )
            player.setSeekParameters(SeekParameters.EXACT)
            player.repeatMode = Player.REPEAT_MODE_OFF
            return player
        }

        private fun displayName(context: Context, uri: Uri): String {
            val fromProvider = runCatching {
                context.contentResolver.query(
                    uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
            }.getOrNull()
            return fromProvider ?: uri.lastPathSegment ?: "video"
        }
    }
}
