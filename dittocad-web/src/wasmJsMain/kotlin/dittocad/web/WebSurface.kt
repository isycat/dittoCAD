package dittocad.web

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import de.fabmax.kool.KoolConfigWasm
import de.fabmax.kool.closeContext
import de.fabmax.kool.createContext
import de.fabmax.kool.pipeline.backend.webgpu.RenderBackendWebGpu
import de.fabmax.kool.pipeline.backend.webgpu.WgpuWork
import de.fabmax.kool.platform.WasmContext
import dittocad.render.FrameKey
import dittocad.render.GraphicsAgain
import dittocad.render.ModelView
import dittocad.render.emptied
import dittocad.render.warmUpFrames
import dittocad.ui.FrameRate
import dittocad.ui.ModelSurface
import dittocad.ui.NotDrawn
import dittocad.viewport.ModelFrame
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.w3c.dom.HTMLCanvasElement
import toolkit.ui.PagePictures
import toolkit.ui.windowDensity
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** The id of the canvas the GPU draws the model on. */
private const val CANVAS = "dittocad-model"

/** How the frame rate's readout names this way of drawing. */
private const val PATH = "WebGPU"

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
 * over it. Where the browser has WebGPU and no graphics to run it on, the viewport says so and what to do instead.
 *
 * Graphics lost while the page is open, as when the driver stops or the browser ends its GPU process, are asked for again
 * and everything drawn is made again from what is shown ([lose]): on a canvas of its own again, as one whose graphics are
 * lost takes no others.
 */
internal class WebSurface : ModelSurface {
    private val scope = MainScope()
    private var canvas = newCanvas()

    init {
        // A bug report's picture has the model in it: the canvas in the page now, drawn on again as it is copied.
        PagePictures.canvas({ canvas.takeIf { it.parentNode != null } }) { drawn ->
            drawAgain()
            drawn()
        }
    }

