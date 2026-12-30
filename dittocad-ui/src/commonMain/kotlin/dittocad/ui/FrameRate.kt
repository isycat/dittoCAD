package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import toolkit.ui.Label
import toolkit.ui.LocalColors
import toolkit.ui.LocalType
import kotlin.math.roundToInt

/**
 * How fast the model's frames reach the screen, as the viewport's top left shows it: the frames shown in the last half
 * second, and what each cost, named by the way frames are drawn [path].
 *
 * Where the window shows pictures the GPU drew for it ([shown], the desktop), a frame is one the window took to show,
 * and its costs are the window's thread's working time a frame and the GPU's time to finish a picture ([gpu]): the
 * model's own drawing on the CPU is a small part of a frame, and a readout of it alone showed 1 ms while the window drew
 * 90 frames a second (2026-12-13). Elsewhere ([record], the browser) a frame is one presented, with its drawing time.
 *
 * Counted where each comes, a few array writes; given to the interface at most four times a second, and not at all
 * while it is not [shown]. Nothing is drawn while no frame is: the readout stays at the last frame's.
 */
class FrameRate(private val path: String) {
    /** Whether the readout shows: while it does not, frames are not counted. */
    @kotlin.concurrent.Volatile var shown = false

    /** What the readout says, once a frame has been counted. */
    internal val readout = mutableStateOf<Readout?>(null)

    private val ends = LongArray(WINDOW_FRAMES)
    private val busy = LongArray(WINDOW_FRAMES)
    private var head = 0
    private var count = 0
    private var lastPublished = 0L
    private var smoothedNanos = 0.0

    /** The GPU's time to finish a picture, smoothed, in nanoseconds; negative until one is told. */
    @kotlin.concurrent.Volatile private var gpuNanos = -1.0

    /** Counts a frame presented at [endNanos] that took [drawNanos] to draw: called on the frames' thread, one at a time. */
    fun record(endNanos: Long, drawNanos: Long) {
        if (!counted()) return
        smoothedNanos = if (count == 0) drawNanos.toDouble() else smoothedNanos * EMA_KEEP + drawNanos * EMA_NEW
        add(endNanos, 0L)
        val fps = publishable(endNanos) ?: return
        readout.value = Readout(fps, tenths(smoothedNanos), path)
    }

    /**
     * Counts a picture of the model the window took to show in a frame at [atNanos], its thread having worked
     * [windowNanos] in all by then: called on the window's thread, one at a time.
     */
    fun shown(atNanos: Long, windowNanos: Long) {
        if (!counted()) return
        add(atNanos, windowNanos)
        val fps = publishable(atNanos) ?: return
        val (frames, worked) = sinceOldest(atNanos)
        val gpu = gpuNanos
        readout.value = Readout(
            fps,
            0,
            path,
            window = if (frames > 0) tenths(worked.toDouble() / frames) else null,
            gpu = if (gpu >= 0.0) tenths(gpu) else null,
        )
    }

    /** The GPU took [nanos] to finish a picture after it was given it: called on a thread of the GPU's, one at a time. */
    fun gpu(nanos: Long) {
        val before = gpuNanos
        gpuNanos = if (before < 0.0) nanos.toDouble() else before * EMA_KEEP + nanos * EMA_NEW
    }

    private fun counted(): Boolean {
        if (shown) return true
        count = 0
        gpuNanos = -1.0
        return false
    }

    private fun add(atNanos: Long, windowNanos: Long) {
        ends[head] = atNanos
        busy[head] = windowNanos
        head = (head + 1) % WINDOW_FRAMES
        if (count < WINDOW_FRAMES) count++
    }

    /** The frames a second over the last half second, where a readout is due at [now]; null where it is not. */
    private fun publishable(now: Long): Int? {
        if (now - lastPublished < PUBLISH_INTERVAL_NANOS && readout.value != null) return null
        lastPublished = now
        val cutoff = now - HORIZON_NANOS
        var recent = 0
        var oldest = now
        for (i in 0 until count) {
            val t = ends[i]
            if (t >= cutoff) {
                recent++
                if (t < oldest) oldest = t
            }
        }
        val span = (now - oldest).coerceAtLeast(1L) / NANOS_PER_SECOND
        return if (recent >= 2 && span > MIN_SPAN_SECONDS) ((recent - 1) / span).roundToInt() else 0
    }

    /** The frames since the oldest in the last half second, and the window's working time over them. */
    private fun sinceOldest(now: Long): Pair<Int, Long> {
        val cutoff = now - HORIZON_NANOS
        val newest = (head - 1 + WINDOW_FRAMES) % WINDOW_FRAMES
        var oldest = newest
        var frames = 0
        for (back in 1 until count) {
            val i = (newest - back + WINDOW_FRAMES) % WINDOW_FRAMES
            if (ends[i] < cutoff) break
            oldest = i
            frames++
        }
        return frames to (busy[newest] - busy[oldest])
    }

    private fun tenths(nanos: Double): Int = (nanos / NANOS_PER_TENTH_MS).roundToInt()

    /**
     * A readout: frames a second; a frame's drawing time, in tenths of a millisecond, where frames are presented
     * ([record]); the window's working time a frame and the GPU's time a picture, in tenths of a millisecond, where the
     * window shows pictures drawn for it ([shown]), null where not yet known; and the way frames are drawn.
     */
    @Immutable
    internal data class Readout(val fps: Int, val tenthsOfMs: Int, val path: String, val window: Int? = null, val gpu: Int? = null) {
        val text: String
            get() = if (window == null && gpu == null) {
                Language.spoken.fpsReadout(fps.toString(), ms(tenthsOfMs), path)
            } else {
                Language.spoken.fpsReadoutShown(fps.toString(), window?.let(::ms) ?: UNKNOWN, gpu?.let(::ms) ?: UNKNOWN, path)
            }

        private fun ms(tenths: Int) = "${tenths / TENTHS_PER_MS}.${tenths % TENTHS_PER_MS}"
    }

    private companion object {
        const val WINDOW_FRAMES = 256
        const val HORIZON_NANOS = 500_000_000L
        const val PUBLISH_INTERVAL_NANOS = 250_000_000L
        const val NANOS_PER_SECOND = 1_000_000_000.0
        const val NANOS_PER_TENTH_MS = 100_000.0
        const val TENTHS_PER_MS = 10
        const val MIN_SPAN_SECONDS = 0.001
        const val EMA_KEEP = 0.85
        const val EMA_NEW = 0.15

        /** What stands for a time not yet measured. */
        const val UNKNOWN = "–"
    }
}

/**
 * The frame rate's readout at the viewport's top left, as ditto3D's: small accent mono text on a halo of the window's
 * colour. Its own scope, so a new readout composes it alone and nothing round it.
 */
@Composable
internal fun FrameRateReadout(rate: FrameRate, modifier: Modifier = Modifier) {
    val text = rate.readout.value?.text ?: return
    val colors = LocalColors.current
    Label(
        text = text,
        style = TextStyle(
            fontFamily = LocalType.current.mono.fontFamily,
            fontSize = READOUT_FONT_SP.sp,
            color = colors.accent,
            shadow = Shadow(color = colors.window.copy(alpha = READOUT_HALO_ALPHA), offset = Offset.Zero, blurRadius = READOUT_HALO_PX),
        ),
        color = colors.accent,
        modifier = modifier.graphicsLayer(),
    )
}

private const val READOUT_FONT_SP = 11f
private const val READOUT_HALO_ALPHA = 0.90f
private const val READOUT_HALO_PX = 4f
