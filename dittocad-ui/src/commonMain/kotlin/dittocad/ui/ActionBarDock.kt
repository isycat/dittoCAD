package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DragIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.HoverTooltip
import kotlinx.coroutines.flow.conflate

/** Whether the action bar has anything to offer in [session] now: a sketch's tools, what can be made, or the selection's actions. */
fun actionBarShows(workspace: Workspace, session: Session): Boolean =
    session.view.sketch.feature != null || session.view.inPart || workspace.offers.now(workspace).isNotEmpty()

/**
 * What the selection offers in the action bar, each action as it is called and drawn now, as last asked. Asking every
 * action whether it applies costs the more the more the part holds, and nothing is picked from the bar while a drag is
 * held: the answer is kept while a drag that changes the document goes on with the selection it was asked of, and
 * asked again when the drag ends.
 */
internal class Offers {
    private var kept: Triple<Session, Selection, List<Pair<Command, Look>>>? = null

    /** How many times every action was asked whether it applies, over this one's life: what the bar costs, counted. */
    var asked = 0
        private set

    fun now(workspace: Workspace): List<Pair<Command, Look>> {
        val session = workspace.front
        val selection = session?.view?.selection
        kept?.takeIf { session?.gesturing == true && it.first === session && it.second == selection }?.let { return it.third }
        asked++
        return workspace.commands.filter { it.onBar(workspace) }.map { it to it.lookIn(workspace) }.also {
            kept = if (session != null && selection != null) Triple(session, selection, it) else null
        }
    }
}

/**
 * The one action bar (owner report 169), only what fits what is being done: in a sketch, the sketch's tools; elsewhere,
 * what can be made in the part being edited, then the selection's actions where something is selected. It stands
 * where the panels keep it, at the bottom's middle at first, and its grip carries it to any corner or the top's middle,
 * as the view cube is carried.
 */
@Composable
fun DockedActionBar(workspace: Workspace, session: Session) {
    SideEffect { PanelWork.seen("DockedActionBar") }
    // The model answers a pick in the frame it is made; the bar follows in the next.
    if (!aFrameLater { actionBarShows(workspace, session) }) return
    val place = workspace.places.bar
    val carrying = rememberAnchorCarrying(Docked.BAR, place, workspace.places.cube) { anchor, atEdge ->
        workspace.places.bar = anchor
        atEdge?.let { workspace.places.cubeAtEdge = !it }
    }
    val sketch = session.view.sketch.feature
    Column(carrying.modifier.testTag(ACTION_BAR), horizontalAlignment = Alignment.CenterHorizontally) {
        ActionBar(Modifier.height(ACTION_BAR_HEIGHT).testTag(if (sketch != null) SKETCH_BAR else CREATE_BAR)) {
            Grip(carrying.carry)
            if (sketch != null) SketchActions(workspace, session) else PartActions(workspace, session)
        }
    }
}

/**
 * Outside a sketch: with nothing selected, what can be made in the part being edited; with something, what acts on it
 * (owner report 288).
 */
@Composable
private fun RowScope.PartActions(workspace: Workspace, session: Session) {
    SideEffect { PanelWork.seen("PartActions") }
    // Each found by value, so that what it depends on found anew, as the selection is on every step of a drag, composes
    // the bar again only where what it shows changed.
    val making = aFrameLater { session.view.inPart && session.view.selection == Selection.Empty }
    if (making) CreateActions(workspace, session)
    val actions = aFrameLater {
        workspace.offers.now(workspace).map { (command, look) ->
            Offered(command.id, checkNotNull(look.icon) { Language.spoken.isOfferedByTheSelectionWithout(command.id) }, look.title)
        }
    }
    if (actions.isEmpty()) return
    SideEffect { PanelWork.actions++ }
    if (making) {
        VerticalDivider(
            Modifier.height(DIVIDER).padding(horizontal = 4.dp),
            color = MaterialTheme.colorScheme.outlineVariant,
        )
    }
    Row(Modifier.testTag(SELECTION_ACTIONS), verticalAlignment = Alignment.CenterVertically) {
        actions.forEach { offer ->
            ToolButton(offer.icon, offer.title + keysOf(workspace, offer.id), lit = false) { workspace.runCommand(offer.id) }
        }
    }
}

/** A command the selection offers, as its button shows it; compared by value. */
private data class Offered(val id: String, val icon: ImageVector, val title: String)

/** What carries the action bar: pulled past [CARRY_DEAD_ZONE], the bar goes with the pointer. */
@Composable
private fun Grip(carry: Carry) {
    val deadZone = with(LocalDensity.current) { CARRY_DEAD_ZONE.toPx() }
    // How far the press under way has pulled the grip, null while none is; and whether that carries the bar.
    val pull = remember { arrayOfNulls<Offset>(1) }
    val carried = remember { booleanArrayOf(false) }
    val input = Modifier.pointerSteps(carry) { step ->
        when (step.kind) {
            StepKind.PRESS -> if (!step.consumed) {
                pull[0] = Offset.Zero
                carried[0] = false
            }
            StepKind.MOVE, StepKind.RELEASE -> pull[0]?.let { was ->
                val pulled = was + step.moved
                pull[0] = pulled
                if (!carried[0] && pulled.getDistance() > deadZone) {
                    carried[0] = true
                    claim()
                }
                if (carried[0]) carry.carry(pulled)
                if (step.kind == StepKind.RELEASE) {
                    pull[0] = null
                    if (carried[0]) carry.letGo()
                    carried[0] = false
                }
            }
            else -> Unit
        }
    }
    HoverTooltip(tooltip = { Tip(MOVE) }) {
        Box(
            Modifier.width(GRIP_WIDTH).fillMaxHeight().pointerHoverIcon(PointerIcon.Hand).then(input).testTag(ACTION_BAR_GRIP),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.DragIndicator, MOVE, Modifier.size(GRIP_ICON), tint = MaterialTheme.colorScheme.outline)
        }
    }
}

/**
 * What [read] finds, as it was a frame ago: what the panels show of a pick follows the model's own answer to it by one
 * frame, so the frame the model answers in composes nothing of theirs. Composing an inspector's fields in that frame held
 * the highlight back 15 to 30 ms (2026-11-13). [read] is followed outside composition and compared by value, so what it
 * reads found anew, as on each step of a drag, composes the caller once, and only when what it finds changed.
 */
@Composable
internal fun <T> aFrameLater(read: () -> T): T = aFrameLaterState(read).value

/** [aFrameLater] as the state it is kept in: read where it is wanted, as in a derived state, it composes only there. */
@Composable
internal fun <T> aFrameLaterState(read: () -> T): State<T> {
    val reading by rememberUpdatedState(read)
    val shown = remember { mutableStateOf(Snapshot.withoutReadObservation(read)) }
    LaunchedEffect(Unit) {
        snapshotFlow { reading() }.conflate().collect { value ->
            if (shown.value != value) {
                withFrameNanos { }
                shown.value = value
            }
        }
    }
    return shown
}

/** Marks the action bar, its grip, and the selection's actions in it. */
const val ACTION_BAR = "action-bar"
const val ACTION_BAR_GRIP = "action-bar-grip"
const val SELECTION_ACTIONS = "selection-actions"

/** How tall the action bar stands. */
val ACTION_BAR_HEIGHT = 48.dp

private val MOVE: String get() = Language.spoken.move()
private val GRIP_WIDTH = 20.dp
private val GRIP_ICON = 20.dp
private val DIVIDER = 28.dp
