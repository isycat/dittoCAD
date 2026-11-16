package dittocad.desktop

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import dittocad.render.SurfaceAsked
import dittocad.render.SurfacePicture
import dittocad.render.SurfaceView
import dittocad.ui.ModelSurface
import dittocad.viewport.ModelFrame
import java.awt.Rectangle
import java.awt.Window
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import javax.swing.JPanel
import kotlin.math.roundToInt

/** Has Compose leave its window see-through where a panel of the window's own is placed, and draw its content over it. */
private const val BLENDING = "compose.interop.blending"

/**
 * The model shown on the window's own GPU surface: the GPU presents each frame to the window itself, in step with the
 * screen, and the interface, which Compose draws in a layer over the window, is see-through where the viewport is.
 * Nothing is read back, and the window's own thread draws only what lies over the model. [window] is the app's window
 * once it is open, and [background] what the model's place shows until the GPU's first frame. Must be called before the
 * window opens: Compose reads [BLENDING] as it starts.
 *
 * Measured on the sample model with `--orbit-check` (2026-11-12, a 240 Hz screen): 225 to 240 frames a second with the
 * window filling a 3840 x 2160 screen, where reading each frame back (`--gpu-readback`) showed 98.
 */
fun surfaceDrawing(window: () -> Window?, background: java.awt.Color): ModelSurface {
    System.setProperty(BLENDING, "true")
    // Until the GPU's first frame the model's place shows what Swing paints there: the panel Compose keeps the
    // viewport's own in, in Swing's light grey unless told otherwise. A part that took seconds to evaluate showed a
    // light grey window for as long (owner, 2026-11-13).
    javax.swing.UIManager.put("Panel.background", background)
    return WindowSurface(window)
}

/**
 * Has the GPU draw on the window's surface what makes a model's first picture and first turns quick: every pipeline
 * compiled, every native call linked. Call once the window shows, while nothing of its surface is seen.
 */
internal fun ModelSurface.warmUp() = (this as? WindowSurface)?.warmUp()

/** Whether the warm-up has been drawn ([warmUp]); true where the model is not drawn on the window's surface. */
internal val ModelSurface.warmed: Boolean get() = (this as? WindowSurface)?.warmed ?: true

/** How many frames the GPU has presented on the window's surface: what --window-check counts. */
internal val ModelSurface.presented: Int get() = (this as? WindowSurface)?.presents ?: 0

/**
 * How many frames the window's surface gave nothing to draw into, as it does while the window changes size, and how
 * many times the GPU refused something asked of it, with what it refused last: what --window-check's resizing counts.
 */
internal val ModelSurface.skipped: Int get() = (this as? WindowSurface)?.view?.skipped ?: 0
internal val ModelSurface.refusals: Int get() = (this as? WindowSurface)?.view?.refusals ?: 0

/** What asking the window's surface for its frames' textures has come to: what the checks print of its waits. */
internal val ModelSurface.asked: SurfaceAsked get() = (this as? WindowSurface)?.view?.asked ?: SurfaceAsked()

/** The model as last drawn on the window's surface, read back from the GPU, for a screenshot; null where none is. */
internal fun ModelSurface.picture(): SurfacePicture? = (this as? WindowSurface)?.view?.picture()

/** How the window's surface presents frames: Mailbox where it offers it, else Fifo. */
internal val ModelSurface.presentMode: String get() = (this as? WindowSurface)?.view?.presentMode ?: ""
internal val ModelSurface.lastRefusal: String? get() = (this as? WindowSurface)?.view?.lastRefusal

private class WindowSurface(private val window: () -> Window?) : ModelSurface {
    var view: SurfaceView? = null
        private set

    val presents: Int get() = view?.presents ?: 0

    /** Where the viewport is in the window, in pixels. */
    private var place: Rectangle? = null

    fun warmUp() {
        (view ?: window()?.let(::viewOn))?.warmUp()
    }

    val warmed: Boolean get() = view?.warmed ?: false

    override fun draw(canvas: org.jetbrains.skia.Canvas, frame: ModelFrame, ready: () -> Unit) {
        val shown = view ?: window()?.let(::viewOn) ?: return
        shown.show(frame, place, ready)
    }

    /** The view on [window]'s surface, presenting its last frame again whenever the window is shown or changes size. */
    private fun viewOn(window: Window): SurfaceView = SurfaceView(window).also { made ->
        view = made
        window.addComponentListener(
            object : ComponentAdapter() {
                override fun componentResized(event: ComponentEvent) = made.again()

                override fun componentShown(event: ComponentEvent) = made.again()
            },
        )
        window.addWindowStateListener { made.again() }
    }

    /**
     * An empty see-through panel where the viewport is: Compose leaves its layer clear there, so the window's own
     * surface, where the model is, shows through, under everything the viewport draws.
     */
    @Composable
    override fun Host(modifier: Modifier) = SwingPanel(
        // It takes no pointer, key or focus: those stay the viewport's.
        factory = {
            JPanel().apply {
                isOpaque = false
                isEnabled = false
                isFocusable = false
            }
        },
        modifier = modifier.onGloballyPositioned {
            val bounds = it.boundsInWindow()
            place = Rectangle(bounds.left.roundToInt(), bounds.top.roundToInt(), bounds.width.roundToInt(), bounds.height.roundToInt())
        },
    )
}