    private fun newCanvas() = (document.createElement("canvas") as HTMLCanvasElement).apply {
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

    // One for every context: kool takes no other configuration while it is set up with one.
    private val config = KoolConfigWasm(
        canvasName = CANVAS,
        renderBackend = RenderBackendWebGpu,
        useWebGlFallback = false,
        // The keyboard and the pointer stay the interface's.
        isGlobalKeyEventGrabbing = false,
        isJsCanvasToWindowFitting = false,
        // One sample per pixel: no anti-aliasing.
        numSamples = 1,
    )

    /** Whether there is no GPU to draw with now: nothing is drawn, and it is asked for again from time to time. */
    private var unusable by mutableStateOf(false)
    override val draws: Boolean get() = !unusable
    private val again = GraphicsAgain()

    /** Whether the GPU has been there since the page opened: the viewport then says it stopped, not that there is none. */
    private var worked = false
    override val frameRate = FrameRate(PATH)

    /** The frame asked for last, and what the frame presented last was drawn for. */
    private var latest: ModelFrame? = null
    private var presented: FrameKey? = null

    /** The scene of the frame presented last, and what is told when another's first frame is. */
    private var scene: dittocad.viewport.Scene? = null
    private var ready: () -> Unit = {}

    /** What the frame presented last was a view of. */
    private var owner: Any? = null

    /** Where the canvas is on the page: its left and top, its width and height. */
    private var placed = listOf(0f, 0f, 1f, 1f)

    /** The canvas's size on the page when a frame was last drawn. */
    private var sized: Pair<Int, Int>? = null

    /** Whether an animation frame is asked for, and whether a frame is being drawn. */
    private var scheduled = false
    private var drawing = false

    /** What reads the lines drawn back from the GPU, while it does. */
    private var counting: Job? = null

    /** How many frames have been presented since the page opened. */
    var presents = 0
        private set

    /** Puts the canvas in the page, where it is not: the interface, as it starts, empties the page's body. */
    private fun attach() {
        if (canvas.parentNode != null) return
        // What it showed is not counted on to be there still.
        presented = null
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
                    val made = context ?: start() ?: return@launch
                    val model = checkNotNull(view)
                    warmUpFrames().forEach { frame ->
                        model.show(frame)
                        made.renderOnce(time)
                    }
                    if (made !== context) return@launch
                    canvas.setAttribute(WARMED, "true")
                    counted(made, model)
                } finally {
                    drawing = false
                    scheduleIfDue()
                }
            }
        }
    }

    override fun draw(canvas: org.jetbrains.skia.Canvas, frame: ModelFrame, ready: () -> Unit) {
        latest = frame
        this.ready = ready
        if (presented != FrameKey(frame)) schedule()
    }

    /** Asks for an animation frame where what is shown is not what was presented last. */
    private fun scheduleIfDue() {
        if (latest?.let { FrameKey(it) != presented } == true) schedule()
    }

    /** Asks for an animation frame to present the latest frame at, unless one is asked for or a frame is being drawn. */
    private fun schedule() {
        if (scheduled || drawing || unusable) return
        scheduled = true
        window.requestAnimationFrame { time ->
            scheduled = false
            drawing = true
            scope.launch {
                try {
                    present(time)
                } finally {
                    drawing = false
                    // What is shown moved on while this frame was drawn, or the GPU it was drawn with is gone.
                    scheduleIfDue()
                }
            }
        }
    }

    /**
     * Draws the latest frame once more, done as this returns, for what copies the canvas in the same task: what WebGPU
     * drew on a canvas is gone from it once the browser has shown it. Nothing where there is no frame, or no GPU.
     */
    private fun drawAgain() {
        val made = context ?: return
        val model = view ?: return
        val frame = latest ?: return
        // kool draws without once waiting, so all of it runs before the first step the coroutine could stop at.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            model.show(frame)
            made.renderOnce(window.performance.now())
        }
    }

    private suspend fun present(time: Double) {
        val frame = latest ?: return
        val began = window.performance.now()
        val made = context ?: start() ?: return
        val model = checkNotNull(view)
        if (frame.owner !== owner) {
            // Another view's model is on the canvas: it is cleared at once, before this one's is made ready (report 387).
            owner = frame.owner
            model.show(frame.emptied())
            made.renderOnce(time)
        }
        model.show(frame)
        // kool takes a new size with the frame after the one it first sees it in: that frame is drawn and not kept.
        val size = canvas.clientWidth to canvas.clientHeight
        val settling = model.takeUnsettled()
        if (size != sized || settling) {
            sized = size
            made.renderOnce(time)
        }
        made.renderOnce(time)
        // The GPU was lost as this was drawn: nothing of it was seen, and it is drawn again with the next.
        if (made !== context) return
        presented = FrameKey(frame)
        presents++
        window.performance.now().let { end ->
            frameRate.record(end.milliseconds.inWholeNanoseconds, (end - began).milliseconds.inWholeNanoseconds)
        }
        // The first frame of a scene to reach the page is told to the interface.
        if (frame.scene !== scene) {
            scene = frame.scene
            ready()
        }
        // Read by the browser checks: how many frames the GPU has presented.
        canvas.setAttribute(PRESENTS, presents.toString())
        counted(made, model)
    }

    /** Writes the GPU's work so far on the canvas, for the browser checks; the lines drawn once read back. */
    private fun counted(made: WasmContext, model: ModelView) {
        val backend = made.backend as RenderBackendWebGpu
        val work: WgpuWork = backend.work
        canvas.setAttribute(PIPELINES, backend.pipelineManager.pipelinesMade.toString())
        canvas.setAttribute(SHADER_MODULES, backend.pipelineManager.shaderModulesMade.toString())
        canvas.setAttribute(UPLOADS, work.bufferUploads.toString())
        canvas.setAttribute(UPLOAD_BYTES, work.bufferUploadBytes.toString())
        canvas.setAttribute(BODY_DRAWS, model.bodyDraws.toString())
        canvas.setAttribute(LINES_HELD, model.linesHeld.toString())
        // Read back with a frame after this one: one reading at a time.
        if (counting?.isActive != true) {
            counting = scope.launch { canvas.setAttribute(LINES_DRAWN, model.linesDrawn().toString()) }
        }
    }

    /** The GPU started on the canvas; null where it could not be, which the viewport then says ([unusable]). */
    private suspend fun start(): WasmContext? = runCatching { startContext() }
        .onFailure { failed ->
            println("The model cannot be drawn: $failed")
            goWithout(again.wait())
        }.getOrNull()

    private suspend fun startContext(): WasmContext {
        attach()
        val made = createContext(config)
        view = ModelView().also { made.scenes += it.kool }
        context = made
        again.had()
        worked = true
        scope.launch {
            val why = (made.backend as RenderBackendWebGpu).lost.await()
            println("The GPU the model is drawn with is lost: $why")
            lose(made)
        }
        return made
    }

    /**
     * [lost]'s GPU is gone, and everything made on it: it is let go, and what is shown is drawn on another as soon as one
     * can be had, on a new canvas in the place of this one.
     */
    private fun lose(lost: WasmContext) {
        closeContext(lost)
        context = null
        view = null
        presented = null
        owner = null
        sized = null
        // What it was reading is gone with the GPU: the next one's lines are read anew.
        counting?.cancel()
        val wait = again.wait()
        if (wait > Duration.ZERO) return goWithout(wait)
        replaceCanvas()
        scheduleIfDue()
    }

    /** Draws nothing for [wait], which the viewport says, and then asks for a GPU again. */
    private fun goWithout(wait: Duration) {
        unusable = true
        canvas.remove()
        scope.launch {
            delay(wait)
            replaceCanvas()
            if (start() == null) return@launch
            unusable = false
            scheduleIfDue()
        }
    }

    private fun replaceCanvas() {
        canvas.remove()
        canvas = newCanvas()
        place()
    }

    /** Puts the canvas where the viewport is: [bounds] in the interface's pixels, [density] of them to a CSS pixel. */
    private fun place(bounds: Rect, density: Float) {
        placed = listOf(bounds.left, bounds.top, bounds.width, bounds.height).map { it / density }
        if (unusable) return
        attach()
        place()
        scheduleIfDue()
    }

    private fun place() {
        val (left, top) = placed
        val (width, height) = placed.takeLast(2).map { it.roundToInt().coerceAtLeast(1) }
        canvas.style.left = "${left}px"
        canvas.style.top = "${top}px"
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
        if (unusable) {
            return if (worked) {
                NotDrawn(GRAPHICS_STOPPED_TITLE, GRAPHICS_STOPPED_HELP, modifier)
            } else {
                NotDrawn(NO_GRAPHICS_TITLE, NO_GRAPHICS_HELP, modifier)
            }
        }
        val density = windowDensity().density
        Box(
            modifier
                .onGloballyPositioned { place(it.boundsInWindow(), density) }
                // Whatever is drawn behind the viewport is cleared here, so the model's canvas shows through.
                .drawBehind { drawRect(Color.Transparent, blendMode = BlendMode.Clear) },
        )
    }
}
