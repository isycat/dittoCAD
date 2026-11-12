package dittocad.desktop

import androidx.compose.ui.awt.SwingPanel
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dittocad.render.SurfaceView
import dittocad.ui.ModelSurface
import dittocad.viewport.ModelFrame
import java.awt.Canvas
import java.awt.Graphics

/** Has Compose draw its own content over components of the window, as the viewport draws over the model's surface. */
private const val BLENDING = "compose.interop.blending"

/**
 * The model shown on a GPU surface inside the window (`--gpu-surface`): a native canvas under the viewport that the
 * GPU presents each frame to itself, in step with the screen. Nothing is read back, and the window's own thread draws
 * only what lies over the model. Must be called before the window opens: Compose reads [BLENDING] as it starts.
 */
fun surfaceDrawing(): ModelSurface {
    System.setProperty(BLENDING, "true")
    return SurfaceDrawing()
}

private class SurfaceDrawing : ModelSurface {
    private val canvas = SurfaceCanvas()
    private val view = SurfaceView(canvas).also { canvas.uncovered = it::again }

    override fun draw(canvas: org.jetbrains.skia.Canvas, frame: ModelFrame, ready: () -> Unit) = view.show(frame)

    @Composable
    override fun Host(modifier: Modifier) = SwingPanel(factory = { canvas }, modifier = modifier)
}

/**
 * The canvas the GPU presents to. It takes no pointer, key or focus, which stay the viewport's; the system asking it
 * to paint means it lost what it showed, and the last frame is presented again.
 */
private class SurfaceCanvas : Canvas() {
    var uncovered: () -> Unit = {}

    init {
        isFocusable = false
        isEnabled = false
        ignoreRepaint = true
    }

    override fun paint(graphics: Graphics) = uncovered()

    // The default clears the canvas to its background first, which would flash between frames.
    override fun update(graphics: Graphics) = paint(graphics)
}
