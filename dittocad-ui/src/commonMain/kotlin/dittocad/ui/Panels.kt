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
import androidx.compose.material3.Text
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

/** Which edge of the viewport a panel docks at. */
enum class Side { LEFT, RIGHT }

/** The panels that float over the viewport, each with its icon and where it starts. */
enum class Panel(private val titleSaid: () -> String, val icon: ImageVector, val start: PanelPlace) {
    ELEMENTS({ Language.spoken.elements() }, Icons.Outlined.AccountTree, PanelPlace(Side.LEFT, collapsed = false, width = 272.dp)),
    INSPECTOR({ Language.spoken.inspector() }, Icons.Outlined.Tune, PanelPlace(Side.RIGHT, collapsed = false, width = 320.dp)),
    ;

    /** The words, in the language spoken now. */
    val title: String get() = titleSaid()
}

/**
 * Where a panel is and how it shows: the edge it docks at, in the stack at that edge's top or, where [bottom], the one at
 * its bottom (owner report 325), or [at] where it floats over the viewport instead, from the viewport's top left;
 * whether it is folded to its title; and its width.
 */
data class PanelPlace(val side: Side, val collapsed: Boolean, val width: Dp, val at: DpOffset? = null, val bottom: Boolean = false) {
    /** As kept in the preferences: `left,open,272`, at the bottom `left:bottom,open,272`, floating `left,open,272,480,120`. */
    fun written(): String = listOfNotNull(
        side.name.lowercase() + if (bottom) ":$BOTTOM" else "",
        if (collapsed) COLLAPSED else OPEN,
        width.value.toInt(),
        at?.let { "${it.x.value.toInt()},${it.y.value.toInt()}" },
    ).joinToString(",")

    companion object {
        const val COLLAPSED = "collapsed"
        const val OPEN = "open"
        const val BOTTOM = "bottom"
        val WIDTHS = 200.dp..560.dp

        /** A place as [written] writes it, or null for anything else. */
        fun read(text: String): PanelPlace? {
            val parts = text.split(',')
            val (edge, stack) = parts.getOrNull(0).orEmpty().split(':').let { it.first() to it.getOrNull(1) }
            val side = Side.entries.firstOrNull { it.name.lowercase() == edge }
            val collapsed = mapOf(COLLAPSED to true, OPEN to false)[parts.getOrNull(1)]
            val width = parts.getOrNull(2)?.toIntOrNull()?.dp?.takeIf { it in WIDTHS }
            val at = parts.drop(FLOATS_FROM).mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 }?.let { (x, y) -> DpOffset(x.dp, y.dp) }
            val whole = parts.size == FLOATS_FROM || (parts.size == FLOATS_FROM + 2 && at != null)
            val known = side != null && collapsed != null && width != null && (stack == null || stack == BOTTOM)
            return if (known && whole) PanelPlace(side, collapsed, width, at, bottom = stack == BOTTOM) else null
        }

        // Where a floating panel's place begins in what is kept.
        private const val FLOATS_FROM = 3
    }
}

/** Every panel's place, kept per user in [preferences] as it changes. */
class PanelPlaces(private val preferences: Preferences) {
    private val places = mutableStateMapOf<Panel, PanelPlace>()

    /** The panels in the order they stand in, top to bottom, where they dock together; kept as it changes. */
    var order: List<Panel> by mutableStateOf(
        preferences[ORDER]?.split(',')?.mapNotNull { kept -> Panel.entries.firstOrNull { it.name.lowercase() == kept } }
            ?.let { it + (Panel.entries - it.toSet()) } ?: Panel.entries,
    )
        private set

    private var cubeAt: Anchor by mutableStateOf(kept(CUBE) ?: Anchor.TOP_RIGHT)
    private var barAt: Anchor by mutableStateOf(kept(BAR) ?: Anchor.BOTTOM_CENTRE)
    private var cubeEdge: Boolean by mutableStateOf(preferences[CUBE_EDGE] != INNER)

    /**
     * Whether the inspector shows with nothing selected, the part or the document; hidden at first, so it stands only
     * for what is selected, the part included where it is picked (owner report 324). A setting, kept as it changes,
     * which putting the panels back where they start leaves as it is.
     */
    var inspectorAlways: Boolean by mutableStateOf(preferences[INSPECTOR_ALWAYS] == ON)
        private set

