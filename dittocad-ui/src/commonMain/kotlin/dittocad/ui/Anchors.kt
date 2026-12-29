package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Edge

/** Where the view cube stands over the viewport: a corner, or the middle of its top or bottom edge. */
enum class Anchor(val top: Boolean, val side: Edge?, val alignment: Alignment) {
    TOP_LEFT(true, Edge.Left, Alignment.TopStart),
    TOP_CENTRE(true, null, Alignment.TopCenter),
    TOP_RIGHT(true, Edge.Right, Alignment.TopEnd),
    BOTTOM_LEFT(false, Edge.Left, Alignment.BottomStart),
    BOTTOM_CENTRE(false, null, Alignment.BottomCenter),
    BOTTOM_RIGHT(false, Edge.Right, Alignment.BottomEnd),
    ;

    /** Whether it stands at [side]'s edge, at its top where [top] is true, else at its bottom. */
    fun at(side: Edge?, top: Boolean): Boolean = this.side == side && this.top == top

    companion object {
        /**
         * The place nearest a middle at [x], [y] of something [across] wide in a viewport [width] by [height]: by thirds
         * of the way it can travel across, so one too wide for its middle to reach a third still reaches each side, and
         * by halves down.
         */
        fun nearest(x: Float, y: Float, width: Float, height: Float, across: Float = 0f): Anchor {
            val travel = (width - across).coerceAtLeast(1f)
            val along = x - across / 2
            val side = when {
                along < travel / THIRDS -> Edge.Left
                along > travel * (THIRDS - 1) / THIRDS -> Edge.Right
                else -> null
            }
            return entries.first { it.side == side && it.top == y < height / 2 }
        }
    }
}

/** While the view cube is carried from the edge [from], where it would stand if let go now, and how big it is. */
class AnchorSlot(val anchor: Anchor, val size: DpSize, val from: Edge?)

/** What carrying the view cube does: [carry] it this far from where the drag began, and [letGo] of it. */
class Carry(val carry: (Offset) -> Unit, val letGo: () -> Unit)

/** Something carried to an anchor: [modifier] draws it where it has been carried so far, and [carry] carries it. */
class AnchorCarrying(val modifier: Modifier, val carry: Carry)

/**
 * Carrying the view cube, which stands at [current]: a drag takes it with the pointer, showing where it would stand, and
 * let go it is put at the anchor nearest its middle by [place].
 */
@Composable
fun rememberAnchorCarrying(current: Anchor, place: (Anchor) -> Unit): AnchorCarrying {
    val area = LocalViewRoom.current
    val density = LocalDensity.current
    var bounds by remember { mutableStateOf(Rect.Zero) }
    var shift by remember { mutableStateOf(Offset.Zero) }
    fun nearest(shifted: Offset): Anchor = (bounds.center + shifted - area.origin).let {
        Anchor.nearest(it.x, it.y, area.size.width.toFloat(), area.size.height.toFloat(), bounds.width)
    }

    val size = with(density) { DpSize(bounds.width.toDp(), bounds.height.toDp()) }
    val standing = standingOver(area, VIEW_CUBE) { shift == Offset.Zero }
    val modifier = Modifier.onGloballyPositioned { if (shift == Offset.Zero) bounds = it.boundsInWindow() }.then(standing).graphicsLayer {
        translationX = shift.x
        translationY = shift.y
    }
    return AnchorCarrying(
        modifier,
        Carry(
            carry = { by ->
                shift = by
                area.anchorSlot = AnchorSlot(nearest(by), size, current.side)
            },
            letGo = {
                place(nearest(shift))
                shift = Offset.Zero
                area.anchorSlot = null
            },
        ),
    )
}

/** While the view cube is carried, where it would stand if let go now. */
@Composable
fun AnchorSlotShown() {
    val slot = LocalViewRoom.current.anchorSlot ?: return
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().padding(PANEL_EDGE)) {
        Box(
            Modifier.align(slot.anchor.alignment).size(slot.size)
                .background(colors.primary.copy(alpha = DOCK_FILL), MaterialTheme.shapes.medium)
                .border(1.dp, colors.primary.copy(alpha = DOCK_EDGE), MaterialTheme.shapes.medium),
        )
    }
}

/**
 * The view cube of [session] where [places] keeps it. A drag carries it with the pointer, and let go it stands at the
 * place nearest where it was let go, which shows while it is carried; a click turns the view as ever.
 */
@Composable
fun PlacedViewCube(session: Session, places: ViewPlaces) {
    val carrying = rememberAnchorCarrying(places.cube) { places.cube = it }
    ViewCube(
        { session.view.worldCamera },
        { session.view.turnToWorlds(it) },
        { session.view.spinning += it },
        carrying.modifier,
        carrying.carry,
    )
}

// Something stands at the left or right edge in the outer thirds of the viewport, in the middle in the middle third.
private const val THIRDS = 3f
