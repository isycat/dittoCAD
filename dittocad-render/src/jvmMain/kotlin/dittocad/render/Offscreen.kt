package dittocad.render

import de.fabmax.kool.KoolConfigJvm
import de.fabmax.kool.createContext
import de.fabmax.kool.math.Vec2i
import de.fabmax.kool.pipeline.backend.wgpu.RenderBackendWgpu4k
import de.fabmax.kool.platform.Lwjgl3Context
import de.fabmax.kool.platform.headless.HeadlessFrame
import de.fabmax.kool.platform.headless.HeadlessFrameLoop
import de.fabmax.kool.platform.headless.HeadlessPixelFormat
import de.fabmax.kool.platform.headless.HeadlessWindowSubsystem
import dittocad.viewport.Framing
import dittocad.viewport.ModelFrame
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.lwjgl.system.MemoryUtil
import java.util.concurrent.Executors
import de.fabmax.kool.scene.Scene as KoolScene

/** Bytes per pixel of a frame read back: blue, green, red and alpha, 8 bits each. */
const val BYTES_PER_PIXEL = 4

/**
 * The one kool context a JVM may have: on WebGPU, with no window, used from a thread of its own. Frames are drawn into
 * an off-screen image and read back from it; nothing shows on the screen.
 */
object Offscreen {
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "kool").apply { isDaemon = true } }.asCoroutineDispatcher()

    /** Frames handed to listeners in Skia's order on little-endian machines, so they are copied as they are. */
    val window = HeadlessWindowSubsystem(frameLoop = HeadlessFrameLoop.Manual, pixelFormat = HeadlessPixelFormat.BGRA8)

    private val context: Lwjgl3Context by lazy {
        runBlocking(thread) {
            createContext(
                KoolConfigJvm(
                    renderBackend = RenderBackendWgpu4k,
                    windowSubsystem = window,
                    useOpenGlFallback = false,
                    asyncSceneUpdate = false,
                    // One sample per pixel: an id is never blended with its neighbour's, a shade never with the background.
                    numSamples = 1,
                    storageDir = System.getProperty("java.io.tmpdir") + "/dittocad-kool",
                    httpCacheDir = System.getProperty("java.io.tmpdir") + "/dittocad-kool-http",
                ),
            )
        }
    }

    /** Makes the context now, so a machine without WebGPU fails here, before anything is drawn. */
    fun start() {
        context
    }

    /** Runs [block] on kool's thread with its context, and waits for it. */
    fun <T> on(block: suspend (Lwjgl3Context) -> T): T {
        val made = context
        return runBlocking(thread) { block(made) }
    }

    /** Draws [scene] alone into a [width] by [height] image, after resizing the image where it differs; kool's thread only. */
    suspend fun render(ctx: Lwjgl3Context, scene: KoolScene, width: Int, height: Int) {
        if (window.window.size.x != width || window.window.size.y != height) {
            window.window.setSize(Vec2i(width, height), 1f)
            // The new size takes effect with the next frame drawn.
            window.renderFrame()
        }
        ctx.scenes += scene
        try {
            window.renderFrame()
        } finally {
            ctx.scenes -= scene
        }
    }
}

/**
 * The [ModelView] drawn off-screen and read back into memory its caller owns: a frame is drawn only when asked, each
 * mesh uploaded once, and the pixels copied once, from the GPU's readback buffer into the caller's.
 */
class OffscreenView {
    private val view: ModelView by lazy { Offscreen.on { ModelView() } }
    private var target = 0L
    private var targetStride = 0
    private val copy: (HeadlessFrame) -> Unit = { frame ->
        val from = MemoryUtil.memAddress(frame.pixels)
        if (frame.rowStride == targetStride) {
            MemoryUtil.memCopy(from, target, frame.rowStride.toLong() * frame.height)
        } else {
            // WebGPU pads the rows it reads back to 256 bytes: only the bytes both hold are copied, never past a row of the target.
            val rowBytes = minOf(frame.rowStride, targetStride).toLong()
            for (row in 0 until frame.height) {
                MemoryUtil.memCopy(from + row.toLong() * frame.rowStride, target + row.toLong() * targetStride, rowBytes)
            }
        }
    }

    /** How many body meshes have been uploaded since this was made. */
    val uploads: Int get() = view.uploads

    /** How many shaders have been made for bodies since this was made. */
    val bodyShaders: Int get() = view.bodyShaders

    /** How many times the faces' states have been given to the GPU since this was made. */
    val stateUploads: Int get() = view.stateUploads

    /**
     * Draws [frame] and copies it, premultiplied blue, green, red and alpha, into [into], [rowBytes] apart, which must
     * hold [Framing.height] rows of [Framing.width] pixels.
     */
    fun draw(frame: ModelFrame, into: Long, rowBytes: Int) {
        val (_, width, height) = frame.framing
        require(rowBytes >= width * BYTES_PER_PIXEL) { "rows of $rowBytes bytes cannot hold $width pixels" }
        val model = view
        Offscreen.on { ctx ->
            model.show(frame)
            // A picture that changed size is drawn once at the old size first: that frame is not kept.
            if (model.takeUnsettled()) Offscreen.render(ctx, model.kool, width, height)
            target = into
            targetStride = rowBytes
            Offscreen.window.onFrame(copy)
            try {
                Offscreen.render(ctx, model.kool, width, height)
            } finally {
                Offscreen.window.removeFrameListener(copy)
            }
        }
    }

    /** Draws [frame] without reading it back: the GPU's own time, for measuring. */
    fun drawOnly(frame: ModelFrame) {
        val model = view
        Offscreen.on { ctx ->
            model.show(frame)
            if (model.takeUnsettled()) Offscreen.render(ctx, model.kool, frame.framing.width, frame.framing.height)
            Offscreen.render(ctx, model.kool, frame.framing.width, frame.framing.height)
        }
    }
}
