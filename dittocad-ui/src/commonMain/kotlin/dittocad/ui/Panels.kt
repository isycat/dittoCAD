package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Edge
import com.isycat.compose.ditto.PanelPlaces
import com.isycat.editormodule.extension.PanelSide
import com.isycat.editormodule.host.OverPlace
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * The panels over a part and over a drawing, in the order they stand in at first at the [side] they start at: compose-lib's
 * panels, each by its [key], under which its place is kept.
 */
enum class Panel(val key: String, val side: Edge) {
    ELEMENTS("elements", Edge.Left),
    DRAWING("drawing", Edge.Left),
    VIEWS("drawing-views", Edge.Left),
    DIMENSIONS("drawing-dimensions", Edge.Left),
    GIT("git", Edge.Left),

    /** What is picked itself; each of the others holds what belongs to it. */
    INSPECTOR("inspector", Edge.Right),

    /** The view of a drawing that is picked. */
    VIEW("drawing-view", Edge.Right),

    /** What is picked in the sketch open. */
    PICKED("picked", Edge.Right),
    CONTROLS("controls", Edge.Right),
    CODE("code", Edge.Right),
    VOLUMES("volumes", Edge.Right),
    PROFILES("profiles", Edge.Right),
    CONSTRAINTS("constraints", Edge.Right),
    FACE_ADJUSTMENTS("face-adjustments", Edge.Right),
    PATTERN("pattern", Edge.Right),
    PARAMETERS("parameters", Edge.Right),
    LINKS("links", Edge.Right),
    PROBLEMS("problems", Edge.Right),
    DOCUMENT_PARAMETERS("document-parameters", Edge.Right),
    DOCUMENT("document", Edge.Right),
    JOINTS("joints", Edge.Right),
}

fun PanelPlaces.show(panel: Panel) = show(panel.key)

fun PanelPlaces.fold(panel: Panel, folded: Boolean) = fold(panel.key, folded)

fun PanelPlaces.folded(panel: Panel): Boolean = folded(panel.key)

/** Where [panel] is drawn in the window, or null while it is not. */
fun PanelPlaces.bounds(panel: Panel): Rect? = bounds(panel.key)

/** dittoCAD's panels as [saved] has them, or where they start. */
fun dittoPanels(saved: String? = null): PanelPlaces {
    val (left, right) = Panel.entries.partition { it.side == Edge.Left }
    return PanelPlaces(left.map { it.key }, right.map { it.key }, saved)
}

/**
 * Where the panels stand, the same in every tab and kept in [preferences]: the screens of several tabs stay composed, so
 * each has places of its own that say where its panels are drawn. [before] is how they stood where nothing is kept yet
 * ([overPanelsPlaces]).
 */
internal class PanelLayouts(private val preferences: Preferences, before: String? = null) {
    private val all = dittoPanels(preferences[PANEL_PLACES] ?: before)
    private val ofTabs = HashMap<Any?, PanelPlaces>()
    private var kept = all.saved

    /** Of the tab in front: what it shows. */
    var inFront: Any? by mutableStateOf(null)

    /** The panels of the tab in front. */
    val front: PanelPlaces get() = of(inFront)

    /** The panels of the tab that shows [shown]: a part's session, or a drawing's tab. */
    fun of(shown: Any?): PanelPlaces = ofTabs.getOrPut(shown) { all.another() }

    /** Keeps how the panels stand, where that changed. */
    fun keep() {
        val now = all.saved
        if (now == kept) return
        kept = now
        preferences[PANEL_PLACES] = now
    }

    fun forget(shown: Any?) {
        ofTabs -= shown
    }
}

private const val PANEL_PLACES = "panel-places"

/**
 * How the person left the three panels dittoCAD had over its view, which the host's [store] still has, as [dittoPanels]
 * takes it; null where they never moved any. What belongs to the inspector goes with it, and those docked at an edge's
 * bottom stand at its foot.
 */
