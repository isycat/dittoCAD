package dittocad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.outerShadow

/**
 * What an empty part offers to start with, in the middle of its viewport: a sketch, a box, a cylinder or an element,
 * each a click away with the keys that do the same. Dismissed, it stays away for this part; it goes once the part has
 * anything in it.
 */
@Composable
fun StartList(workspace: Workspace, session: Session, modifier: Modifier = Modifier) {
    // Read by value: an edit of a part that already has something in it composes none of this again.
    val empty = watched(session) { session.part.features.isEmpty() && session.part.elements.isEmpty() }
    val offered = empty && session.view.inPart
    val view = session.view
    val busy = view.sketch.feature != null || view.waitsForAPick()
    if (!offered || view.startDismissed || busy) return
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = colors.surfaceContainer,
        modifier = modifier.width(START_WIDTH).testTag(START_LIST).outerShadow(6.dp, MaterialTheme.shapes.medium),
    ) {
        Column(Modifier.padding(bottom = 6.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    Language.spoken.startWith(),
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.primary,
                    modifier = Modifier.weight(1f),
                )
                PanelButton(Icons.Outlined.Close, Language.spoken.dismiss()) { session.view.startDismissed = true }
            }
            STARTS.mapNotNull { id -> workspace.commandsById[id] }.forEach { command ->
                CommandMenuItem(workspace, command) {}
            }
        }
    }
}

/** Marks an empty part's list of first operations. */
const val START_LIST = "start-list"

// What an empty part starts with.
private val STARTS = listOf(SketchCommands.NEW_SKETCH, Commands.ADD_BOX, Commands.ADD_CYLINDER, Commands.NEW_ELEMENT)
private val START_WIDTH = 280.dp

/** Whether something started waits for a pick on the model, as a new sketch waits for its plane: the card stands down (report 334). */
private fun PartView.waitsForAPick(): Boolean =
    sketch.placing || pickingFace != null || pickingCurves != null || reaching != null || cut?.let { it.cutter == null } == true
