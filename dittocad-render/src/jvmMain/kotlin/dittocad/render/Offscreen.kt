package dittocad.render

import de.fabmax.kool.KoolConfigJvm
import de.fabmax.kool.createContext
import de.fabmax.kool.math.Vec2i
import de.fabmax.kool.pipeline.ImageData
import de.fabmax.kool.pipeline.backend.wgpu.RenderBackendWgpu4k
import de.fabmax.kool.platform.Lwjgl3Context
import de.fabmax.kool.platform.headless.HeadlessFrame
import de.fabmax.kool.platform.headless.HeadlessFrameLoop
import de.fabmax.kool.platform.headless.HeadlessPixelFormat
import de.fabmax.kool.platform.headless.HeadlessWindowSubsystem
import dittocad.kernel.mesh.BodyMesh
import dittocad.viewport.Framing
import dittocad.viewport.ModelFrame
import dittocad.viewport.Scene
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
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
        refusedNothing(ctx)
    }

    /** How many of the GPU's refusals have been told of. */
    private var told = 0

    /**
     * Fails where the GPU has refused something since this was last asked: a frame it refused a part of is not the
     * picture that was asked for. The GPU's library no longer ends the process on a refusal, so this says so instead.
     */
    internal fun refusedNothing(ctx: Lwjgl3Context) {
        val backend = ctx.backend as RenderBackendWgpu4k
        val refused = backend.uncapturedErrors
        if (refused == told) return
        told = refused
        error("The GPU refused what a frame asked of it: ${backend.lastUncapturedError}")
    }
}

/**
 * The [ModelView] drawn off-screen and read back into memory its caller owns: a frame is drawn only when asked, each
 * mesh uploaded once, and the pixels copied once, from the GPU's readback buffer into the caller's.
 */
