package dittocad.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import de.fabmax.kool.platform.headless.SharedFrames
import dittocad.render.FrameTarget
import dittocad.render.Lacking
import dittocad.render.SurfaceView
import dittocad.ui.FrameRate
import dittocad.ui.NotDrawn
import dittocad.viewport.ModelFrame
import dittocad.viewport.Smoothing
import toolkit.pictures.SharedPictures
import toolkit.ui.host.SharedView
import toolkit.ui.host.showNewerPictures
import java.util.IdentityHashMap

/**
 * The model drawn into pictures the host's interface shows in its window ([SharedView]): the GPU draws each frame into
 * one on the frames' thread, on the same GPU as the interface, which shows the newest finished under what the viewport
 * draws over it. Nothing is read back, and the window's own thread draws nothing of the model.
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

private class SharedSurface : ViewedSurface {
    private val target = FrameTarget.Shared()
    override val frameRate = FrameRate(PATH)
    override val view = SurfaceView(target).also { made ->
        // The interface draws again once a picture is finished: it draws only when something has changed.
        made.presented = ::showNewerPictures
        made.lacks = { lacking = it }
    }

    /** Why there is no GPU to draw with now, which the viewport says; null while there is one. */
    private var lacking: Lacking? by mutableStateOf(null)
    override val draws: Boolean get() = lacking == null
    private val gpuTimes: (Long) -> Unit = frameRate::gpu
    private val pictures = Pictures(target, view::again) {
        // A frame is a picture the window took to show: what reaches the screen, with what the window and GPU spent on it.
        target.listen(if (frameRate.shown) gpuTimes else null)
        frameRate.shown(System.nanoTime(), WindowWork.nanos)
    }

    override fun warmUp(smoothing: Smoothing) = view.warmUp(smoothing)

    override fun describe() = "${target.describe()}, ${pictures.taken} taken by the interface, ${pictures.describeHandles()}"

    override fun draw(canvas: org.jetbrains.skia.Canvas, frame: ModelFrame, ready: () -> Unit) = view.show(frame, null, ready)

    @Composable
    override fun Host(modifier: Modifier) = when (lacking) {
        null -> SharedView(pictures, modifier)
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
 */
private class Pictures(
    private val target: FrameTarget.Shared,
    private val again: () -> Unit,
    /** Told on the window's thread of each picture it takes to show. */
    private val took: () -> Unit,
) : SharedPictures {
    private val wrapped = IdentityHashMap<SharedFrames.Picture, Picture>()

    private val shared = SharedHandles(WindowsHandles, HandleClosing.of(System.getenv(HandleClosing.VARIABLE)))

    /** How the pictures' handles stand ([SharedHandles.describe]). */
    fun describeHandles() = shared.describe()

    /** How many pictures the interface took to show. */
    @Volatile var taken = 0
        private set

    override fun resize(width: Int, height: Int) {
        target.resize(width, height)
        again()
    }

    override val finished: Long get() = target.finished

    override fun takeNewer(): SharedPictures.Picture? {
        val newer = target.takeNewer() ?: return null
        shared.next()
        taken++
        took()
        return synchronized(wrapped) {
            // Those retired never come again: the interface imported them as it took them.
            wrapped.values.removeAll { old -> (old.made.retired && old.made !== newer).also { if (it) old.handles.retire() } }
            wrapped.getOrPut(newer) { Picture(newer) }
        }
    }

    override fun release(picture: SharedPictures.Picture) {
        target.release((picture as Picture).made)
    }

    private inner class Picture(val made: SharedFrames.Picture) : SharedPictures.Picture {
        override val width: Int get() = made.width
        override val height: Int get() = made.height
        override val memorySize: Long get() = made.memorySize
        override val retired: Boolean get() = made.retired

        val handles = shared.OfPicture(made::takeHandles)

        override fun takeHandles(): SharedPictures.Handles = handles.take()
    }
}
