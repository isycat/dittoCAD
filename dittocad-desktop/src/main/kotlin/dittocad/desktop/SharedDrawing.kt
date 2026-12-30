package dittocad.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import com.isycat.editormodule.extension.LocalDocumentShown
import de.fabmax.kool.platform.headless.SharedFrames
import dittocad.kernel.math.Transform
import dittocad.render.DrawnFrame
import dittocad.render.FrameTarget
import dittocad.render.Lacking
import dittocad.render.SurfaceView
import dittocad.ui.FrameRate
import dittocad.ui.NotDrawn
import dittocad.viewport.Camera
import dittocad.viewport.ModelFrame
import dittocad.viewport.Smoothing
import kotlinx.coroutines.channels.Channel
import toolkit.pictures.SharedPictures
import toolkit.ui.host.SharedView
import toolkit.ui.host.showNewerPictures
import java.util.IdentityHashMap

/**
 * The model drawn into pictures the host's interface shows in its window ([SharedView]): the GPU draws each frame into
 * one on the frames' thread, on the same GPU as the interface, which takes the newest finished as each window frame
 * starts, publishes its camera to overlays before layout, and draws it under what the viewport draws over it. Nothing
 * is read back, and the window's own thread draws nothing of the model.
 *
 * Measured headless on an RTX 4080 (2026-12-08), kool's frames of 1920 x 1080 into an OpenGL context: 0.74 ms a frame
 * shared, where reading each back and uploading it took 3.05 ms.
 */
internal fun sharedDrawing(): ViewedSurface = SharedSurface()

/** What the viewport says where this computer gives no graphics to draw the model with. */
private const val NO_GRAPHICS_TITLE = "dittoCAD can't use the graphics of this computer to draw the model."
private const val NO_GRAPHICS_HELP =
    "It needs a graphics card with Vulkan. Update the graphics driver, then start dittoCAD again. Everything else works, saving too."

/** What it says while graphics that worked are gone, until they are back. */
private const val GRAPHICS_STOPPED_TITLE = "The graphics of this computer stopped, so the model can't be drawn."
private const val GRAPHICS_STOPPED_HELP =
    "Nothing you did is lost, and saving works. The model comes back by itself once the graphics do; if it does not, " +
        "save, then start dittoCAD again."

/** Where [Pictures] takes finished shared pictures from: [FrameTarget.Shared] in the app, a fake in tests. */
internal interface PictureSource {
    val finished: Long

    fun resize(width: Int, height: Int)

    fun takeNewer(): FrameTarget.Taken?

    fun release(picture: SharedFrames.Picture)
}

private class TargetSource(private val target: FrameTarget.Shared) : PictureSource {
    override val finished: Long get() = target.finished

    override fun resize(width: Int, height: Int) = target.resize(width, height)

    override fun takeNewer(): FrameTarget.Taken? = target.takeNewer()

    override fun release(picture: SharedFrames.Picture) = target.release(picture)
}

private class SharedSurface : ViewedSurface {
    private val target = FrameTarget.Shared()
    private val ready = Channel<Unit>(Channel.CONFLATED)

    private fun wakeForPicture() {
        ready.trySend(Unit)
        showNewerPictures()
    }

    override val frameRate = FrameRate(PATH)
    override val view = SurfaceView(target).also { made ->
        // The interface takes each finished picture as its next frame starts, and draws only when something has changed.
        made.presented = ::wakeForPicture
        made.lacks = { lacking = it }
    }

    /** Why there is no GPU to draw with now, which the viewport says; null while there is one. */
    private var lacking: Lacking? by mutableStateOf(null)
    override val draws: Boolean get() = lacking == null
    private val gpuTimes: (Long) -> Unit = frameRate::gpu
    private val pictures = Pictures(
        TargetSource(target),
        view::again,
        took = {
            // A frame is a picture the window took to show: what reaches the screen, with what the window and GPU spent on it.
            target.listen(if (frameRate.shown) gpuTimes else null)
            frameRate.shown(System.nanoTime(), WindowWork.nanos)
        },
        requestNext = ::wakeForPicture,
    )

    override fun warmUp(smoothing: Smoothing) = view.warmUp(smoothing)

    override fun describe() = "${target.describe()}, ${pictures.taken} taken by the interface"

    override fun draw(canvas: org.jetbrains.skia.Canvas, frame: ModelFrame, ready: () -> Unit) = view.show(frame, null, ready)

    override fun shownCamera(owner: Any, frame: Transform): Camera? =
        pictures.shownFrame?.takeIf { it.owner === owner && it.frame == frame }?.camera

