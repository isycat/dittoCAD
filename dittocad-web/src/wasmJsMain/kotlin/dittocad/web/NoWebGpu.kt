package dittocad.web

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dittocad.ui.ModelSurface
import dittocad.viewport.ModelFrame

/** What a browser without WebGPU is told, and how to get it. */
internal const val NO_WEBGPU_TITLE = "This browser has no WebGPU, which dittoCAD draws the model with."
internal const val NO_WEBGPU_HELP =
    "Current versions of Chrome, Edge, Firefox and Safari have it. In an older Chrome or Edge it can be turned on at " +
        "chrome://flags/#enable-unsafe-webgpu, and in Firefox with dom.webgpu.enabled in about:config."

/**
 * The model's place in a browser without WebGPU: nothing is drawn, and the viewport says why and what to do, rather
 * than staying blank. The rest of the interface works as it does anywhere.
 */
internal class NoWebGpu : ModelSurface {
    override fun draw(canvas: org.jetbrains.skia.Canvas, frame: ModelFrame, ready: () -> Unit) = Unit

    @Composable
    override fun Host(modifier: Modifier) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 460.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                Text(NO_WEBGPU_TITLE, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                Text(
                    NO_WEBGPU_HELP,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
