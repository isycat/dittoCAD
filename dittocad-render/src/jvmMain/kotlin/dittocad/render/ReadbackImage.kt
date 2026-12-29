package dittocad.render

import dittocad.viewport.ModelFrame
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Data
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.util.concurrent.Executors

/** How many frames are kept: the newest, and the ones before it a recorded frame of the window may still draw. */
private const val KEPT_FRAMES = 3

/**
 * The model view drawn by the GPU off-screen and shown on a Skia canvas: a frame is drawn only when what it shows
 * changed, read straight into a pixel buffer, and wrapped as an image without copying it. Asked for the same frame
 * again, as when the window redraws for anything else, it draws the image it has.
 *
 * The window may draw an image after the next one is made: on a resize, a move to another screen or a change of scale
 * it redraws what it recorded earlier. So each frame has its own buffer and image, and neither is closed or written
 * again until [KEPT_FRAMES] newer frames have been made.
 */
class ReadbackImage {
    private val view = OffscreenView()

    private val stats = FrameStats.of("readback")

    /** Held while a frame is made, so one is made at a time. */
    private val making = Any()

    /** The frames kept, oldest first; the last is the frame drawn last. Guarded by this. */
    private val kept = ArrayDeque<Kept>()

    /** How many frames the GPU has drawn since this was made. */
    var frames = 0
        private set

    /** How many times the window has asked for a frame other than the one made last, since this was made. */
    var asked = 0
        private set

    /** How many body meshes the GPU has been given since this was made. */
    val uploads: Int get() = view.uploads

    /** How many shaders have been made for bodies since this was made: the same few however many bodies are drawn. */
    val bodyShaders: Int get() = view.bodyShaders

    /** How many of the passes that make bloom the last frame ran: none where it is off or nothing glows. */
    val bloomPasses: Int get() = view.bloomPasses

    /** How many times the faces' states have been given to the GPU since this was made. */
    val stateUploads: Int get() = view.stateUploads

    /** How many faces' states have been written since this was made: those of faces whose colour, finish or mark changed. */
    val faceStateWrites: Int get() = view.faceStateWrites

    /** The frame to draw next, where one waits for the frame being drawn; guarded by this. */
    private var waiting: Pair<ModelFrame, () -> Unit>? = null

    /** Whether a frame is being drawn off the calling thread; guarded by this. */
    private var drawing = false

    /** What failed last as a frame [drawMade] asked for was made, where one did. */
    @Volatile
    var failure: Throwable? = null
        private set

    /** How many frames [drawMade] has had made off the calling thread since this was made. */
    @Volatile
    var made = 0
        private set

    /** Whether a frame [drawMade] asked for is being made off the calling thread, or waits to be. */
    val busy: Boolean get() = synchronized(this) { drawing }

    /**
     * Waits until no frame [drawMade] asked for is being made or waits to be: each made, its [ready] called. Never
     * called on the thread frames are made on.
     */
    fun awaitMade() {
        synchronized(this) {
            while (drawing) (this as Object).wait()
        }
    }

    /**
     * Whether the image [drawMade] drew last was another frame's standing in for the one asked, or nothing where none
     * could: the frame asked is still being made. What is drawn is that frame's own once this is false.
     */
    @Volatile
    var standingIn = false
        private set

    /** Draws [frame] at the canvas's origin, one canvas pixel to a pixel of the frame, on the calling thread. */
    fun draw(canvas: Canvas, frame: ModelFrame) {
        canvas.drawImage(imageOf(frame), 0f, 0f)
    }

    /**
     * Draws the frame made last at the canvas's origin, where it is of [frame]'s owner, and has [frame] made off the calling thread where it differs,
     * calling [ready] from that thread when it is. Frames asked for while one is made wait, and only the last of them
     * is made: the caller never waits for the GPU.
     */
    fun drawMade(canvas: Canvas, frame: ModelFrame, ready: () -> Unit) {
        val image = synchronized(this) {
            standingIn = kept.lastOrNull()?.drawn != FrameKey(frame)
            if (standingIn) {
                waiting = frame to ready
                asked++
                if (!drawing) {
                    drawing = true
                    makers.execute(::makeWaiting)
                }
            }
            // The frame made last stands in for this one while it is made, where it is of the same view: another
            // document's model is never shown in this one's place (report 387).
            kept.lastOrNull()?.takeIf { it.drawn?.owner === frame.owner }?.image
        }
        image?.let { canvas.drawImage(it, 0f, 0f) }
    }

