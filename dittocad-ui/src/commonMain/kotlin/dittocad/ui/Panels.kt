package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.HoverTooltip
import com.isycat.compose.components.SquareButton
import com.isycat.compose.components.outerShadow
import com.isycat.editormodule.extension.PanelSide
import com.isycat.editormodule.frame.DockPreview
import com.isycat.editormodule.host.OverDocking
import com.isycat.editormodule.host.OverPanel
import com.isycat.editormodule.host.OverPanels
import com.isycat.editormodule.host.OverPlace

/** The edges of the viewport a panel docks at. */
val PANEL_EDGES = listOf(PanelSide.LEFT, PanelSide.RIGHT)

/** dittoCAD's panels, which the host keeps over the viewport ([OverPanels]): each with its icon and where it starts. */
enum class Panel(id: String, private val titleSaid: () -> String, val icon: ImageVector, start: OverPlace) {
    ELEMENTS("elements", {
        Language.spoken.elements()
    }, Icons.Outlined.AccountTree, OverPlace(PanelSide.LEFT, collapsed = false, width = 272.dp)),
    INSPECTOR("inspector", {
        Language.spoken.inspector()
    }, Icons.Outlined.Tune, OverPlace(PanelSide.RIGHT, collapsed = false, width = 320.dp)),
    GIT("git", {
        Language.spoken.gitPanelTitle()
    }, Icons.Outlined.AccountTree, OverPlace(PanelSide.LEFT, collapsed = false, width = 272.dp, bottom = true)),
    ;

    /** The panel as the host keeps it. */
    val over = OverPanel(id, titleSaid, icon, start)

    /** The words, in the language spoken now. */
    val title: String get() = titleSaid()

    companion object {
        /** The panel [over] is. */
        fun of(over: OverPanel): Panel = entries.first { it.over === over }
    }
}

/** dittoCAD's panels, kept in [store] where the host keeps the person's choices; for the session where there is none. */
fun dittoPanels(store: toolkit.files.Preferences?): OverPanels = OverPanels(Panel.entries.map { it.over }, store)

/** dittoCAD's panels, kept in its own [preferences], where no host's settings keep them: a test's workspace. */
fun dittoPanels(preferences: Preferences): OverPanels =
    OverPanels(Panel.entries.map { it.over }, { preferences[it]?.ifEmpty { null } }, { key, value ->
        preferences[key] =
            value.ifEmpty { null }
    })

operator fun OverPanels.get(panel: Panel): OverPlace = this[panel.over]

operator fun OverPanels.set(panel: Panel, place: OverPlace) {
    this[panel.over] = place
}

fun OverPanels.unfold(panel: Panel) = unfold(panel.over)

/** Marks each panel's frame, folded or open, by its title; and its title bar. */
const val PANEL = "panel"
const val PANEL_TITLE = "panel-title"

/**
 * The room the panels have over the viewport: where it is in the window and how big, for the viewport to place what it
 * writes on the model clear of what stands over it.
 */
class PanelArea {
    var origin: Offset by mutableStateOf(Offset.Zero)
    var size: IntSize by mutableStateOf(IntSize.Zero)

    /** While the view cube or the action bar is carried, where it would stand if let go now. */
    var anchorSlot: AnchorSlot? by mutableStateOf(null)

    /**
     * Where each thing standing over the viewport is drawn in the window, as it last stood still: the panels, the view
     * cube and the action bar, each by a key of its own. What is written on the model keeps clear of them.
     */
    val over = mutableStateMapOf<Any, Rect>()
}

/** Keeps where the element it modifies is drawn in [area]'s [PanelArea.over] under [key], while it [stands] still, until it leaves. */
@Composable
fun standingOver(area: PanelArea, key: Any, stands: () -> Boolean): Modifier {
    DisposableEffect(area, key) { onDispose { area.over -= key } }
    return Modifier.onGloballyPositioned { if (stands()) area.over[key] = it.boundsInWindow() }
}

