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
 * It also shows a model being meshed for Print or Export mesh, from the moment it is asked for until it is written.
 * It moves nothing: it stands over the window.
 */
@Composable
fun OpeningBar(workspace: Workspace, modifier: Modifier = Modifier) {
    val loading = workspace.front?.loading
    // Read in its own tab, shown over that tab alone (owner, 2026-12-02).
    val reading = (workspace.shown as? Tab.Reading)?.name
    // Filled as far as it has ever been for this file: a count come late from one part never takes it back.
    val filled = remember(workspace.front) { BarFilled() }
    // Meshed, its model is still to be given to the GPU and shown: a second or so the first time, with nothing to see.
    val front = workspace.front
    val showing = front != null && workspace.modelDrawing is ModelSurface && !front.view.presented && front.view.shown.bodies.isNotEmpty()
    // Meshed for Print or Export mesh: said at once, the window never seeming to sit still (owner, 2026-12-02: Print froze).
    val meshing = workspace.files?.meshing
    val (name, stage) = when {
        reading != null -> reading to Language.spoken.reading()
        meshing != null -> meshing.title to "Meshing ${meshing.where}"
        loading != null -> workspace.front?.title.orEmpty() to stageOf(loading)
        showing -> workspace.front?.title.orEmpty() to Language.spoken.drawing()
        else -> return
    }
    val colours = MaterialTheme.colorScheme
    Column(
        modifier.width(CARD).background(colours.surfaceContainerHigh, MaterialTheme.shapes.medium).padding(16.dp).testTag(OPENING_BAR),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        Text(name, style = MaterialTheme.typography.titleSmall, color = colours.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        // How long reading or meshing takes is not known as it goes: the bar runs, until making begins or it is written.
        // No bar has the dot that marks its end: it read as a fault, the bar seeming to stop short (owner, 2026-12-02).
        if (reading != null || meshing != null) {
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = colours.primary)
        } else {
            val share = filled.to(barShare(loading))
            LinearProgressIndicator({ share }, Modifier.fillMaxWidth(), color = colours.primary, drawStopIndicator = {})
        }
        Text(stage, style = MaterialTheme.typography.bodySmall, color = colours.onSurfaceVariant)
    }
}

/** The one bar's share for an opening once its file is read: full once all its parts are meshed and it is drawn. */
internal fun barShare(loading: Loading?): Float = loading?.share ?: 1f

/**
 * What the opening says it is at while its parts are made and meshed: the volumes meshed of all there are once every
 * part has begun and the count is whole, as the bar then fills by; before that, the volumes meshed so far, never "81 of
 * 81" over a bar not half full (owner, 2026-12-02).
 */
internal fun stageOf(loading: Loading): String = when {
    loading.of != null -> Language.spoken.meshingOfVolumes(loading.meshed, loading.of)
    loading.meshed > 0 -> Language.spoken.meshingVolumesSoFar(loading.meshed)
    else -> Language.spoken.makingVolumes()
}

/** What the bar shows: never less than it has shown. */
internal class BarFilled {
    private var most = 0f

    fun to(share: Float): Float = maxOf(most, share).also { most = it }
}

private val CARD = 320.dp
