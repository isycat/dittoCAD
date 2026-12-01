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
import androidx.compose.runtime.remember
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
 * stage it is at, and one bar for the whole of it, filling once as its parts are made and meshed.
 * It moves nothing: it stands over the window.
 */
@Composable
fun OpeningBar(workspace: Workspace, modifier: Modifier = Modifier) {
    val loading = workspace.front?.loading
    val reading = workspace.files?.openingName
    // Filled as far as it has ever been for this file: a count come late from one part never takes it back.
    val filled = remember(workspace.front) { BarFilled() }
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
        val share = filled.to(barShare(reading != null, loading))
        LinearProgressIndicator({ share }, Modifier.fillMaxWidth(), color = colours.primary)
        Text(stage, style = MaterialTheme.typography.bodySmall, color = colours.onSurfaceVariant)
    }
}

/** The one bar's share for an opening: empty while its file is read, full once all its parts are meshed and it is drawn. */
internal fun barShare(reading: Boolean, loading: Loading?): Float = when {
    reading -> 0f
    loading != null -> loading.share
    else -> 1f
}

/** What the bar shows: never less than it has shown. */
internal class BarFilled {
    private var most = 0f

    fun to(share: Float): Float = maxOf(most, share).also { most = it }
}

private val CARD = 320.dp