    @Composable
    override fun Host(modifier: Modifier) = when (lacking) {
        null -> {
            if (LocalDocumentShown.current) {
                LaunchedEffect(pictures) {
                    if (pictures.hasNewer()) ready.trySend(Unit)
                    while (true) {
                        ready.receive()
                        withFrameNanos { pictures.takeForFrame() }
                    }
                }
            }
            SharedView(pictures, modifier)
        }
        Lacking.NEVER_HAD -> NotDrawn(NO_GRAPHICS_TITLE, NO_GRAPHICS_HELP, modifier)
        Lacking.STOPPED -> NotDrawn(GRAPHICS_STOPPED_TITLE, GRAPHICS_STOPPED_HELP, modifier)
    }

    private companion object {
        /** How the frame rate's readout names this way of drawing: into pictures the interface shares, nothing read back. */
        const val PATH = "Shared"
    }
}

/**
 * kool's shared pictures ([SharedFrames]) as the host's interface takes them ([SharedPictures]): each the same picture
 * every time it is taken, as the interface imports each once; the view laid out anew draws its last frame again at the
 * new size ([again]).
 *
 * Each picture is taken in [takeForFrame] as the window's frame starts (before composition and layout) and held until
 * [takeNewer] hands that exact picture to [SharedView]'s draw pass, while [shownFrame] publishes its camera to overlays
 * so sizes, handles and sketch lines match the picture drawn on screen (CAD-143).
 */
internal class Pictures(
    private val source: PictureSource,
    private val again: () -> Unit,
    /** Told on the window's thread of each picture it takes to show. */
    private val took: () -> Unit,
    /** Asked for another window frame when a picture finished while one was still waiting to be drawn. */
    private val requestNext: () -> Unit = {},
) : SharedPictures {
    private val wrapped = IdentityHashMap<SharedFrames.Picture, Picture>()

    /** The picture taken at frame start, waiting for [SharedView]'s draw pass to show it. */
    private var pending: Picture? = null

    /** How many pictures [takeForFrame] has prepared for [SharedView]: what [SharedView] watches to invalidate draw. */
    @Volatile private var prepared = 0L

    /** The [PictureSource.finished] serial seen when [takeForFrame] last took from [source]. */
    private var seenFinished = 0L

    /** The view and camera of the picture shown in this window frame, read by Compose overlays before layout and draw. */
    var shownFrame: DrawnFrame? by mutableStateOf(null)
        private set

    /** How many pictures the interface took to show. */
    @Volatile var taken = 0
        private set

    /** Whether [source] has finished a picture beyond the last one [takeForFrame] took. */
    fun hasNewer(): Boolean = source.finished != seenFinished

    override fun resize(width: Int, height: Int) {
        source.resize(width, height)
        again()
    }

    override val finished: Long get() = prepared

    /**
     * Takes the newest finished picture as the window's frame starts, updating [shownFrame] before composition and
     * layout so overlays and [SharedView] show the same picture in this frame. On the window's thread.
     */
    fun takeForFrame() {
        // Keep an unconsumed picture until SharedView draws it so its Vulkan semaphores are waited on and signalled.
        if (pending != null) return
        seenFinished = source.finished
        val newer = source.takeNewer() ?: return
        taken++
        took()
        val picture = synchronized(wrapped) {
            // Those retired never come again: the interface imported them as it took them.
            wrapped.keys.removeAll { it.retired && it !== newer.picture }
            wrapped.getOrPut(newer.picture) { Picture(newer.picture) }
        }
        pending = picture
        // Warm-up frames carry no owner; keep the last real view's camera rather than clearing it.
        newer.drawn?.let { shownFrame = it }
        prepared++
    }

    override fun takeNewer(): SharedPictures.Picture? {
        val ready = pending
        if (ready != null) {
            pending = null
            if (source.finished != seenFinished) requestNext()
            return ready
        }
        if (source.finished != seenFinished) requestNext()
        return null
    }

    override fun release(picture: SharedPictures.Picture) {
        source.release((picture as Picture).made)
    }

    private class Picture(val made: SharedFrames.Picture) : SharedPictures.Picture {
        override val width: Int get() = made.width
        override val height: Int get() = made.height
        override val memorySize: Long get() = made.memorySize
        override val retired: Boolean get() = made.retired

        // Asked for once, and closed by the interface once no view shows the picture any more.
        override fun takeHandles(): SharedPictures.Handles = made.takeHandles().let { SharedPictures.Handles(it[0], it[1], it[2]) }
    }
}