    /**
     * Makes the frames waiting, the last asked for each time, until none waits. Where making one fails, that is kept
     * ([failure]), the frames still waiting are made at the next ask, and what failed is the thread's to report.
     */
    private fun makeWaiting() {
        var ended = false
        try {
            while (true) {
                val (frame, ready) = synchronized(this) {
                    waiting.also { waiting = null } ?: run {
                        ended = true
                        drawing = false
                        (this as Object).notifyAll()
                        return
                    }
                }
                val image = runCatching { imageOf(frame) }
                image.exceptionOrNull()?.let { failure = it } ?: made++
                ready()
                image.getOrThrow()
            }
        } finally {
            if (!ended) {
                synchronized(this) {
                    drawing = false
                    (this as Object).notifyAll()
                }
            }
        }
    }

    /**
     * [frame] as a picture with pixels of its own, to be kept or written to a file: it stays as it is once newer frames
     * are made and once this is gone, which [imageOf]'s does not.
     */
    fun pictureOf(frame: ModelFrame): Image = synchronized(making) {
        imageOf(frame)
        Image.makeFromBitmap(synchronized(this) { kept.last() }.pixels)
    }

    /**
     * [frame] as an image: drawn anew only where it differs from the frame drawn last. One frame is made at a time; the
     * frames kept are guarded by this only while they change, so the window never waits for the GPU to see them. Its
     * pixels are this one's and go with it: a picture that outlives it is asked of [pictureOf].
     */
    fun imageOf(frame: ModelFrame): Image = synchronized(making) {
        val key = FrameKey(frame)
        synchronized(this) { kept.lastOrNull()?.takeIf { it.drawn == key }?.image }?.let { return it }
        val (width, height) = frame.framing.width to frame.framing.height
        val buffer = synchronized(this) { bufferOf(width, height) }
        view.draw(frame, checkNotNull(buffer.peekPixels()).addr, buffer.rowBytes)
        val image = Image.makeRaster(
            buffer.imageInfo,
            Data.makeWithoutCopy(checkNotNull(buffer.peekPixels()).addr, buffer.rowBytes * height, buffer),
            buffer.rowBytes,
        )
        stats?.count()
        synchronized(this) {
            frames++
            // Only the frame drawn last is asked what it was drawn for: the ones before keep their pixels alone, so
            // none holds a scene past its use, as a drag's steps were, their meshes with them.
            kept.lastOrNull()?.drawn = null
            kept.addLast(Kept(buffer, image, key))
        }
        image
    }

    /**
     * A buffer of [width] by [height] pixels no frame kept uses: the oldest frame's, where [KEPT_FRAMES] are kept and it
     * is the right size, its image closed; otherwise a new one.
     */
    private fun bufferOf(width: Int, height: Int): Bitmap {
        val oldest = if (kept.size >= KEPT_FRAMES) kept.removeFirst() else null
        oldest?.image?.close()
        if (oldest != null && oldest.pixels.width == width && oldest.pixels.height == height) return oldest.pixels
        oldest?.pixels?.close()
        return Bitmap().apply {
            check(allocPixels(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE))) {
                "no memory for a $width by $height frame"
            }
        }
    }

    private companion object {
        /** The thread frames are made on, off the window's. */
        val makers = Executors.newSingleThreadExecutor { Thread(it, "model frames").apply { isDaemon = true } }
    }

    /** A frame kept: its pixels, the image over them, and what it was drawn for. */
    private class Kept(val pixels: Bitmap, val image: Image, var drawn: FrameKey?)
}
