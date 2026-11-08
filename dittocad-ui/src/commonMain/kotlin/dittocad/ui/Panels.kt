package dittocad.ui

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.HoverTooltip
import com.isycat.compose.components.ScrollHints
import com.isycat.compose.components.middleClickAutoScroll

/** Which edge of the viewport a panel floats at. */
enum class Side { LEFT, RIGHT }

/** The panels that float over the viewport, each with its icon and where it starts. */
enum class Panel(val title: String, val icon: ImageVector, val start: PanelPlace) {
    ELEMENTS("Elements", Icons.Outlined.AccountTree, PanelPlace(Side.LEFT, collapsed = false, width = 272.dp)),
    INSPECTOR("Inspector", Icons.Outlined.Tune, PanelPlace(Side.RIGHT, collapsed = false, width = 320.dp)),
}

/** Where a panel is and how it shows: the edge it floats at, whether it is collapsed to that edge, and its width. */
data class PanelPlace(val side: Side, val collapsed: Boolean, val width: Dp) {
    /** As kept in the preferences: `left,open,272`. */
    fun written(): String = "${side.name.lowercase()},${if (collapsed) COLLAPSED else OPEN},${width.value.toInt()}"

    companion object {
        const val COLLAPSED = "collapsed"
        const val OPEN = "open"
        val WIDTHS = 200.dp..560.dp

        /** A place as [written] writes it, or null for anything else. */
        fun read(text: String): PanelPlace? {
            val parts = text.split(',')
            val side = Side.entries.firstOrNull { it.name.lowercase() == parts.getOrNull(0) }
            val collapsed = mapOf(COLLAPSED to true, OPEN to false)[parts.getOrNull(1)]
            val width = parts.getOrNull(2)?.toIntOrNull()?.dp?.takeIf { it in WIDTHS }
            return if (side == null || collapsed == null || width == null) null else PanelPlace(side, collapsed, width)
        }
    }
}

/** Every panel's place, kept per user in [preferences] as it changes. */
class PanelPlaces(private val preferences: Preferences) {
    private val places = mutableStateMapOf<Panel, PanelPlace>()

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
    }

    private fun key(panel: Panel) = "panel.${panel.name.lowercase()}"
}

/** Marks each panel's frame, collapsed or open, by its title. */
const val PANEL = "panel"

/**
 * A panel floating over the viewport, on the theme's raised surface with rounded corners: its title with [actions],
 * a button to move it to the other edge and one to collapse it there, a handle on its inner edge to resize it, then
 * its [content]. Collapsed, it is a button at its edge that opens it again.
 */
@Composable
fun FloatingPanel(
    panel: Panel,
    places: PanelPlaces,
    modifier: Modifier = Modifier,
    title: String = panel.title,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val place = places[panel]
    val colors = MaterialTheme.colorScheme
    if (place.collapsed) {
        HoverTooltip(tooltip = { Tip("Show ${panel.title.lowercase()}") }) {
            Surface(
                onClick = { places[panel] = place.copy(collapsed = false) },
                shape = MaterialTheme.shapes.medium,
                color = colors.surfaceContainer,
                modifier = Modifier.size(COLLAPSED_SIZE).testTag("$PANEL:${panel.title}"),
            ) {
                Box(contentAlignment = Alignment.Center) { Icon(panel.icon, panel.title, Modifier.size(ICON)) }
            }
        }
        return
    }
    val density = LocalDensity.current
    val resize = rememberDraggableState { delta ->
        val change = with(density) { delta.toDp() } * if (place.side == Side.LEFT) 1f else -1f
        val width = (places[panel].width + change).coerceIn(PanelPlace.WIDTHS)
        places[panel] = places[panel].copy(width = width)
    }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = colors.surfaceContainer,
        shadowElevation = PANEL_SHADOW,
        modifier = modifier.width(place.width).testTag("$PANEL:${panel.title}"),
    ) {
        Box {
            Column(Modifier.padding(bottom = 8.dp)) {
                Row(
                    Modifier.fillMaxWidth().height(HEADER).padding(start = 14.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    actions()
                    val other = if (place.side == Side.LEFT) Side.RIGHT else Side.LEFT
                    PanelButton(Icons.Outlined.SwapHoriz, "Move to the ${other.name.lowercase()}") {
                        places[panel] = place.copy(side = other)
                    }
                    val collapse = if (place.side ==
                        Side.LEFT
                    ) {
                        Icons.AutoMirrored.Outlined.KeyboardArrowLeft
                    } else {
                        Icons.AutoMirrored.Outlined.KeyboardArrowRight
                    }
                    PanelButton(collapse, "Collapse") { places[panel] = place.copy(collapsed = true) }
                }
                content()
            }
            Box(Modifier.matchParentSize()) {
                Box(
                    Modifier.align(if (place.side == Side.LEFT) Alignment.CenterEnd else Alignment.CenterStart)
                        .width(HANDLE)
                        .fillMaxHeight()
                        .resizeCursor()
                        .draggable(resize, Orientation.Horizontal),
                )
            }
        }
    }
}

/** A small icon button in a panel's header or rows, with its [description] as a tooltip. */
@Composable
fun PanelButton(icon: ImageVector, description: String, enabled: Boolean = true, onClick: () -> Unit) {
    HoverTooltip(tooltip = { Tip(description) }) {
        IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(BUTTON)) {
            Icon(icon, description, Modifier.size(ICON), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A tooltip as the title bar draws its own. */
@Composable
fun Tip(text: String) = Surface(
    shape = MaterialTheme.shapes.small,
    color = MaterialTheme.colorScheme.surfaceContainerHighest,
    shadowElevation = 4.dp,
) {
    Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
}

/** The panels on one [side], top to bottom, sharing the height between them; [above] goes first. */
@Composable
fun PanelColumn(
    side: Side,
    places: PanelPlaces,
    modifier: Modifier = Modifier,
    above: @Composable () -> Unit = {},
    panel: @Composable ColumnScope.(Panel) -> Unit,
) {
    Column(
        modifier.fillMaxHeight(),
        horizontalAlignment = if (side == Side.LEFT) Alignment.Start else Alignment.End,
        verticalArrangement = Arrangement.spacedBy(PANEL_GAP),
    ) {
        above()
        Panel.entries.filter { places[it].side == side }.forEach { panel(it) }
    }
}

private val HEADER = 40.dp
private val BUTTON = 28.dp
private val ICON = 18.dp
private val HANDLE = 6.dp
private val COLLAPSED_SIZE = 40.dp
private val PANEL_SHADOW = 6.dp

/** The space between panels, and between them and the viewport's edges. */
val PANEL_GAP = 10.dp

/**
 * A column that scrolls, sized by its content up to the room it has, with compose-lib's faded edges and arrows
 * wherever there is more to see, as cardSTUDIO's lists have them. [fade] is the colour behind it, so the content
 * seems to run out of view; the middle button scrolls it too.
 */
@Composable
fun HintedColumn(
    fade: Color,
    modifier: Modifier = Modifier,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    content: @Composable ColumnScope.() -> Unit,
) {
    val state = rememberScrollState()
    Box {
        Column(modifier.verticalScroll(state).middleClickAutoScroll(state), horizontalAlignment = horizontalAlignment, content = content)
        ScrollHints(state, fadeColor = fade)
    }
}
