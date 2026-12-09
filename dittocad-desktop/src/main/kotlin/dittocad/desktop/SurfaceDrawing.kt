package dittocad.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import dittocad.render.PresentTimes
import dittocad.render.SurfaceAsked
import dittocad.render.SurfacePicture
import dittocad.render.SurfaceView
import dittocad.ui.ModelSurface
import dittocad.viewport.ModelFrame
import dittocad.viewport.Smoothing
import java.awt.Rectangle
import java.awt.Window
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.RootPaneContainer
import kotlin.math.roundToInt

/** Has Compose leave its window see-through where a panel of the window's own is placed, and draw its content over it. */
private const val BLENDING = "compose.interop.blending"

/** Has AWT leave a window's background unerased by the platform: the GPU's frame there stays until the next. */
private const val NO_ERASE = "sun.awt.noerasebackground"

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
    // AWT erases a window's background natively before Swing paints it, over the GPU's last frame there: off.
    System.setProperty(NO_ERASE, "true")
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
internal fun ModelSurface.warmUp(smoothing: Smoothing) = (this as? WindowSurface)?.warmUp(smoothing)

/** When the GPU's context was made and the warm-up drawn, on [System.nanoTime]'s clock; 0 until then or off the window. */
internal val ModelSurface.contextMadeAt: Long get() = (this as? WindowSurface)?.view?.contextMadeAt ?: 0L
internal val ModelSurface.warmedAt: Long get() = (this as? WindowSurface)?.view?.warmedAt ?: 0L

/** What the GPU compiled for the warm-up and how long it took; null until it is drawn or off the window. */
internal val ModelSurface.warmUpCompiled: String? get() = (this as? WindowSurface)?.view?.warmUpCompiled

/** When the warm-up was asked for, the surface first seen showing and the context asked for; 0 until then or off the window. */
internal val ModelSurface.startMarks: Triple<Long, Long, Long>
    get() = (this as? WindowSurface)?.view?.let { Triple(it.warmUpAskedAt, it.shownAt, it.contextAskedAt) } ?: Triple(0L, 0L, 0L)

/** Whether the warm-up has been drawn ([warmUp]); true where the model is not drawn on the window's surface. */
internal val ModelSurface.warmed: Boolean get() = (this as? WindowSurface)?.warmed ?: true

/** How many frames the GPU has presented on the window's surface: what --window-check counts. */
internal val ModelSurface.presented: Int get() = (this as? WindowSurface)?.presents ?: 0

/** Whether the GPU is presenting a frame on the window's surface, or has one due. */
internal val ModelSurface.presenting: Boolean get() = (this as? WindowSurface)?.view?.presenting == true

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

/** When each frame reached the window's surface, and when the window gave what it shows; null where none is drawn there. */
internal val ModelSurface.presentTimes: PresentTimes? get() = (this as? WindowSurface)?.view?.presentTimes

/**
 * How many frames stood in for one whose scene's meshes were not yet made ready for the GPU, and how many meshes the
 * frames' thread made ready itself: what the orbit check prints of new results arriving while the view turns.
 */
internal val ModelSurface.stoodIn: Int get() = (this as? WindowSurface)?.view?.stoodIn ?: 0
internal val ModelSurface.packedOnFramesThread: Int get() = (this as? WindowSurface)?.view?.packedOnFramesThread ?: 0

/** How many batches' meshes the frames' thread joined itself, and how many were joined aside, too many for it. */
internal val ModelSurface.joinedOnFramesThread: Int get() = (this as? WindowSurface)?.view?.joinedOnFramesThread ?: 0
internal val ModelSurface.joinedAside: Int get() = (this as? WindowSurface)?.view?.joinedAside ?: 0

/** How the window's surface presents frames: Fifo, or Mailbox where asked for and offered. */
internal val ModelSurface.presentMode: String get() = (this as? WindowSurface)?.view?.presentMode ?: ""

/** Where presenting on the window's surface stands: what --window-check says when a frame it waited on never came. */
internal val ModelSurface.standing: String get() = (this as? WindowSurface)?.view?.standing ?: "no view on the window's surface"

internal val ModelSurface.lastRefusal: String? get() = (this as? WindowSurface)?.view?.lastRefusal

private class WindowSurface(private val window: () -> Window?) : ModelSurface {
    var view: SurfaceView? = null
        private set

    val presents: Int get() = view?.presents ?: 0

    /** Where the viewport is in the window, in pixels. */
    private var place: Rectangle? = null

    fun warmUp(smoothing: Smoothing) {
        (view ?: window()?.let(::viewOn))?.warmUp(smoothing)
    }

    val warmed: Boolean get() = view?.warmed ?: false

    override fun draw(canvas: org.jetbrains.skia.Canvas, frame: ModelFrame, ready: () -> Unit) {
        val shown = view ?: window()?.let(::viewOn) ?: return
        shown.show(frame, place, ready)
    }

