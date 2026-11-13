package dittocad.render

import de.fabmax.kool.KoolConfigJvm
import de.fabmax.kool.createContext
import de.fabmax.kool.pipeline.backend.wgpu.RenderBackendWgpu4k
import de.fabmax.kool.platform.swing.SwingWindowSubsystem
import dittocad.viewport.ModelFrame
import kotlinx.coroutines.runBlocking
import java.awt.Component
import java.awt.Rectangle
import java.util.concurrent.Executors

/**
 * The [ModelView] drawn straight onto [surface]'s own native surface: a window's, or a canvas's. The GPU presents each
 * frame there itself, in step with the screen: nothing is read back, and the window's own thread draws nothing of the
 * model. A frame is presented for each change of what is shown ([FrameDriver]), on a thread of its own.
 *
 * On a window the model takes the rectangle it is given and the rest of the surface is left to what the window draws
 * over it: an interface that is see-through where the model is shows the model under it.
 *
 * The one kool context of the JVM is made here, on the surface, the first time a frame is shown while the surface is
 * showing. A JVM that shows its model this way does not use [Offscreen].
 */
class SurfaceView(private val surface: Component) {
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "kool").apply { isDaemon = true } }
    private val window = SwingWindowSubsystem(providedCanvas = surface, makeFocusable = false)
    private var view: ModelView? = null

    /** The surface's size when a frame was last drawn. */
    private var sized: Pair<Int, Int>? = null
    private val driver = FrameDriver<Shown>(thread::execute, { a, b -> a.at == b.at && FrameKey(a.frame) == FrameKey(b.frame) }, ::present)
    private val stats = FrameStats.of("surface")

    /** How many frames have been presented, and how many changes of what is shown were asked for. */
    val presents: Int get() = driver.presents
    val changes: Int get() = driver.changes

    /**
     * Shows [frame] in the rectangle [at] of the surface, in its pixels, or over all of it where [at] is null: presented
     * off the calling thread, unless it draws as the frame shown last does in the same place.
     */
    fun show(frame: ModelFrame, at: Rectangle? = null) = driver.show(Shown(frame, at))

    /** Presents the frame shown last again: the surface lost what it showed, or has only now come to be. */
    fun again() = driver.again()

    /** Draws [shown] and presents it; false where the surface is not showing or has no size yet. */
    private fun present(shown: Shown): Boolean {
        if (!surface.isShowing || surface.width <= 0 || surface.height <= 0) return false
        runBlocking {
            val model = view ?: start()
            model.show(shown.frame)
            // The window may have changed size since the rectangle was laid out: no more of it than the surface has.
            val within = shown.at?.intersection(pixels()) ?: pixels()
            if (within.isEmpty) return@runBlocking
            model.place(ModelPlace(within.x, within.y, within.width, within.height))
            // kool takes a new size with the frame after the one it first sees it in, as [Offscreen.render] allows for:
            // that frame is drawn and not kept.
            val size = surface.width to surface.height
            val settling = model.takeUnsettled()
            if (size != sized || settling) {
                sized = size
                window.renderFrame()
            }
            window.renderFrame()
        }
        stats?.count()
        return true
    }

    /** The surface in its pixels: what lies inside a window's borders, at the scale of its screen. */
    private fun pixels(): Rectangle {
        val insets = (surface as? java.awt.Window)?.insets
        val scale = surface.graphicsConfiguration?.defaultTransform
        val width = (surface.width - (insets?.let { it.left + it.right } ?: 0)) * (scale?.scaleX ?: 1.0)
        val height = (surface.height - (insets?.let { it.top + it.bottom } ?: 0)) * (scale?.scaleY ?: 1.0)
        return Rectangle(0, 0, Math.round(width).toInt(), Math.round(height).toInt())
    }

    private suspend fun start(): ModelView {
        val context = createContext(
            KoolConfigJvm(
                renderBackend = RenderBackendWgpu4k,
                windowSubsystem = window,
                useOpenGlFallback = false,
                asyncSceneUpdate = false,
                // One sample per pixel: no anti-aliasing.
                numSamples = 1,
                storageDir = System.getProperty("java.io.tmpdir") + "/dittocad-kool",
                httpCacheDir = System.getProperty("java.io.tmpdir") + "/dittocad-kool-http",
            ),
        )
        return ModelView().also {
            context.scenes += it.kool
            view = it
        }
    }

    /** A frame and where on the surface it is shown. */
    private class Shown(val frame: ModelFrame, val at: Rectangle?)
}

/**
 * Frames counted and printed once a second, where the JVM is started with -Ddittocad.frameStats=true: how many frames
 * reached the screen in each second and the longest wait between two of them, for measuring a build by hand. Counts nothing and prints nothing otherwise.
 */
class FrameStats private constructor(private val name: String) {
    private var frames = 0
    private var since = System.nanoTime()
    private var last = since
    private var longest = 0L

    /** Counts a frame, and prints the count of each second gone by with the longest wait between two frames in it. */
    @Synchronized
    fun count() {
        frames++
        val now = System.nanoTime()
        longest = maxOf(longest, now - last)
        last = now
        if (now - since >= SECOND) {
            println("frames $name: $frames in ${(now - since) / MILLISECOND} ms, the longest wait ${longest / MILLISECOND} ms")
            frames = 0
            longest = 0
            since = now
        }
    }

    companion object {
        private const val SECOND = 1_000_000_000L
        private const val MILLISECOND = 1_000_000L

        /** Frame counting named [name], or null where the JVM was not asked for it. */
        fun of(name: String): FrameStats? = if (System.getProperty("dittocad.frameStats") == "true") FrameStats(name) else null
    }
}