class OffscreenView(
    private val cullLines: Boolean = true,
    private val packs: BodyPacks = PacksMadeHere(),
    private val heldAs: String = "off-screen",
) {
    // What it holds for the GPU is told under [heldAs] ([HeldGeometry]).
    private val view: ModelView by lazy { Offscreen.on { ModelView(cullLines, packs) }.also { HeldGeometry.view(it, heldAs) } }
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

    /**
     * The model's picture as last drawn, read back as a bug report's screenshot reads a window's ([SurfaceView.picture]):
     * frames are drawn until the GPU hands it over, a few at most.
     */
    internal fun picture(): ImageData? = Offscreen.on { ctx ->
        val read = view.readPicture()
        repeat(PICTURE_FRAMES) { if (!read.isCompleted) Offscreen.window.renderFrame() }
        Offscreen.refusedNothing(ctx)
        read.takeIf { it.isCompleted }?.getCompleted()
    }

    /** Asks for the model's picture as last drawn, read back with a frame drawn later ([ModelView.readPicture]). */
    internal fun askPicture(): Deferred<ImageData> {
        val model = view
        return Offscreen.on { model.readPicture() }
    }

    /** Has the view draw in the rectangle [place] of its surface, or over all of it where null, as a window's view is placed. */
    internal fun place(place: ModelPlace?) {
        val model = view
        Offscreen.on { model.place(place) }
    }

    /** The meshes showing [scene] would join into batches on the frames' thread ([ModelView.toJoin]). */
    internal fun toJoin(scene: Scene): List<BodyMesh> {
        val model = view
        return Offscreen.on { model.toJoin(scene) }
    }

    /** How many body meshes have been uploaded since this was made. */
    val uploads: Int get() = view.uploads

    /** How many batches the view draws its opaque bodies in. */
    val batchCount: Int get() = view.batchCount

    /** How many bodies the view copied on the GPU into batches made of others ([ModelView.bodiesCopied]). */
    val bodiesCopied: Int get() = view.bodiesCopied

    /** Has the GPU time the view's passes from now on. */
    internal fun profileGpu() {
        val model = view
        Offscreen.on { model.profileGpu() }
    }

    /** The GPU's time for the view's passes, as last read back. */
    internal val gpuNanos: Long get() = view.gpuNanos

    /** What the GPU has been given to build since this JVM's context was made: pipelines, shader modules and uploads. */
    internal val gpuWork: GpuWork
        get() = Offscreen.on {
            val backend = it.backend as RenderBackendWgpu4k
            GpuWork(
                backend.pipelineManager.pipelinesMade,
                backend.pipelineManager.shaderModulesMade,
                backend.bufferUploads,
                backend.bufferUploadBytes,
            )
        }

    /** How many times the GPU has refused something asked of it in this JVM's context, and the last it refused. */
    internal val gpuRefusals: Pair<Int, String?>
        get() = Offscreen.on {
            val backend = it.backend as RenderBackendWgpu4k
            backend.uncapturedErrors to backend.lastUncapturedError
        }

    /** How many frames were left undrawn in this JVM's context, the surface giving nothing to draw them into. */
    internal val framesSkipped: Int get() = Offscreen.on { (it.backend as RenderBackendWgpu4k).framesSkipped }

    /** What asking the surface for its frames' textures has come to in this JVM's context. */
    internal val surfaceAsked: SurfaceAsked get() = Offscreen.on { (it.backend as RenderBackendWgpu4k).surfaceAsked }

    /** Whether the frame drawn last in this JVM's context was drawn and presented. */
    internal val presentedLast: Boolean get() = Offscreen.on { (it.backend as RenderBackendWgpu4k).isLastFramePresented }

    /** How many times the render thread has waited for the GPU to map a buffer, in this JVM's context. */
    internal val waitingMaps: Int get() = Offscreen.on { (it.backend as RenderBackendWgpu4k).waitingMaps }

    /** How many faces' states the view has written. */
    val faceStateWrites: Int get() = view.faceStateWrites

    /** How many faces the view has asked their marks. */
    val faceMarksAsked: Long get() = view.faceMarksAsked

    /** How many times the view has written its bodies' slots. */
    val slotWrites: Int get() = view.slotWrites

    /** How many pictures were taken to the GPU. */
    val rastersTaken: Int get() = view.rastersTaken

    /** How many lines the batches hold, and how many the frame drawn last drew of them (read back from the GPU). */
    val linesHeld: Int get() = view.linesHeld
    val linesDrawn: Int get() = Offscreen.on {
        coroutineScope {
            // A buffer is read back with the frame after it is asked for: frames are drawn, of nothing, until it is.
            val drawn = async(start = CoroutineStart.UNDISPATCHED) { view.linesDrawn() }
            while (!drawn.isCompleted) {
                Offscreen.window.renderFrame()
                yield()
            }
            drawn.await()
        }
    }

    /** How many draws the opaque bodies take a frame. */
    val bodyDraws: Int get() = view.bodyDraws

    /** How many shaders have been made for bodies since this was made. */
    val bodyShaders: Int get() = view.bodyShaders

    /** How many of the passes that make bloom the last frame ran: none where it is off or nothing glows. */
    val bloomPasses: Int get() = view.bloomPasses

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

    /** Draws [frame] at whatever size the window has meanwhile, as a window's surface is drawn, without resizing it. */
    internal fun drawAsSized(frame: ModelFrame) {
        val model = view
        Offscreen.on { ctx ->
            model.show(frame)
            ctx.scenes += model.kool
            try {
                Offscreen.window.renderFrame()
            } finally {
                ctx.scenes -= model.kool
            }
            Offscreen.refusedNothing(ctx)
        }
    }

    /** Draws the warm-up frames ([warmUpFrames]): what a view does before it is first shown anything. */
    fun warmUp() = warmUpFrames().forEach(::drawOnly)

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

/** Work given to the GPU, counted: pipelines and shader modules it compiled, and buffer uploads and their bytes. */
internal data class GpuWork(val pipelines: Int, val shaderModules: Int, val uploads: Long, val bytes: Long) {
    operator fun minus(before: GpuWork) =
        GpuWork(pipelines - before.pipelines, shaderModules - before.shaderModules, uploads - before.uploads, bytes - before.bytes)
}

/** How many frames a picture read back waits for at most. */
private const val PICTURE_FRAMES = 10
