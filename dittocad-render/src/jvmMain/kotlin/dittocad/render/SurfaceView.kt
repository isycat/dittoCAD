package dittocad.render

import de.fabmax.kool.KoolConfigJvm
import de.fabmax.kool.createContext
import de.fabmax.kool.pipeline.backend.wgpu.RenderBackendWgpu4k
import de.fabmax.kool.platform.swing.SwingWindowSubsystem
import dittocad.viewport.ModelFrame
import kotlinx.coroutines.runBlocking
import java.awt.Canvas
import java.util.concurrent.Executors

/**
 * The [ModelView] drawn straight into [canvas], a native window of its own inside the app's: the GPU presents each
 * frame there itself, in step with the screen, and nothing is read back or drawn by the window's own thread. A frame
 * is presented for each change of what is shown ([FrameDriver]), on a thread of its own.
 *
 * The one kool context of the JVM is made here, on the canvas, the first time a frame is shown while the canvas has
 * its native window. A JVM that shows its model this way does not use [Offscreen].
 */
class SurfaceView(private val canvas: Canvas) {
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "kool").apply { isDaemon = true } }
    private val window = SwingWindowSubsystem(providedCanvas = canvas, makeFocusable = false)
    private var view: ModelView? = null

    /** The canvas's size when a frame was last drawn. */
    private var sized: Pair<Int, Int>? = null
    private val driver = FrameDriver<ModelFrame>(thread::execute, { a, b -> FrameKey(a) == FrameKey(b) }, ::present)

    /** How many frames have been presented, and how many changes of what is shown were asked for. */
    val presents: Int get() = driver.presents
    val changes: Int get() = driver.changes

    /** Shows [frame]: presented off the calling thread, unless it draws as the frame shown last does. */
    fun show(frame: ModelFrame) = driver.show(frame)

    /** Presents the frame shown last again: the canvas lost what it showed. */
    fun again() = driver.again()

    /**
     * Draws [frame] and presents it; false where the canvas has no native window or no size yet. The canvas keeps its
     * native window for as long as this holds its tree's lock.
     */
    private fun present(frame: ModelFrame): Boolean = synchronized(canvas.treeLock) {
        if (!canvas.isDisplayable || canvas.width <= 0 || canvas.height <= 0) return false
        runBlocking {
            val model = view ?: start()
            model.show(frame)
            // kool takes a new size with the frame after the one it first sees it in, as [Offscreen.render] allows for:
            // that frame is drawn and not kept.
            val size = canvas.width to canvas.height
            if (size != sized) {
                sized = size
                window.renderFrame()
            }
            window.renderFrame()
        }
        true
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
}
