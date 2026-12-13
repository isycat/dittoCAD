package dittocad.web

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import de.fabmax.kool.KoolConfigWasm
import de.fabmax.kool.createContext
import de.fabmax.kool.pipeline.backend.webgpu.RenderBackendWebGpu
import de.fabmax.kool.pipeline.backend.webgpu.WgpuWork
import de.fabmax.kool.platform.WasmContext
import dittocad.render.FrameKey
import dittocad.render.ModelView
import dittocad.render.emptied
import dittocad.render.warmUpFrames
import dittocad.ui.FrameRate
import dittocad.ui.ModelSurface
import dittocad.viewport.ModelFrame
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import org.w3c.dom.HTMLCanvasElement
import kotlin.math.roundToInt

/** The id of the canvas the GPU draws the model on. */
private const val CANVAS = "dittocad-model"

/** How the frame rate's readout names this way of drawing, and the nanoseconds in a millisecond of the page's clock. */
private const val PATH = "WebGPU"
private const val NANOS_PER_MS = 1_000_000.0

/** The canvas's attribute that counts the frames presented. */
private const val PRESENTS = "data-presents"

/**
 * The canvas's attributes that count the GPU's work, read by the browser checks: pipelines and shader modules compiled,
 * buffer uploads and their bytes, the bodies' draws a frame, and the lines held and drawn (as the culling counted them).
 */
private const val PIPELINES = "data-pipelines"
private const val SHADER_MODULES = "data-shader-modules"
private const val UPLOADS = "data-uploads"
private const val UPLOAD_BYTES = "data-upload-bytes"
private const val BODY_DRAWS = "data-body-draws"
private const val LINES_HELD = "data-lines-held"
private const val LINES_DRAWN = "data-lines-drawn"

/** The canvas's attribute set once the warm-up frames are drawn. */
private const val WARMED = "data-warmed"

/** Whether this browser has WebGPU. */
@OptIn(ExperimentalWasmJsInterop::class)
internal fun hasWebGpu(): Boolean = js("navigator.gpu != null")

/**
 * The model shown on a canvas of its own under the page's interface: kool draws it there on WebGPU,
 * one frame for each change of what is shown, at the browser's next animation frame, and the browser presents it. The
 * interface's canvas is cleared where the viewport is, so the model shows through and what the viewport draws lies
 * over it.
 */
internal class WebSurface : ModelSurface {
    private val scope = MainScope()
    private val canvas = (document.createElement("canvas") as HTMLCanvasElement).apply {
        id = CANVAS
        width = 1
        height = 1
        style.position = "fixed"
        style.left = "0px"
        style.top = "0px"
        // Under the interface, and never in the pointer's way.
        style.zIndex = "-1"
        style.setProperty("pointer-events", "none")
    }
    private var context: WasmContext? = null
    private var view: ModelView? = null
    override val frameRate = FrameRate(PATH)

    /** The frame asked for last, and what the frame presented last was drawn for. */
    private var latest: ModelFrame? = null
    private var presented: FrameKey? = null

    /** The scene of the frame presented last, and what is told when another's first frame is. */
    private var scene: dittocad.viewport.Scene? = null
    private var ready: () -> Unit = {}

    /** What the frame presented last was a view of. */
    private var owner: Any? = null

    /** The canvas's size on the page when a frame was last drawn. */
    private var sized: Pair<Int, Int>? = null

    /** Whether an animation frame is asked for, and whether a frame is being drawn. */
    private var scheduled = false
    private var drawing = false

    /** Whether the lines drawn are being read back from the GPU. */
    private var counting = false

    /** How many frames have been presented since the page opened. */
    var presents = 0
        private set

    /** Puts the canvas in the page, where it is not: the interface, as it starts, empties the page's body. */
    private fun attach() {
        if (canvas.parentNode != null) return
        val body = checkNotNull(document.body) { "The page has no body" }
        // The body's own background would be painted over a canvas under its content: the page's shows instead.
        body.style.background = "transparent"
        body.appendChild(canvas)
    }

    /**
     * Draws the warm-up frames ([warmUpFrames]) at the next animation frame, before any model's: under the start page,
     * where nothing of them shows, so a model's first picture waits for no pipeline to compile.
     */
    fun warmUp() {
        if (drawing) return
        drawing = true
        window.requestAnimationFrame { time ->
            scope.launch {
                try {
                    val made = context ?: start()
                    warmUpFrames().forEach { frame ->
                        checkNotNull(view).show(frame)
                        made.renderOnce(time)
                    }
                    canvas.setAttribute(WARMED, "true")
                    counted(made)
                } finally {
                    drawing = false
                    if (latest?.let { FrameKey(it) != presented } == true) schedule()
                }
            }
        }
    }

