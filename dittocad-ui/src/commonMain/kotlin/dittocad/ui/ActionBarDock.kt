package dittocad.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.ActionBar
import com.isycat.compose.ditto.BarPlace
import com.isycat.compose.ditto.CubePlace
import com.isycat.compose.ditto.DarkColors
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Edge
import com.isycat.compose.ditto.Tool
import com.isycat.compose.ditto.ViewCubeSize
import com.isycat.editormodule.host.ActionBarPiece
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop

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
        return workspace.commands.filter { it.onBar(workspace) }.map { it to it.offeredLook(workspace) }.also {
            kept = if (session != null && selection != null) Triple(session, selection, it) else null
        }
    }
}

/**
 * The one action bar (regression case 169), only what fits what is being done: in a sketch, the sketch's tools; elsewhere,
 * what can be made in the part being edited, then the selection's actions where something is selected. It fills the
 * view and stands where [ViewPlaces.bar] keeps it, at the bottom's middle at first; its grip docks it at any edge or
 * leaves it anywhere. [keepsClear] is what lies along the view's sides, which it stands inside of there.
 */
@Composable
fun DockedActionBar(workspace: Workspace, session: Session, keepsClear: PaddingValues, modifier: Modifier = Modifier) {
    SideEffect { PanelWork.seen("DockedActionBar") }
    val place = workspace.places.bar
    LaunchedEffect(place) { snapshotFlow { place.saved }.drop(1).collect(workspace.places::keepBar) }
    // The model answers a pick in the frame it is made; the bar follows in the next.
    if (!aFrameLater { actionBarShows(workspace, session) }) return
    val sketch = session.view.sketch.feature
    val groups = if (sketch != null) sketchTools(workspace, session) else partTools(workspace, session)
    val long = barLength(groups)
    // What a sketch is made into and its Finish stay out where the bar has little room; its other tools go under More first.
    val staying = groups.takeLast(if (sketch != null) 1 else 0)
    val least = barLength(2 + staying.size, 2 + staying.sumOf { it.size })
    val foot = footRoom(long, least, workspace.places.cube)
    StandsAlongItsEdge(place, long, foot)
    val sideways = place.at == BarPlace.At.Left || place.at == BarPlace.At.Right
    ActionBar(
        groups.dropLast(staying.size),
        staying,
        place,
        modifier.graphicsLayer().testTag(
            if (sketch != null) {
                SKETCH_BAR
            } else if (groups.first().isNotEmpty()) {
                CREATE_BAR
            } else {
                SELECTION_ACTIONS
            },
        ),
        when {
            sideways -> keepsClear
            place.at == BarPlace.At.Bottom -> PaddingValues(foot.start, ACTION_BAR_EDGE, foot.end, ACTION_BAR_EDGE)
            else -> PaddingValues(ACTION_BAR_EDGE)
        },
    )
}

/** What a bar along the view's foot leaves free at its [start] and its [end]. */
private data class FootRoom(val start: Dp, val end: Dp, val below: Boolean = false)

/**
 * The bar stays between the panels and corners where they leave room for its fixed tools, one drawing tool and More.
 */
@Composable
private fun footRoom(long: Dp, least: Dp, cube: CubePlace): FootRoom {
    val area = LocalViewRoom.current
    val places = LocalPanelPlaces.current
    val density = LocalDensity.current
    // By value: panels moved or sized elsewhere compose nothing here.
    return remember(area, places, density, long, least, cube) {
        derivedStateOf {
            with(density) {
                val width = area.size.width.toDp()
                val high = area.origin.y + area.size.height - (ACTION_BAR_HEIGHT + ACTION_BAR_EDGE + PANEL_GAP).toPx()
                fun low(side: Edge): Dp = area.panels.filter { places?.docked(side, listOf(it)) == true }
                    .mapNotNull { places?.bounds(it) }.filter { it.bottom > high }
                    .maxOfOrNull { if (side == Edge.Left) (it.right - area.origin.x).toDp() else width - (it.left - area.origin.x).toDp() }
                    ?: 0.dp
                fun sideWidth(side: Edge): Dp =
                    if (places != null && places.docked(side, area.panels)) PANEL_EDGE + places.width(side) else 0.dp
                val status = if (cube == CubePlace.BottomLeft) PANEL_EDGE + ViewCubeSize else EYE_ROOM - PANEL_GAP
                val eye = if (cube == CubePlace.BottomRight) EYE_EDGE + ViewCubeSize else EYE_ROOM - PANEL_GAP
                // Use dock widths here so moving the panels up cannot change which row the bar needs.
                if (width < maxOf(status, sideWidth(Edge.Left)) + least + sideWidth(Edge.Right) + eye) {
                    FootRoom(ACTION_BAR_EDGE, ACTION_BAR_EDGE, below = true)
                } else {
                    val left = maxOf(status, low(Edge.Left))
                    val right = maxOf(low(Edge.Right), eye + (places?.eyeEdge() ?: EYE_EDGE) - EYE_EDGE)
                    val gap = ((width - left - right - least) / 2).coerceIn(0.dp, PANEL_GAP)
                    val spare = width - long
                    val start = left + gap
                    val end = right + gap
                    FootRoom(maxOf(start, minOf(end, spare - end)), maxOf(end, minOf(start, spare - start)))
                }
            }
        }
    }.value
}