/** The panels' room in the part shown. */
val LocalPanelArea = staticCompositionLocalOf { PanelArea() }

/**
 * A panel over the viewport, on the theme's raised surface with rounded corners: its title with [actions], then its
 * [content], and a handle on its inner edge to resize it. A click on the title bar folds it to its title or opens it
 * again; a drag on the title bar carries it anywhere over the viewport, where it floats when let go, or docks at the
 * edge it is let go near.
 */
@Composable
fun FloatingPanel(
    panel: Panel,
    places: OverPanels,
    modifier: Modifier = Modifier,
    title: String = panel.title,
    heading: (@Composable RowScope.() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val place = places[panel]
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val carrying = rememberCarrying(panel, places)
    // The panel's width as a drag of its edge began, which the drag widens by how far it has gone, once a frame.
    val widthAtStart = remember { arrayOf(0.dp) }
    val resize = Modifier.dragEachFrame(panel, started = { widthAtStart[0] = places[panel].width }, dragged = { gone ->
        val change = with(density) { gone.x.toDp() } * if (place.side == PanelSide.RIGHT && place.at == null) -1f else 1f
        places[panel] = places[panel].copy(width = (widthAtStart[0] + change).coerceIn(OverPlace.WIDTHS))
    }, ended = {})
    val titleHover = remember { MutableInteractionSource() }
    val lit by titleHover.collectIsHoveredAsState()
    val glow = if (lit) Brush.verticalGradient(0f to colors.primary.copy(alpha = TITLE_GLOW), GLOW_REACH to Color.Transparent) else NO_GLOW
    FloatingSurface(
        (if (place.collapsed) Modifier else modifier).width(place.width).then(carrying.modifier).testTag("$PANEL:${panel.title}"),
    ) {
        Box {
            // No room is kept under the content here: what scrolls runs to the panel's very edge, and keeps its own
            // room after its last row ([PANEL_FOOT]), or a strip under the scroll arrow shows the model and no content.
            Column {
                Row(
                    // At least a header's height; a long title wraps onto more lines rather than be cut short.
                    Modifier.fillMaxWidth().heightIn(min = HEADER).hoverable(titleHover).background(glow).then(carrying.title)
                        .testTag("$PANEL_TITLE:${panel.title}").padding(start = 14.dp, end = 4.dp, top = TITLE_WRAP, bottom = TITLE_WRAP),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (heading != null && !place.collapsed) {
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) { heading() }
                    } else {
                        Text(
                            if (place.collapsed) panel.title else title,
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.primary,
                            maxLines = if (place.collapsed) 1 else Int.MAX_VALUE,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    // Only what adds to what the panel lists stands beside its title (docs/ux-standards.md §13).
                    if (!place.collapsed) actions()
                    val folds = if (place.collapsed) Icons.Outlined.KeyboardArrowDown else Icons.Outlined.KeyboardArrowUp
                    Icon(folds, null, Modifier.padding(horizontal = 5.dp).size(ICON), tint = colors.onSurfaceVariant)
                }
                if (!place.collapsed) content()
            }
            if (!place.collapsed) {
                Box(Modifier.matchParentSize()) {
                    val inner = if (place.side == PanelSide.RIGHT && place.at == null) Alignment.CenterStart else Alignment.CenterEnd
                    Box(Modifier.align(inner).width(HANDLE).fillMaxHeight().resizeCursor().then(resize))
                }
            }
        }
    }
}

/** A panel's title bar's gestures, and what draws the panel where a drag has carried it so far. */
private class Carrying(val title: Modifier, val modifier: Modifier)

/**
 * The gestures of [panel]'s title bar: a click folds or opens it; a drag past [CARRY_DEAD_ZONE] carries it, drawn where
 * the pointer takes it, and let go it floats there, or docks at the edge it is within [DOCK_NEAR] of.
 */
@Composable
private fun rememberCarrying(panel: Panel, places: OverPanels): Carrying {
    val area = LocalPanelArea.current
    val density = LocalDensity.current
    var shift by remember { mutableStateOf(Offset.Zero) }
    var bounds by remember { mutableStateOf(Rect.Zero) }
    // Where on the title bar it was taken hold of.
    var grip by remember { mutableStateOf(Offset.Zero) }
    val pointer = { bounds.top + grip.y + shift.y }
    fun docked(side: PanelSide, bottom: Boolean) = places.order.filter {
        it != panel.over && places[it].side == side && places[it].at == null && places[it].bottom == bottom && it in places.bounds
    }

    // Let go in the viewport's lower half, it docks in the stack at the edge's bottom.
    fun lower() = pointer() - area.origin.y > area.size.height / 2f
    fun dropped(shifted: Offset): Pair<DpOffset, PanelSide?> {
        val near = with(density) { DOCK_NEAR.toPx() }
        val gap = with(density) { PANEL_GAP.toPx() }
        val left = bounds.left - area.origin.x + shifted.x
        val top = bounds.top - area.origin.y + shifted.y
        val side = when {
            left <= near -> PanelSide.LEFT
            left + bounds.width >= area.size.width - near -> PanelSide.RIGHT
            else -> null
        }
        val x = left.coerceIn(gap, (area.size.width - bounds.width - gap).coerceAtLeast(gap))
        val y = top.coerceIn(gap, (area.size.height - with(density) { HEADER.toPx() } - gap).coerceAtLeast(gap))
        return with(density) { DpOffset(x.toDp(), y.toDp()) } to side
    }
    fun let() {
        val (at, side) = dropped(shift)
        // Docked, it goes before the first panel of that stack whose middle is below the pointer, else after its last.
        val bottom = side != null && lower()
        side?.let {
            val stack = docked(it, bottom)
            val before = stack.firstOrNull { other -> places.bounds[other]?.let { b -> b.center.y > pointer() } == true }
            val rest = places.order - panel.over
            places.move(panel.over, before ?: stack.lastOrNull()?.let { last -> rest.getOrNull(rest.indexOf(last) + 1) })
        }
        places[panel] = places[panel].copy(
            side = side ?: places[panel].side,
            at = if (side == null) at else null,
            bottom = if (side == null) places[panel].bottom else bottom,
        )
        shift = Offset.Zero
        places.moving = null
        places.docking = null
        places.slot = null
    }

    // Among the other panels of the stack at [side], the height the pointer would put it at: in the gap before the first
    // whose middle is below the pointer, or after the last; null where there are none.
    fun slotAt(side: PanelSide, bottom: Boolean): Float? {
        val others = docked(side, bottom).mapNotNull { places.bounds[it] }
        val half = with(density) { PANEL_GAP.toPx() } / 2
        return others.firstOrNull { it.center.y > pointer() }?.let { it.top - half } ?: others.lastOrNull()?.let { it.bottom + half }
    }
    // A press that stays within the dead zone is a click; past it, the panel is carried with the pointer.
    val deadZone = with(density) { CARRY_DEAD_ZONE.toPx() }
    // How far the press under way has pulled the title, and whether that carries the panel; null while none is.
    val pull = remember { arrayOfNulls<Offset>(1) }
    var carried by remember { mutableStateOf(false) }
    val title = Modifier.pointerSteps(panel) { step ->
        when (step.kind) {
            StepKind.PRESS -> if (!step.consumed) {
                grip = step.position
                pull[0] = Offset.Zero
                carried = false
            }
            StepKind.MOVE, StepKind.RELEASE -> pull[0]?.let { was ->
                // Where it is let go counts too: the last stretch may come with the release.
                val pulled = was + step.moved
                pull[0] = pulled
                if (step.kind == StepKind.RELEASE) {
                    pull[0] = null
                    if (carried) {
                        shift = pulled
                        let()
                    } else if (!step.consumed) {
                        places[panel] = places[panel].let { it.copy(collapsed = !it.collapsed) }
                    }
                    carried = false
                    return@let
                }
                if (!carried && pulled.getDistance() > deadZone) {
                    carried = true
                    places.moving = panel.over
                    claim()
                }
                if (carried) {
                    shift = pulled
                    places.docking = dropped(shift).second?.let { OverDocking(it, lower(), places[panel].width) }
                    places.slot = places.docking?.let { slotAt(it.side, it.bottom) }
                }
            }
            else -> Unit
        }
    }
    // A panel gone, as the inspector with nothing selected is, holds no place among the others.
    DisposableEffect(panel) { onDispose { places.bounds -= panel.over } }
    val drawn = Modifier.onGloballyPositioned {
        if (shift == Offset.Zero) {
            bounds = it.boundsInWindow()
            places.bounds[panel.over] = bounds
        }
    }
        .then(standingOver(area, panel) { shift == Offset.Zero })
        .graphicsLayer {
            translationX = shift.x
            translationY = shift.y
        }
    return Carrying(title, drawn)
}

/**
 * The app's one icon button, in panels, rows, bars and menus alike: lit square under the pointer and while [selected],
 * as the title bar's buttons are (regression case 235), with its [description] as a tooltip.
 */
@Composable
fun PanelButton(
    icon: ImageVector,
    description: String,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    size: Dp = BUTTON,
    iconSize: Dp = ICON,
    halo: Boolean = false,
    onClick: () -> Unit,
) {
    HoverTooltip(tooltip = { Tip(description) }) {
        SquareButton(description, modifier, enabled, selected, width = size, onClick = onClick) { tint ->
            // Standing on the model with no surface behind it, a soft blur of the background round it keeps it readable.
            if (halo) {
                Icon(
                    iconPainter(icon),
                    null,
                    Modifier.size(iconSize).blur(ICON_HALO, BlurredEdgeTreatment.Unbounded),
                    tint = MaterialTheme.colorScheme.background,
                )
            }
            Icon(iconPainter(icon), null, Modifier.size(iconSize), tint = tint)
        }
    }
}

/** A tooltip as the title bar draws its own. */
@Composable
fun Tip(text: String) = Surface(
    shape = MaterialTheme.shapes.small,
    color = MaterialTheme.colorScheme.surfaceContainerHighest,
    modifier = Modifier.outerShadow(4.dp, MaterialTheme.shapes.small),
) {
    Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
}

internal val HEADER = 40.dp

// Space above and below a title that wraps onto more lines.
private val TITLE_WRAP = 4.dp

/** A panel button's side, and so the room a row keeps at its end for one (report 383). */
internal val BUTTON = 28.dp
private val ICON = 18.dp
private val HANDLE = 6.dp

private const val TITLE_GLOW = 0.05f

// How far down the title bar the glow reaches before it is gone.
private const val GLOW_REACH = 0.5f
private val NO_GLOW = SolidColor(Color.Transparent)

// A panel let go this near an edge docks there; where it would dock shows in the accent, this strong.
private val DOCK_NEAR = 48.dp

// How far a title bar is pulled before its panel moves: a click with a little shake folds it instead.
internal val CARRY_DEAD_ZONE = 8.dp
internal const val DOCK_FILL = 0.1f
internal const val DOCK_EDGE = 0.5f

/** How the place a carried panel would dock at shows: in the accent, faint, edged and lined. */
@Composable
fun dockPreview(): DockPreview {
    val colors = MaterialTheme.colorScheme
    return DockPreview(
        colors.primary.copy(alpha = DOCK_FILL),
        colors.primary.copy(alpha = DOCK_EDGE),
        colors.primary,
        MaterialTheme.shapes.medium,
    )
}

/** The space between panels, and between them and the viewport's edges. */
val PANEL_GAP = 10.dp

// How far the halo round an icon standing on the model reaches.
private val ICON_HALO = 3.dp
