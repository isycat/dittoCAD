package dittocad.ui

import androidx.compose.runtime.staticCompositionLocalOf
import dittocad.viewport.ModelFrame
import org.jetbrains.skia.Canvas

/**
 * The model drawn by the GPU, where the platform has one: its faces, edges, sheets, the grid under them and hidden
 * faces over them, drawn as one image at the canvas's origin. Where there is none, the viewport paints the model itself.
 */
fun interface ModelDrawing {
    /**
     * Draws [frame], or the frame made last while [frame] is made off the window's thread; then [ready] is called,
     * from any thread, so the window draws again.
     */
    fun draw(canvas: Canvas, frame: ModelFrame, ready: () -> Unit)
}

/** The GPU's drawing of the model, or null where the viewport paints it. */
val LocalModelDrawing = staticCompositionLocalOf<ModelDrawing?> { null }
