package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import dittocad.kernel.math.Transform
import dittocad.viewport.Camera
import dittocad.viewport.ModelFrame
import org.jetbrains.skia.Canvas

/**
 * The model drawn by the GPU, where the platform has one: its faces, edges, sheets, the grid under them and hidden
 * faces over them, drawn as one image at the canvas's origin. Where there is none, the viewport paints the model itself.
 *
 * `ready` is called, from any thread, when a frame asked for has been made where the last one was drawn in its place,
 * and by a [ModelSurface] the first time a scene's frame has reached the screen.
 */
fun interface ModelDrawing {
    /**
     * Draws [frame], or the frame made last while [frame] is made off the window's thread; then [ready] is called,
     * from any thread, so the window draws again.
     */
    fun draw(canvas: Canvas, frame: ModelFrame, ready: () -> Unit)
}

/**
 * A [ModelDrawing] that shows the model on a surface of its own under the viewport rather than on the viewport's
 * canvas: [Host] places that surface, and [draw] hands it the frame and draws nothing on the canvas, which then holds
 * only what is drawn over the model.
 */
interface ModelSurface : ModelDrawing {
    /** Places the surface the model is shown on; what the viewport draws is drawn over it. */
    @Composable
    fun Host(modifier: Modifier)

    /** How fast the surface presents frames, where it counts them: what Show FPS shows at the viewport's top left. */
    val frameRate: FrameRate? get() = null

    /** Whether it can draw the model: where not, its [Host] says why, and nothing waits for a picture of the model. */
    val draws: Boolean get() = true

    /**
     * The camera of the picture shown for [owner] in [frame] during this window frame, read from snapshot state so
     * overlays drawn over the model follow the picture on screen rather than a newer camera the GPU has not finished
     * yet; null until a picture of [owner] in [frame] has been taken, or where the surface shows no shared pictures.
     */
    fun shownCamera(owner: Any, frame: Transform = Transform.IDENTITY): Camera? = null
}

/** The GPU's drawing of the model, or null where the viewport paints it. */
val LocalModelDrawing = staticCompositionLocalOf<ModelDrawing?> { null }