    /**
     * The view on [window]'s surface, presenting its last frame again whenever the window is shown, moved, changes size
     * or screen, or gains or loses the focus: Windows paints the window's own background over the model's place then, as
     * when a dialog opens over it or closes, and the viewport stayed dark until the next change. A window moved onto a
     * screen of another scale keeps its size in points and changes it in pixels, which no resize says.
     */
    private fun viewOn(window: Window): SurfaceView = SurfaceView(window).also { made ->
        view = made
        window.addComponentListener(
            object : ComponentAdapter() {
                override fun componentResized(event: ComponentEvent) = made.again()

                override fun componentShown(event: ComponentEvent) = made.again()

                override fun componentMoved(event: ComponentEvent) = made.again()
            },
        )
        window.addPropertyChangeListener(SCREEN) { made.again() }
        window.addWindowStateListener { made.again() }
        // Swing paints nothing of its own panes over the model: their background, painted with each of Compose's
        // frames, hid the GPU's frame until the next (owner, 2026-11-17: dark between hovers).
        (window as? RootPaneContainer)?.let(::seeThrough)
        window.addWindowFocusListener(
            object : WindowFocusListener {
                override fun windowGainedFocus(event: WindowEvent) = made.again()

                override fun windowLostFocus(event: WindowEvent) = made.again()
            },
        )
    }

    /**
     * The see-through panel over the model's place, made once for the window and added to Compose's own panel under its
     * layer, where Compose's Swing interop puts one: not through SwingPanel, whose bridge schedules an update on every
     * placement of the viewport and of everything round it, and paints the whole window again after each, a wait of
     * about a refresh on the window's thread with every click that opened or closed a panel (PERF-18).
     */
    private var hole: Hole? = null

    /** Whether a viewport shows the model now: the hole calls for the last frame again only then. */
    private var hosted = false

    private fun holeIn(window: Window): Hole? = hole ?: findLayer(window)?.parent?.let { pane ->
        Hole { if (hosted) view?.again() }.apply {
            isOpaque = false
            isEnabled = false
            isFocusable = false
            // At the end of its layer, as Compose's interop adds one: under Compose's own layer.
            pane.add(this)
            hole = this
        }
    }

    /**
     * Where the viewport is: Compose leaves its layer clear there, so the window's own surface, where the model is, shows
     * through, under everything the viewport draws. The hole is moved only when the viewport has moved: Swing paints
     * the window again for a move, never for a viewport placed where it was.
     */
    @Composable
    override fun Host(modifier: Modifier) {
        val density = LocalDensity.current.density
        DisposableEffect(Unit) {
            hosted = true
            onDispose { hosted = false }
        }
        Box(
            modifier.drawBehind { drawRect(Color.Black, blendMode = BlendMode.Clear) }.onGloballyPositioned { laid ->
                val bounds = laid.boundsInRoot()
                val shown = window() ?: return@onGloballyPositioned
                val found = holeIn(shown) ?: return@onGloballyPositioned
                val pane = found.parent ?: return@onGloballyPositioned
                val (x, y) = inClientArea(pane, shown.insets)
                place = Rectangle(
                    (x * density + bounds.left).roundToInt(),
                    (y * density + bounds.top).roundToInt(),
                    bounds.width.roundToInt(),
                    bounds.height.roundToInt(),
                )
                val inPane = Rectangle(
                    (bounds.left / density).roundToInt(),
                    (bounds.top / density).roundToInt(),
                    (bounds.width / density).roundToInt(),
                    (bounds.height / density).roundToInt(),
                )
                if (found.bounds != inPane) found.bounds = inPane
            },
        )
    }
}

/**
 * Where [pane]'s corner is in its window's client area, in points: its place summed from its parents, which asks the
 * screen nothing, less the window's [insets]. The window's surface, where the model is drawn, is its client area, and the
 * window's own place for its parents starts at its frame: the root pane sits at the frame's insets, which are the
 * frame's sides, and its top as well when maximised.
 */
internal fun inClientArea(pane: java.awt.Component, insets: java.awt.Insets): Pair<Int, Int> =
    generateSequence(pane) { it.parent }.takeWhile { it !is Window }
        .fold(-insets.left to -insets.top) { (x, y), part -> x + part.x to y + part.y }

/**
 * The see-through panel over the model's place: where Swing paints it, it has painted the window's background under it
 * first, over the GPU's last frame, which is then [painted] again on the surface. Swing paints it as Compose lays the
 * window out and as dialogs come and go, with nothing of the model changed, and the viewport flickered or stayed dark.
 */
internal class Hole(private val painted: () -> Unit) : JPanel() {
    override fun paint(graphics: java.awt.Graphics) {
        super.paint(graphics)
        painted()
    }
}

/** Has Swing paint nothing of [panes]' own over what the GPU presents under them: no background of theirs. */
internal fun seeThrough(panes: RootPaneContainer) {
    listOf(panes.rootPane, panes.layeredPane, panes.contentPane as? JComponent).forEach { it?.isOpaque = false }
}

/** The property a window changes as it moves onto another screen. */
private const val SCREEN = "graphicsConfiguration"
