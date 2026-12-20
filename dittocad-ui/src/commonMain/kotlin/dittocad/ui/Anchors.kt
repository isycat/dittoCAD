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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.isycat.editormodule.extension.PanelSide

/** Where something small stands over the viewport, the view cube or the action bar: a corner, or the middle of its top or bottom edge. */
enum class Anchor(val top: Boolean, val side: PanelSide?, val alignment: Alignment) {
    TOP_LEFT(true, PanelSide.LEFT, Alignment.TopStart),
    TOP_CENTRE(true, null, Alignment.TopCenter),
    TOP_RIGHT(true, PanelSide.RIGHT, Alignment.TopEnd),
    BOTTOM_LEFT(false, PanelSide.LEFT, Alignment.BottomStart),
    BOTTOM_CENTRE(false, null, Alignment.BottomCenter),
    BOTTOM_RIGHT(false, PanelSide.RIGHT, Alignment.BottomEnd),
    ;

    /** Whether it stands at [side]'s edge, at its top where [top] is true, else at its bottom. */
    fun at(side: PanelSide?, top: Boolean): Boolean = this.side == side && this.top == top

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
                along < travel / THIRDS -> PanelSide.LEFT
                along > travel * (THIRDS - 1) / THIRDS -> PanelSide.RIGHT
                else -> null
            }
            return entries.first { it.side == side && it.top == y < height / 2 }
        }
    }
}

/**
 * While the view cube or the action bar is carried from the edge [from], where it would stand if let go now, and how big
 * it is; [inset] from the edge where it would stand inside the other one there.
 */
class AnchorSlot(val anchor: Anchor, val size: DpSize, val from: PanelSide?, val inset: Dp = 0.dp)

/** What is docked at an anchor, the view cube or the action bar, by the key it stands over the viewport by. */
enum class Docked { CUBE, BAR }

/** What carrying the view cube or the action bar does: [carry] it this far from where the drag began, and [letGo] of it. */
class Carry(val carry: (Offset) -> Unit, val letGo: () -> Unit)

/** Something carried to an anchor: [modifier] draws it where it has been carried so far, and [carry] carries it. */
class AnchorCarrying(val modifier: Modifier, val carry: Carry)

/**
 * Carrying [docked], which stands at [current]: a drag takes it with the pointer, showing where it would stand, and let
 * go it is put at the anchor nearest its middle by [place]. Where [other] stands at that anchor too, the two stack, and
 * [place] is told whether the carried one goes at the edge: it does where its middle is let go nearer the edge than the
 * other's (regression case 201); else null.
 */
@Composable
fun rememberAnchorCarrying(docked: Docked, current: Anchor, other: Anchor, place: (Anchor, atEdge: Boolean?) -> Unit): AnchorCarrying {
    val area = LocalPanelArea.current
    val density = LocalDensity.current
    var bounds by remember { mutableStateOf(Rect.Zero) }
    var shift by remember { mutableStateOf(Offset.Zero) }
    fun nearest(shifted: Offset): Anchor = (bounds.center + shifted - area.origin).let {
        Anchor.nearest(it.x, it.y, area.size.width.toFloat(), area.size.height.toFloat(), bounds.width)
    }

    // Whether, let go at [anchor], it goes at the edge of the other one standing there; null where that stands elsewhere.
    fun atEdge(anchor: Anchor, shifted: Offset): Boolean? {
        val there = area.over[docked.other]?.takeIf { other == anchor } ?: return null
        val middle = (bounds.center + shifted).y
        return if (anchor.top) middle < there.center.y else middle > there.center.y
    }

    val size = with(density) { DpSize(bounds.width.toDp(), bounds.height.toDp()) }
    val standing = standingOver(area, docked) { shift == Offset.Zero }
    val modifier = Modifier.onGloballyPositioned { if (shift == Offset.Zero) bounds = it.boundsInWindow() }.then(standing).graphicsLayer {
        translationX = shift.x
        translationY = shift.y
    }
    return AnchorCarrying(
        modifier,
        Carry(
            carry = { by ->
                shift = by
                val anchor = nearest(by)
                val inside = area.over[docked.other]?.takeIf { atEdge(anchor, by) == false }
                val inset = inside?.let { there -> with(density) { there.height.toDp() } + PANEL_GAP } ?: 0.dp
                area.anchorSlot = AnchorSlot(anchor, size, current.side, inset)
            },
            letGo = {
                val anchor = nearest(shift)
                place(anchor, atEdge(anchor, shift))
                shift = Offset.Zero
                area.anchorSlot = null
            },
        ),
    )
}

/** While the view cube or the action bar is carried, where it would stand if let go now. */
@Composable
fun AnchorSlotShown() {
    val slot = LocalPanelArea.current.anchorSlot ?: return
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().padding(PANEL_GAP)) {
        Box(
            Modifier.align(slot.anchor.alignment).padding(top = if (slot.anchor.top) slot.inset else 0.dp)
                .padding(bottom = if (slot.anchor.top) 0.dp else slot.inset).size(slot.size)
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
    val carrying = rememberAnchorCarrying(Docked.CUBE, places.cube, places.bar) { anchor, atEdge ->
        places.cube = anchor
        atEdge?.let { places.cubeAtEdge = it }
    }
    ViewCube(
        { session.view.worldCamera },
        { session.view.turnToWorlds(it) },
        { session.view.spinning += it },
        carrying.modifier,
        carrying.carry,
    )
}

/** The other one docked: the action bar for the view cube, the view cube for the bar. */
private val Docked.other: Docked get() = if (this == Docked.CUBE) Docked.BAR else Docked.CUBE

// Something stands at the left or right edge in the outer thirds of the viewport, in the middle in the middle third.
private const val THIRDS = 3f