fun overPanelsPlaces(store: toolkit.files.Preferences?): String? {
    val had = listOf(
        Panel.ELEMENTS to OverPlace(PanelSide.LEFT, collapsed = false, width = 272.dp),
        Panel.INSPECTOR to OverPlace(PanelSide.RIGHT, collapsed = false, width = 320.dp),
        Panel.GIT to OverPlace(PanelSide.LEFT, collapsed = false, width = 272.dp, bottom = true),
    )
    val kept = store?.let { had.associate { (panel, _) -> panel to it.read("panel.${panel.key}")?.let(OverPlace::read) } }.orEmpty()
    val order = store?.read("panel.order")?.split(',').orEmpty()
    if (kept.values.all { it == null } && order.all { it.isEmpty() }) return null
    val placed = had.map { (panel, first) -> panel to (kept[panel] ?: first) }
        .sortedWith(compareBy({ it.second.bottom }, { order.indexOf(it.first.key).takeIf { at -> at >= 0 } ?: order.size }))
    val widths = Panel.entries.map { it.side }.distinct().mapNotNull { side ->
        placed.firstOrNull { (_, place) -> place.edge == side && place.at == null }?.let { "width|$side|${it.second.width.value}" }
    }
    val lines = placed.flatMap { (panel, place) ->
        val line = "${place.edge}|${place.at?.x?.value ?: ""}|${place.at?.y?.value ?: ""}|${place.collapsed}||${panel.key}|${panel.key}"
        val along = Panel.entries.filter { panel == Panel.INSPECTOR && place.at == null && it.side == Edge.Right && it != panel }
        listOf(line) + along.map { "${place.edge}|||false||${it.key}|${it.key}" }
    }
    val low = placed.filter { (_, place) -> place.bottom && place.at == null }.map { (panel, _) -> "low|${panel.key}" }
    return (widths + lines + low).joinToString("\n")
}

private val OverPlace.edge: Edge get() = if (side == PanelSide.LEFT) Edge.Left else Edge.Right

/** Keeps how the panels stand as they come to rest, and as this leaves. */
@Composable
internal fun PanelsKept(layouts: PanelLayouts) {
    LaunchedEffect(layouts) {
        snapshotFlow { layouts.front.saved }.collectLatest {
            delay(PANELS_REST_MILLIS)
            layouts.keep()
        }
    }
    DisposableEffect(layouts) { onDispose { layouts.keep() } }
}

private const val PANELS_REST_MILLIS = 250L

/** The view the panels stand over: where it is in the window and how big, and what else stands over it. */
class ViewRoom {
    var origin: Offset by mutableStateOf(Offset.Zero)
    var size: IntSize by mutableStateOf(IntSize.Zero)

    /** How long the action bar is at most, nothing while it is not there. */
    var bar: Dp by mutableStateOf(0.dp)

    /** How much room the action bar needs below the panels and corners. */
    var barInset: Dp by mutableStateOf(0.dp)

    /** How far from the middle of the view's foot the action bar stands there, towards the right. */
    var barShift: Dp by mutableStateOf(0.dp)

    /**
     * Where the view cube, the action bar, the eye and the status are drawn in the window, each by a key of its own, as it
     * last stood still. What is written on the model keeps clear of them, as of the panels.
     */
    val over = mutableStateMapOf<Any, Rect>()

    /** The keys of the panels that show now, folded ones too. */
    var panels: Set<String> by mutableStateOf(emptySet())
}

/** Keeps where the element it modifies is drawn in [room]'s [ViewRoom.over] under [key], while it [stands] still, until it leaves. */
@Composable
fun standingOver(room: ViewRoom, key: Any, stands: () -> Boolean): Modifier {
    DisposableEffect(room, key) { onDispose { room.over -= key } }
    return Modifier.onGloballyPositioned { if (stands()) room.over[key] = it.boundsInWindow() }
}

/** The view of the tab this stands in, and its panels. */
val LocalViewRoom = staticCompositionLocalOf { ViewRoom() }
val LocalPanelPlaces = staticCompositionLocalOf<PanelPlaces?> { null }

/** The space between panels, and between them and the view's edges. */
val PANEL_GAP = 10.dp
val PANEL_EDGE = 10.dp

/** How far the action bar stands from the view's edge it is docked at, as before the panels moved in to [PANEL_EDGE]. */
val ACTION_BAR_EDGE = 16.dp