    override fun draw(canvas: org.jetbrains.skia.Canvas, frame: ModelFrame, ready: () -> Unit) {
        latest = frame
        this.ready = ready
        if (presented != FrameKey(frame)) schedule()
    }

    /** Asks for an animation frame to present the latest frame at, unless one is asked for or a frame is being drawn. */
    private fun schedule() {
        if (scheduled || drawing) return
        scheduled = true
        window.requestAnimationFrame { time ->
            scheduled = false
            drawing = true
            scope.launch {
                try {
                    present(time)
                } finally {
                    drawing = false
                    // What is shown moved on while this frame was drawn.
                    if (latest?.let { FrameKey(it) != presented } == true) schedule()
                }
            }
        }
    }

    private suspend fun present(time: Double) {
        val frame = latest ?: return
        val began = window.performance.now()
        val made = context ?: start()
        if (frame.owner !== owner) {
            // Another view's model is on the canvas: it is cleared at once, before this one's is made ready (report 387).
            owner = frame.owner
            checkNotNull(view).show(frame.emptied())
            made.renderOnce(time)
        }
        checkNotNull(view).show(frame)
        // kool takes a new size with the frame after the one it first sees it in: that frame is drawn and not kept.
        val size = canvas.clientWidth to canvas.clientHeight
        val settling = checkNotNull(view).takeUnsettled()
        if (size != sized || settling) {
            sized = size
            made.renderOnce(time)
        }
        made.renderOnce(time)
        presented = FrameKey(frame)
        presents++
        window.performance.now().let { end -> frameRate.record((end * NANOS_PER_MS).toLong(), ((end - began) * NANOS_PER_MS).toLong()) }
        // The first frame of a scene to reach the page is told to the interface.
        if (frame.scene !== scene) {
            scene = frame.scene
            ready()
        }
        // Read by the browser checks: how many frames the GPU has presented.
        canvas.setAttribute(PRESENTS, presents.toString())
        counted(made)
    }

    /** Writes the GPU's work so far on the canvas, for the browser checks; the lines drawn once read back. */
    private fun counted(made: WasmContext) {
        val backend = made.backend as RenderBackendWebGpu
        val work: WgpuWork = backend.work
        val model = checkNotNull(view)
        canvas.setAttribute(PIPELINES, backend.pipelineManager.pipelinesMade.toString())
        canvas.setAttribute(SHADER_MODULES, backend.pipelineManager.shaderModulesMade.toString())
        canvas.setAttribute(UPLOADS, work.bufferUploads.toString())
        canvas.setAttribute(UPLOAD_BYTES, work.bufferUploadBytes.toString())
        canvas.setAttribute(BODY_DRAWS, model.bodyDraws.toString())
        canvas.setAttribute(LINES_HELD, model.linesHeld.toString())
        // Read back with a frame after this one: one reading at a time.
        if (!counting) {
            counting = true
            scope.launch {
                try {
                    canvas.setAttribute(LINES_DRAWN, model.linesDrawn().toString())
                } finally {
                    counting = false
                }
            }
        }
    }

    private suspend fun start(): WasmContext {
        attach()
        val made = createContext(
            KoolConfigWasm(
                canvasName = CANVAS,
                renderBackend = RenderBackendWebGpu,
                useWebGlFallback = false,
                // The keyboard and the pointer stay the interface's.
                isGlobalKeyEventGrabbing = false,
                isJsCanvasToWindowFitting = false,
                // One sample per pixel: no anti-aliasing.
                numSamples = 1,
            ),
        )
        view = ModelView().also { made.scenes += it.kool }
        context = made
        return made
    }

    /** Puts the canvas where the viewport is: [bounds] in the interface's pixels, [density] of them to a CSS pixel. */
    private fun place(bounds: Rect, density: Float) {
        attach()
        val (width, height) = (bounds.width / density).roundToInt().coerceAtLeast(1) to
            (bounds.height / density).roundToInt().coerceAtLeast(1)
        canvas.style.left = "${bounds.left / density}px"
        canvas.style.top = "${bounds.top / density}px"
        val made = context
        if (made == null) {
            // kool reads the size of the canvas it is given as its size on the page.
            canvas.width = width
            canvas.height = height
        } else {
            made.window.setCanvasSize(width, height)
        }
    }

    @Composable
    override fun Host(modifier: Modifier) {
        val density = LocalDensity.current.density
        Box(
            modifier
                .onGloballyPositioned { place(it.boundsInWindow(), density) }
                // Whatever is drawn behind the viewport is cleared here, so the model's canvas shows through.
                .drawBehind { drawRect(Color.Transparent, blendMode = BlendMode.Clear) },
        )
    }
}
