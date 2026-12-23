package dittocad.web

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dittocad.ui.ModelSurface
import dittocad.ui.NotDrawn
import dittocad.viewport.ModelFrame

/** What a browser without WebGPU is told, and how to get it. */
internal const val NO_WEBGPU_TITLE = "This browser has no WebGPU, which dittoCAD draws the model with."
internal const val NO_WEBGPU_HELP =
    "Current versions of Chrome, Edge, Firefox and Safari have it. In an older Chrome or Edge it can be turned on at " +
        "chrome://flags/#enable-unsafe-webgpu, and in Firefox with dom.webgpu.enabled in about:config."

/** What a browser that has WebGPU and gives it no graphics to run on is told, and what brings them back. */
internal const val NO_GRAPHICS_TITLE = "This browser can't use the graphics of this computer, which dittoCAD draws the model with."
internal const val NO_GRAPHICS_HELP =
    "In Chrome or Edge, turn on \"Use graphics acceleration when available\" under System in Settings; in Firefox, " +
        "hardware acceleration under Performance in Settings. Then restart the browser. If it is on already, update the " +
        "graphics driver; in Chrome and Edge, chrome://gpu shows what the browser found."

/** What is said while graphics that worked are gone, until the browser has some again. */
internal const val GRAPHICS_STOPPED_TITLE = "The graphics of this computer stopped, so the model can't be drawn."
internal const val GRAPHICS_STOPPED_HELP =
    "Nothing you did is lost, and saving works. The model comes back by itself once the browser has graphics again; if it " +
        "does not, save, then restart the browser."

/** What the page says while the browser has no graphics to draw even the interface with. */
internal const val INTERFACE_STOPPED_TITLE = "The graphics of this browser stopped, so dittoCAD can't be drawn."
internal const val INTERFACE_STOPPED_HELP =
    "Your documents are kept as they are, and dittoCAD comes back by itself once the browser has graphics again. If it " +
        "does not, save what has changes here, then restart the browser."

/**
 * The model's place in a browser without WebGPU: nothing is drawn, and the viewport says why and what to do, rather
 * than staying blank. The rest of the interface works as it does anywhere.
 */
internal class NoWebGpu : ModelSurface {
    override val draws: Boolean get() = false

    override fun draw(canvas: org.jetbrains.skia.Canvas, frame: ModelFrame, ready: () -> Unit) = Unit

    @Composable
    override fun Host(modifier: Modifier) = NotDrawn(NO_WEBGPU_TITLE, NO_WEBGPU_HELP, modifier)
}