    fun inspectorAlways(always: Boolean) {
        inspectorAlways = always
        preferences[INSPECTOR_ALWAYS] = if (always) ON else null
    }

    /**
     * Whether the title bar shows the command search box; shown at first. Hidden, the command palette's keys still open
     * the palette. A setting, kept as it changes, which putting the panels back where they start leaves as it is.
     */
    var commandBox: Boolean by mutableStateOf(preferences[COMMAND_BOX] != OFF)
        private set

    fun commandBox(shown: Boolean) {
        commandBox = shown
        preferences[COMMAND_BOX] = if (shown) null else OFF
    }

    /** Where the view cube stands; kept as it changes. */
    var cube: Anchor
        get() = cubeAt
        set(place) {
            cubeAt = place
            preferences[CUBE] = place.name.lowercase()
        }

    /** Where the action bar stands; kept as it changes. */
    var bar: Anchor
        get() = barAt
        set(place) {
            barAt = place
            preferences[BAR] = place.name.lowercase()
        }

    /**
     * Where the view cube and the action bar stand at one place, whether the cube is the one at the edge, the bar inside
     * it, as at first; else the bar is at the edge (owner report 201). Kept as it changes.
     */
    var cubeAtEdge: Boolean
        get() = cubeEdge
        set(edge) {
            cubeEdge = edge
            preferences[CUBE_EDGE] = if (edge) null else INNER
        }

    private fun kept(key: String): Anchor? = preferences[key]?.let { kept -> Anchor.entries.firstOrNull { it.name.lowercase() == kept } }

    /** Puts [panel] just before [before] in the order, or last where that is null. */
    fun move(panel: Panel, before: Panel?) {
        val rest = order - panel
        val at = before?.let { rest.indexOf(it) }?.takeIf { it >= 0 } ?: rest.size
        order = rest.take(at) + panel + rest.drop(at)
        preferences[ORDER] = order.joinToString(",") { it.name.lowercase() }
    }

    /** Opens [panel] where it is folded to its title, as a click on its title does. */
    fun unfold(panel: Panel) {
        this[panel].takeIf { it.collapsed }?.let { this[panel] = it.copy(collapsed = false) }
    }

    operator fun get(panel: Panel): PanelPlace = places[panel] ?: (preferences[key(panel)]?.let(PanelPlace::read) ?: panel.start)

    operator fun set(panel: Panel, place: PanelPlace) {
        places[panel] = place
        preferences[key(panel)] = place.written()
    }

    /** Puts every panel back where it starts, keeping nothing for any. */
    fun reset() {
        Panel.entries.forEach { panel ->
            places -= panel
            preferences[key(panel)] = null
        }
        order = Panel.entries
        preferences[ORDER] = null
        cubeAt = Anchor.TOP_RIGHT
        preferences[CUBE] = null
        barAt = Anchor.BOTTOM_CENTRE
        preferences[BAR] = null
        cubeEdge = true
        preferences[CUBE_EDGE] = null
    }

    private fun key(panel: Panel) = "panel.${panel.name.lowercase()}"

    private companion object {
        const val ORDER = "panel.order"
        const val CUBE = "panel.view-cube"
        const val BAR = "panel.action-bar"
        const val CUBE_EDGE = "panel.view-cube-edge"
        const val INNER = "inner"
        const val INSPECTOR_ALWAYS = "panel.inspector-always"
        const val ON = "on"
        const val COMMAND_BOX = "title-bar.command-box"
        const val OFF = "off"
    }
}

/** Marks each panel's frame, folded or open, by its title; and its title bar. */
const val PANEL = "panel"
const val PANEL_TITLE = "panel-title"

/**
 * The room the panels have over the viewport: where it is in the window and how big, and, while a panel is dragged,
 * which edge it docks at if let go now and how wide it is, for the viewport to show where it would go.
 */
class PanelArea {
    var origin: Offset by mutableStateOf(Offset.Zero)
    var size: IntSize by mutableStateOf(IntSize.Zero)
    var moving: Panel? by mutableStateOf(null)
    var docking: Docking? by mutableStateOf(null)

    /** While a panel is carried to an edge with other panels, the height in the window it would go in among them. */
    var slot: Float? by mutableStateOf(null)

    /** While the view cube or the action bar is carried, where it would stand if let go now. */
    var anchorSlot: AnchorSlot? by mutableStateOf(null)

