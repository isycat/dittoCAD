package dittocad.render

import de.fabmax.kool.math.Vec2i
import de.fabmax.kool.platform.WindowSubsystem
import de.fabmax.kool.platform.headless.HeadlessFrameLoop
import de.fabmax.kool.platform.headless.HeadlessWindowSubsystem
import de.fabmax.kool.platform.headless.SharedFrames
import de.fabmax.kool.platform.swing.SwingWindowSubsystem
import dittocad.kernel.math.Transform
import dittocad.viewport.Camera
import java.awt.Component
import java.awt.Container
import java.awt.Frame
import java.awt.Rectangle
import java.awt.event.HierarchyEvent
import java.util.IdentityHashMap
import javax.swing.JComponent
import javax.swing.RootPaneContainer

/** Which view [owner] a shared picture is of, the [camera] it was drawn from, and the coordinate [frame] of that camera. */
data class DrawnFrame(val owner: Any, val camera: Camera, val frame: Transform = Transform.IDENTITY)

/**
 * Where a [SurfaceView]'s frames go: a window's or a canvas's own native surface ([OnComponent]), which the GPU presents
 * to, or pictures shared with the interface's own graphics API, which shows them in its window ([Shared]).
 */
interface FrameTarget {
    /** A picture taken from [Shared], paired with the [drawn] view and camera it shows (null for warm-up). */
    class Taken(val picture: SharedFrames.Picture, val drawn: DrawnFrame?)

    /** The window subsystem kool draws through: another once [renew]ed. */
    val subsystem: WindowSubsystem

    /** Ready for another GPU context, on the frames' thread: the one drawn with is lost and let go. */
    fun renew()

    /** Draws a frame of [drawn] (null for warm-up), on the frames' thread. */
    suspend fun renderFrame(drawn: DrawnFrame? = null)

    /** Whether anything can be drawn there now: shown, with a size. */
    fun showing(): Boolean

    /** Whether it is there to draw on at all: false once its native window is let go. */
    val displayable: Boolean

    /** Its size in pixels, the model's place being a rectangle of it. */
    fun pixels(): Rectangle

    /** Calls [going] just before it goes, and [shown] whenever it comes to show. */
    fun watch(going: () -> Unit, shown: () -> Unit)

    /** Where it stands, for a check that waited on a frame in vain. */
    fun describe(): String

    /** [surface]'s own native surface: a window's, inside its borders, or a canvas's. */
    class OnComponent(private val surface: Component) : FrameTarget {
        private var window = made()
        override val subsystem: WindowSubsystem get() = window

        private fun made() = SwingWindowSubsystem(providedCanvas = surface, makeFocusable = false)

        override fun renew() {
            window = made()
        }

        override suspend fun renderFrame(drawn: DrawnFrame?) = window.renderFrame()

        override fun showing() = surface.isShowing && surface.width > 0 && surface.height > 0 &&
            (surface as? Frame)?.let { it.extendedState and Frame.ICONIFIED != 0 } != true

        override val displayable: Boolean get() = surface.isDisplayable

        override fun pixels(): Rectangle {
            val insets = (surface as? java.awt.Window)?.insets
            val scale = surface.graphicsConfiguration?.defaultTransform
            val width = (surface.width - (insets?.let { it.left + it.right } ?: 0)) * (scale?.scaleX ?: 1.0)
            val height = (surface.height - (insets?.let { it.top + it.bottom } ?: 0)) * (scale?.scaleY ?: 1.0)
            return Rectangle(0, 0, Math.round(width).toInt(), Math.round(height).toInt())
        }

        override fun watch(going: () -> Unit, shown: () -> Unit) {
            // Told before the native window goes, as a window let go tells each of its components first: a frame drawn as
            // it went, as the warm-up still was when a check closed its window, configured a surface whose window was gone
            // and wgpu's panic ended the process ("Invalid surface", window-edit-fillet-enter, 2026-11-26).
            ((surface as? RootPaneContainer)?.layeredPane ?: surface as? Container)?.add(Going(going))
            surface.addHierarchyListener { event ->
                if (event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L && surface.isShowing) shown()
            }
        }

        override fun describe() = "showing ${surface.isShowing} at ${surface.width}x${surface.height}"

        /** A component of no size, never shown, whose being let go says the surface's native window goes next. */
        private class Going(private val going: () -> Unit) : JComponent() {
            init {
                isVisible = false
            }

