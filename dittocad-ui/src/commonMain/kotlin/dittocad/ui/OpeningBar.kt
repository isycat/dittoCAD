package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Marks what shows a file being opened. */
const val OPENING_BAR = "opening-bar"

/**
 * What shows a file being opened, in the middle of the window over everything, from the moment its name is known until
 * its model is made, meshed and on the screen (owner report 386: a large file sat on a dark window that looked broken): its name, the
 * stage it is at, and a bar, filling as its volumes are meshed where they are counted, running where they are not yet.
 * It moves nothing: it stands over the window.
 */
@Composable
fun OpeningBar(workspace: Workspace, modifier: Modifier = Modifier) {
    val loading = workspace.front?.loading
    val reading = workspace.files?.openingName
    // Meshed, its model is still to be given to the GPU and shown: a second or so the first time, with nothing to see.
    val front = workspace.front
    val showing = front != null && workspace.modelDrawing is ModelSurface && !front.view.presented && front.view.shown.bodies.isNotEmpty()
    val (name, stage) = when {
        reading != null -> reading to "Reading"
        loading != null -> workspace.front?.title.orEmpty() to
            (loading.of?.let { "Meshing ${loading.meshed} of $it volumes" } ?: "Making volumes")
        showing -> workspace.front?.title.orEmpty() to "Drawing"
        else -> return
    }
    val colours = MaterialTheme.colorScheme
    Column(
        modifier.width(CARD).background(colours.surfaceContainerHigh, MaterialTheme.shapes.medium).padding(16.dp).testTag(OPENING_BAR),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        Text(name, style = MaterialTheme.typography.titleSmall, color = colours.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val share = loading?.share?.takeIf { reading == null }
        if (share == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = colours.primary)
        } else {
            LinearProgressIndicator({ share }, Modifier.fillMaxWidth(), color = colours.primary)
        }
        Text(stage, style = MaterialTheme.typography.bodySmall, color = colours.onSurfaceVariant)
    }
}

private val CARD = 320.dp