/** Keeps the room the bar [long] takes at most, docked at [place] with [foot] left free there, as standing over the view: what is written on the model keeps clear of it. */
@Composable
private fun StandsAlongItsEdge(place: BarPlace, long: Dp, foot: FootRoom) {
    val area = LocalViewRoom.current
    val density = LocalDensity.current
    val at = place.at
    val bottom = at == BarPlace.At.Bottom
    val shift = if (bottom) (foot.start - foot.end) / 2 else 0.dp
    val available = with(density) { area.size.width.toDp() } - foot.start - foot.end
    val length = if (bottom) minOf(long, available.coerceAtLeast(0.dp)) else long
    val room = remember(area.origin, area.size, at, length, shift, density) {
        val view = Rect(area.origin, Size(area.size.width.toFloat(), area.size.height.toFloat()))
        val (along, across) = with(density) { length.toPx() to (ACTION_BAR_HEIGHT + ACTION_BAR_EDGE).toPx() }
        when (at) {
            BarPlace.At.Bottom -> {
                val middle = view.center.x + with(density) { shift.toPx() }
                Rect(middle - along / 2, view.bottom - across, middle + along / 2, view.bottom)
            }
            BarPlace.At.Top -> Rect(view.center.x - along / 2, view.top, view.center.x + along / 2, view.top + across)
            else -> null
        }
    }
    DisposableEffect(area, room, length, shift, foot.below) {
        if (room != null) area.over[ACTION_BAR] = room
        area.bar = length
        area.barInset = if (bottom && foot.below) ACTION_BAR_HEIGHT + ACTION_BAR_EDGE else 0.dp
        area.barShift = shift
        onDispose {
            area.over -= ACTION_BAR
            area.bar = 0.dp
            area.barInset = 0.dp
            area.barShift = 0.dp
        }
    }
}

/** How long a bar of [groups] is at most. */
private fun barLength(groups: List<List<Tool>>): Dp = barLength(groups.size, groups.sumOf { it.size })

private fun barLength(groups: Int, tools: Int): Dp = BAR_ENDS + BAR_TOOL * tools + BAR_RULE * (groups - 1).coerceAtLeast(0)

/**
 * Outside a sketch: with nothing selected, what can be made in the part being edited; with something, what acts on it
 * (regression case 288).
 */
@Composable
private fun partTools(workspace: Workspace, session: Session): List<List<Tool>> {
    // Each found by value, so that what it depends on found anew, as the selection is on every step of a drag, composes
    // the bar again only where what it shows changed.
    val making = aFrameLater { session.view.inPart && session.view.selection == Selection.Empty }
    val actions = aFrameLater {
        workspace.offers.now(workspace).map { (command, look) ->
            Offered(command.id, checkNotNull(look.icon) { Language.spoken.isOfferedByTheSelectionWithout(command.id) }, look.title)
        }
    }
    SideEffect {
        PanelWork.seen("PartActions")
        if (actions.isNotEmpty()) PanelWork.actions++
    }
    val (every, own) = actions.partition { it.id in Commands.FOR_ANY_SELECTION }
    val (deletes, looks) = every.sortedBy { Commands.FOR_ANY_SELECTION.indexOf(it.id) }.partition { it.id == Commands.DELETE }
    val red = Ditto.colors.error
    fun tools(offers: List<Offered>, color: Color = Color.Unspecified) = offers.map { offer ->
        Tool(offer.title, offer.icon, keysFor(workspace, offer.id), color = color) { workspace.runCommand(offer.id) }
    }
    return listOf(if (making) createTools(workspace, session) else emptyList(), tools(own), tools(looks), tools(deletes, red))
}

/** A piece of dittoCAD's action bar, with its tools alone and with buttons for what every selection can do as well. */
internal fun actionBarPiece(): ActionBarPiece {
    val commands = Commands.STANDARD.associateBy { it.id }
    fun tools(ids: List<String>, color: Color = Color.Unspecified) = ids.map { id ->
        val command = commands.getValue(id)
        Tool(command.title, checkNotNull(command.icon), color = color) {}
    }
    val own = tools(listOf(SketchCommands.NEW_SKETCH, Commands.FILLET, Commands.SHELL, Commands.MIRROR))
    return ActionBarPiece(
        slick = listOf(own),
        clicky = listOf(own, tools(listOf(Commands.HIDE, Commands.ISOLATE)), tools(listOf(Commands.DELETE), DarkColors.error)),
    )
}

/** A command the selection offers, as its button shows it; compared by value. */
private data class Offered(val id: String, val icon: ImageVector, val title: String)

/** The keys that run [command], each apart, as a tool's tooltip shows them. */
internal fun keysFor(workspace: Workspace, command: String): List<String> {
    val written = keysReaching(workspace, command) ?: return emptyList()
    return keyCaps(written)
}

/** Keys as they are written ("Ctrl+Shift+Z"), each apart, as Keycaps shows them. */
internal fun keyCaps(written: String): List<String> =
    written.split(' ').flatMap { key -> if (key.endsWith("+")) listOf(key) else key.split('+') }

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

/** Marks the action bar while it offers what acts on the selection. */
const val SELECTION_ACTIONS = "selection-actions"

/** What the action bar stands over the view by ([ViewRoom.over]). */
const val ACTION_BAR = "action-bar"

/** How tall the action bar stands. */
val ACTION_BAR_HEIGHT = 46.dp

// What a tool, a rule between two groups and the bar's two ends take along it.
private val BAR_TOOL = 40.dp
private val BAR_RULE = 13.dp
private val BAR_ENDS = 34.dp