    /** Where each panel is drawn in the window, as it last stood still. */
    val bounds = mutableStateMapOf<Panel, Rect>()

    /**
     * Where each thing standing over the viewport is drawn in the window, as it last stood still: the panels, the view
     * cube and the action bar, each by a key of its own. What is written on the model keeps clear of them.
     */
    val over = mutableStateMapOf<Any, Rect>()
}

/** Where a carried panel would dock if let go now: the edge, in the stack at its top or its bottom, and how wide it is. */
data class Docking(val side: Side, val bottom: Boolean, val width: Dp)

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
    places: PanelPlaces,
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
        val change = with(density) { gone.x.toDp() } * if (place.side == Side.RIGHT && place.at == null) -1f else 1f
        places[panel] = places[panel].copy(width = (widthAtStart[0] + change).coerceIn(PanelPlace.WIDTHS))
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
                    val inner = if (place.side == Side.RIGHT && place.at == null) Alignment.CenterStart else Alignment.CenterEnd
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
private fun rememberCarrying(panel: Panel, places: PanelPlaces): Carrying {
    val area = LocalPanelArea.current
    val density = LocalDensity.current
    var shift by remember { mutableStateOf(Offset.Zero) }
    var bounds by remember { mutableStateOf(Rect.Zero) }
    // Where on the title bar it was taken hold of.
    var grip by remember { mutableStateOf(Offset.Zero) }
    val pointer = { bounds.top + grip.y + shift.y }
    fun docked(side: Side, bottom: Boolean) = places.order.filter {
        it != panel && places[it].side == side && places[it].at == null && places[it].bottom == bottom && it in area.bounds
    }

    // Let go in the viewport's lower half, it docks in the stack at the edge's bottom.
    fun lower() = pointer() - area.origin.y > area.size.height / 2f
    fun dropped(shifted: Offset): Pair<DpOffset, Side?> {
        val near = with(density) { DOCK_NEAR.toPx() }
        val gap = with(density) { PANEL_GAP.toPx() }
        val left = bounds.left - area.origin.x + shifted.x
        val top = bounds.top - area.origin.y + shifted.y
        val side = when {
            left <= near -> Side.LEFT
            left + bounds.width >= area.size.width - near -> Side.RIGHT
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
            val before = stack.firstOrNull { other -> area.bounds[other]?.let { b -> b.center.y > pointer() } == true }
            val rest = places.order - panel
            places.move(panel, before ?: stack.lastOrNull()?.let { last -> rest.getOrNull(rest.indexOf(last) + 1) })
        }
        places[panel] = places[panel].copy(
            side = side ?: places[panel].side,
            at = if (side == null) at else null,
            bottom = if (side == null) places[panel].bottom else bottom,
        )
        shift = Offset.Zero
        area.moving = null
        area.docking = null
        area.slot = null
    }

    // Among the other panels of the stack at [side], the height the pointer would put it at: in the gap before the first
    // whose middle is below the pointer, or after the last; null where there are none.
    fun slotAt(side: Side, bottom: Boolean): Float? {
        val others = docked(side, bottom).mapNotNull { area.bounds[it] }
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
                    area.moving = panel
                    claim()
                }
                if (carried) {
                    shift = pulled
                    area.docking = dropped(shift).second?.let { Docking(it, lower(), places[panel].width) }
                    area.slot = area.docking?.let { slotAt(it.side, it.bottom) }
                }
            }
            else -> Unit
        }
    }
    // A panel gone, as the inspector with nothing selected is, holds no place among the others.
    DisposableEffect(panel) { onDispose { area.bounds -= panel } }
    val drawn = Modifier.onGloballyPositioned {
        if (shift == Offset.Zero) {
            bounds = it.boundsInWindow()
            area.bounds[panel] = bounds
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
 * as the title bar's buttons are (owner report 235), with its [description] as a tooltip.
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

/**
 * The panels on one [side] that [shows], sharing the height between them: [top] first, then the stack docked at the
 * top, and packed against the bottom the stack docked there (owner report 325), then [bottom], where there is one.
 * Each panel draws as one element, so the arrangement knows where the bottom's begin.
 */
@Composable
fun PanelColumn(
    side: Side,
    places: PanelPlaces,
    modifier: Modifier = Modifier,
    shows: (Panel) -> Boolean = { true },
    top: @Composable () -> Unit = {},
    bottom: (@Composable () -> Unit)? = null,
    panel: @Composable ColumnScope.(Panel) -> Unit,
) {
    val (low, high) = places.order.filter { places[it].side == side && places[it].at == null && shows(it) }.partition { places[it].bottom }
    val align = if (side == Side.LEFT) Alignment.Start else Alignment.End
    val arrangement = remember(high.size) { TopAndBottom(1 + high.size) }
    Column(modifier.fillMaxHeight(), horizontalAlignment = align, verticalArrangement = arrangement) {
        Column(horizontalAlignment = align) { top() }
        high.forEach { panel(it) }
        low.forEach { panel(it) }
        Column(horizontalAlignment = align) { bottom?.invoke() }
    }
}

/** Spaced by [PANEL_GAP], the first [upper] from the top and the rest packed against the bottom. */
private class TopAndBottom(private val upper: Int) : Arrangement.Vertical {
    override val spacing = PANEL_GAP

    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        val gap = spacing.roundToPx()
        var y = 0
        sizes.indices.take(upper).forEach { index ->
            outPositions[index] = y
            y += sizes[index] + gap
        }
        y = totalSize
        sizes.indices.drop(upper).reversed().forEach { index ->
            y -= sizes[index]
            outPositions[index] = y
            y -= gap
        }
    }
}

/**
 * The panels that float, each where it was let go, kept within [width] by [height] of room; and, while a panel is
 * carried near an edge, where it would dock there: only where docked panels go, clear of what is [anchored] at that
 * edge's top and bottom (the view cube, the action bar).
 */
@Composable
fun FloatingPanels(
    places: PanelPlaces,
    width: Dp,
    height: Dp,
    anchored: (side: Side, top: Boolean) -> Dp,
    shows: (Panel) -> Boolean = { true },
    panel: @Composable ColumnScope.(Panel) -> Unit,
) {
    val area = LocalPanelArea.current
    area.docking?.let { (side, bottom, wide) ->
        val colors = MaterialTheme.colorScheme
        // The half of the edge whose stack it would join.
        Column(Modifier.fillMaxHeight().width(width).padding(PANEL_GAP)) {
            if (bottom) Spacer(Modifier.weight(1f))
            Box(
                Modifier.align(if (side == Side.LEFT) Alignment.Start else Alignment.End)
                    .padding(
                        top = if (bottom) PANEL_GAP / 2 else anchored(side, true),
                        bottom = if (bottom) anchored(side, false) else PANEL_GAP / 2,
                    )
                    .width(wide).weight(1f)
                    .testTag(DOCK_PLACE)
                    .background(colors.primary.copy(alpha = DOCK_FILL), MaterialTheme.shapes.medium)
                    .border(1.dp, colors.primary.copy(alpha = DOCK_EDGE), MaterialTheme.shapes.medium),
            )
            if (!bottom) Spacer(Modifier.weight(1f))
        }
        // Among the panels there, the gap it would go in.
        area.slot?.let { slot ->
            Canvas(Modifier.fillMaxHeight().width(width)) {
                val (gap, across) = PANEL_GAP.toPx() to wide.toPx()
                val left = if (side == Side.LEFT) gap else size.width - gap - across
                val y = slot - area.origin.y
                drawLine(colors.primary, Offset(left, y), Offset(left + across, y), SLOT_LINE.toPx(), StrokeCap.Round)
            }
        }
    }
    Panel.entries.filter(shows).forEach { floating ->
        val place = places[floating]
        val at = place.at ?: return@forEach
        val x = at.x.coerceIn(0.dp, (width - place.width).coerceAtLeast(0.dp))
        val y = at.y.coerceIn(0.dp, (height - PANEL_GAP).coerceAtLeast(0.dp))
        Column(Modifier.offset(x, y).heightIn(max = (height - y - PANEL_GAP).coerceAtLeast(HEADER))) { panel(floating) }
    }
}

/** Marks where a carried panel would dock if let go now. */
const val DOCK_PLACE = "dock-place"

private val HEADER = 40.dp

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

// How thick the line is that shows the gap among docked panels a carried one would go in.
private val SLOT_LINE = 3.dp

/** The space between panels, and between them and the viewport's edges. */
val PANEL_GAP = 10.dp

// How far the halo round an icon standing on the model reaches.
private val ICON_HALO = 3.dp
