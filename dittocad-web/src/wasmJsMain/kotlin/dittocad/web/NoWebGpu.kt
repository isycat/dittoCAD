package dittocad.web

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dittocad.ui.ModelSurface
import dittocad.ui.Text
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

/** Why no model is drawn, [title], and what to do about it, [help], in the middle of the viewport. */
@Composable
internal fun NotDrawn(title: String, help: String, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 460.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Text(
                help,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}