            override fun removeNotify() {
                going()
                super.removeNotify()
            }
        }
    }

    /**
     * Pictures shared with the interface's graphics API on the same GPU ([SharedFrames]), at the size the interface lays
     * the view out at ([resize]): the interface shows the newest finished in its window, under what it draws over the
     * model. Nothing is read back, and the model's place is the whole picture.
     */
    class Shared : FrameTarget {
        private var window = made()

        private fun made() = HeadlessWindowSubsystem(initialSize = Vec2i(1, 1), frameLoop = HeadlessFrameLoop.Manual, sharesFrames = true)

        override fun renew() {
            window = made()
            // The interface goes on showing the last picture until the first of the new context's: it is told of that one.
            val before = finished
            frames = Following(window, before = before)
            synchronized(stateLock) {
                inFlight = null
                lastFinished = null
                lastFinishedSerial = before
            }
        }

        override val subsystem: WindowSubsystem get() = window

        @Volatile private var size = Rectangle()
        private var shown: () -> Unit = {}

        // Pairs each finished picture with the DrawnFrame rendered into it; never held across GPU rendering.
        private val stateLock = Any()
        private var inFlight: DrawnFrame? = null
        private var lastFinished: DrawnFrame? = null
        private var lastFinishedSerial = 0L

        /** The pictures of the context drawn with now, and how many the ones [before] it finished. */
        private class Following(private val window: HeadlessWindowSubsystem, private val before: Long) {
            val made: SharedFrames? get() = window.sharedFrames
            val finished: Long get() = before + (made?.finished ?: 0L)
        }

        @Volatile private var frames = Following(window, before = 0L)

        /** Whose each picture the interface holds is, to be handed back to. Guarded by itself. */
        private val taken = IdentityHashMap<SharedFrames.Picture, SharedFrames>()

        /** How many pictures have been finished, of every context drawn with: it only grows. */
        val finished: Long get() = frames.finished

        /** The newest picture finished since the last call, paired with its [DrawnFrame]; null where none is newer. */
        fun takeNewer(): Taken? = synchronized(stateLock) {
            val from = frames.made ?: return null
            val picture = from.takeNewer() ?: return null
            val drawn = if (frames.finished > lastFinishedSerial) inFlight else lastFinished
            synchronized(taken) { taken[picture] = from }
            Taken(picture, drawn)
        }

        /** The interface no longer reads [picture], whichever context drew it. */
        fun release(picture: SharedFrames.Picture) {
            synchronized(taken) { taken.remove(picture) }?.release(picture)
        }

        /** Told how long the GPU took over each picture, where one listens ([SharedFrames.gpuTimes]). */
        fun listen(gpuTimes: ((nanos: Long) -> Unit)?) {
            frames.made?.gpuTimes = gpuTimes
        }

        override suspend fun renderFrame(drawn: DrawnFrame?) {
            // A new size is taken with the frame drawn after it is set ([HeadlessWindowSubsystem.renderFrame]).
            val (width, height) = size.width to size.height
            if (width > 0 && height > 0 &&
                window.window.framebufferSize != Vec2i(width, height)
            ) {
                window.window.setSize(Vec2i(width, height), 1f)
            }
            val before = frames.finished
            synchronized(stateLock) { inFlight = drawn }
            try {
                window.renderFrame()
            } finally {
                val after = frames.finished
                synchronized(stateLock) {
                    if (after != before) {
                        lastFinished = drawn
                        lastFinishedSerial = after
                    }
                    inFlight = null
                }
            }
        }

        override fun showing() = size.width > 0 && size.height > 0

        override val displayable: Boolean get() = true

        override fun pixels(): Rectangle = size

        /** Draws the pictures to come at [width] × [height] pixels, as the interface lays the view out; 0 while hidden. */
        fun resize(width: Int, height: Int) {
            val was = showing()
            size = Rectangle(0, 0, width.coerceAtLeast(0), height.coerceAtLeast(0))
            if (!was && showing()) shown()
        }

        // Pictures never go as a window's surface does: nothing to be told before.
        override fun watch(going: () -> Unit, shown: () -> Unit) {
            this.shown = shown
        }

        override fun describe() = "shared at ${size.width}x${size.height}, $finished pictures finished"
    }
}
