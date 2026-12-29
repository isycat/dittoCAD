package dittocad.ui

import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.ItemList
import com.isycat.compose.ditto.ListItem
import com.isycat.compose.ditto.Panel

/**
 * What an empty part offers to start with, in the middle of its viewport: a sketch, a box, a cylinder or an element,
 * each a click away with the keys that do the same. Dismissed, it stays away for this part; it goes once the part has
 * anything in it.
 */
@Composable
fun StartList(workspace: Workspace, session: Session, modifier: Modifier = Modifier) {
    // Read by value: an edit of a part that already has something in it composes none of this again.
    if (!watched(session) { session.offersAStart() }) return
    Panel(
        Language.spoken.startWith(),
        modifier.width(START_WIDTH).testTag(START_LIST),
        actions = { IconButton(Icons.Outlined.Close, Language.spoken.dismiss(), { session.view.startDismissed = true }) },
    ) {
        ItemList(
            STARTS.mapNotNull { id ->
                workspace.commandsById[id]
            }.map { ListItem(it.id, it.title, keysReaching(workspace, it.id).orEmpty(), it.icon) },
            picked = null,
            onPick = { id -> id?.let(workspace::runCommand) },
        )
    }
}

/** Whether what an empty part starts with is offered in the middle of its view. */
internal fun Session.offersAStart(): Boolean = part.features.isEmpty() && part.elements.isEmpty() && view.inPart &&
    !view.startDismissed && view.sketch.feature == null && !view.waitsForAPick()

/** Marks an empty part's list of first operations. */
const val START_LIST = "start-list"

// What an empty part starts with.
private val STARTS = listOf(SketchCommands.NEW_SKETCH, Commands.ADD_BOX, Commands.ADD_CYLINDER, Commands.NEW_ELEMENT)
private val START_WIDTH = 280.dp

/** Whether something started waits for a pick on the model, as a new sketch waits for its plane: the card stands down (report 334). */
private fun PartView.waitsForAPick(): Boolean =
    sketch.placing || pickingFace != null || pickingCurves != null || reaching != null || cut?.let { it.cutter == null } == true
