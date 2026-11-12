package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import dittocad.drawing.DrawnDimension
import dittocad.drawing.DrawnDrawing
import dittocad.drawing.DrawnView
import dittocad.drawing.PickedCorner
import dittocad.drawing.SheetLayout
import dittocad.kernel.math.Vec2
import dittocad.model.document.DimensionKind
import dittocad.model.document.DrawingId
import dittocad.model.document.EdgeAnchor
import dittocad.model.document.EdgePoint
import dittocad.model.document.ViewDirection
import dittocad.model.document.ViewId
import dittocad.model.document.ViewKind
import kotlin.math.abs

/**
 * What the user is doing in drawing [drawing]'s tab: the view picked, whether clicks put dimensions on views or pick
 * and carry them, and the first point of a distance clicked. A drag on a view carries it, and the views made from it,
 * as one edit.
 */
class DrawingEditor(val session: Session, val drawing: DrawingId) : SheetHand {
    /** The drawing as last made, as the tab shows it. */
    var drawn: DrawnDrawing? = null

    /** The colour picks are drawn in. */
    var accent: Color = Color.Unspecified

    val framing = SheetFraming()

    var selected: ViewId? by mutableStateOf(null)
        private set

    /** Whether clicks put dimensions on the views, rather than pick them. */
    var measuring: Boolean by mutableStateOf(false)
        private set

    /** Whether the next click on the picked view centres a detail of it there. */
    var placingDetail: Boolean by mutableStateOf(false)

    /** The first point of a distance clicked, on its view, till the second is. */
    var pending: Pair<ViewId, PickedCorner>? by mutableStateOf(null)
        private set

    // Pixels to a millimetre of paper, as the sheet was last drawn.
    private var scale = 1f
    private var carrying: Carried? = null

    fun select(view: ViewId?) {
        selected = view
        placingDetail = false
    }

    fun measure(on: Boolean) {
        measuring = on
        pending = null
        placingDetail = false
    }

    fun addBase(direction: ViewDirection) {
        session.addBaseView(drawing, direction)?.let(::select)
    }

    /** Adds [kind], made from [from], beside it. */
    fun addFrom(from: ViewId, kind: ViewKind) {
        val view = viewOf(from) ?: return
        session.addViewFrom(drawing, view, kind)?.let(::select)
    }

    fun removeSelected() {
        selected?.let { session.removeView(drawing, it) }
        select(null)
    }

    override fun click(at: Vec2) {
        val picked = selected?.let(::viewOf)
        when {
            placingDetail && picked != null -> {
                val document = session.document.drawings.firstOrNull { it.id == drawing } ?: return
                addFrom(picked.view.id, detailOf(document, picked.view.id, (at - picked.at) * (1 / picked.scale)))
            }
            measuring -> dimensionAt(at)
            else -> select(viewAt(at)?.view?.id)
        }
    }

    override fun grab(at: Vec2): Boolean {
        if (placingDetail) return false
        // A dimension's value stands over its view: it is grabbed first, in either mode.
        val value = drawn?.dimensions.orEmpty().minByOrNull { SheetLayout.valueAt(it).distanceTo(at) }
            ?.takeIf { SheetLayout.valueAt(it).distanceTo(at) <= VALUE_REACH / scale }
        val view = if (value == null && !measuring) viewAt(at) else null
        if (value == null && view == null) return false
        view?.let { select(it.view.id) }
        carrying = value?.let { Carried.Value(it, SheetLayout.valueAt(it)) } ?: view?.let { Carried.View(it.view.id) }
        session.beginGesture()
        return true
    }

    override fun carry(by: Vec2) {
        when (val carried = carrying) {
            is Carried.View -> session.moveView(drawing, carried.id, by)
            is Carried.Value -> {
                carried.at += by
                val moved = SheetLayout.dragged(carried.drawn, carried.at)
                session.changeDrawing(drawing) { it.updatingDimension(moved.id) { moved } }
            }
            null -> Unit
        }
    }

    override fun release() {
        carrying = null
        session.endGesture()
    }

    /** What a drag carries: a view, with those made from it, or a dimension's value, its pointer [at] on the sheet. */
    private sealed interface Carried {
        class View(val id: ViewId) : Carried

        class Value(val drawn: DrawnDimension, var at: Vec2) : Carried
    }

    override fun DrawScope.over(map: SheetToScreen) {
        scale = map.scale
        val views = drawn?.views.orEmpty()
        views.firstOrNull { it.view.id == selected }?.let { view ->
            val (low, high) = view.extent
            val box = map.box(low - MARGIN, high + MARGIN)
            drawRoundRect(accent, box.topLeft, box.size, CornerRadius(CORNER, CORNER), style = Stroke(OUTLINE))
        }
        if (!measuring) return
        views.forEach { view ->
            view.shown.picks.corners.forEach { corner ->
                val chosen = pending?.let { it.first == view.view.id && it.second == corner } == true
                drawCircle(accent, if (chosen) DOT * 2 else DOT, map.screen(view.onSheet(corner.at)))
            }
        }
    }

    private fun viewOf(id: ViewId): DrawnView? = drawn?.views?.firstOrNull { it.view.id == id }

    /** The smallest view whose box, a little enlarged, holds [at]. */
    private fun viewAt(at: Vec2): DrawnView? = drawn?.views.orEmpty().filter { view ->
        val (low, high) = view.extent
        at.x in low.x - MARGIN.x..high.x + MARGIN.x && at.y in low.y - MARGIN.y..high.y + MARGIN.y
    }.minByOrNull { view -> view.extent.let { (low, high) -> (high.x - low.x) * (high.y - low.y) } }

    /** Puts a dimension on what is at [at]: a point the first or second of a distance, else an edge's length or size. */
    private fun dimensionAt(at: Vec2) {
        val view = viewAt(at) ?: return run { pending = null }
        val reach = REACH / scale
        val picks = view.shown.picks
        val corner = picks.corners.minByOrNull {
            view.onSheet(it.at).distanceTo(at)
        }?.takeIf { view.onSheet(it.at).distanceTo(at) <= reach }
        val round = picks.rounds.firstOrNull { abs(view.onSheet(it.centre).distanceTo(at) - it.radius * view.scale) <= reach }
        val straight = picks.straights.firstOrNull { distanceToSegment(at, view.onSheet(it.from), view.onSheet(it.to)) <= reach }
        val first = pending?.takeIf { it.first == view.view.id }
        val id = view.view.id
        when {
            corner != null && first != null -> {
                session.addDimension(drawing, id, DimensionKind.Distance(first.second.anchor, corner.anchor))
                pending = null
            }
            corner != null -> pending = id to corner
            round != null -> session.addDimension(
                drawing,
                id,
                if (round.whole) DimensionKind.Diameter(round.edge) else DimensionKind.Radius(round.edge),
            )
            straight != null -> session.addDimension(
                drawing,
                id,
                DimensionKind.Distance(EdgeAnchor(straight.edge, EdgePoint.FIRST), EdgeAnchor(straight.edge, EdgePoint.LAST)),
            )
            else -> pending = null
        }
    }

    private companion object {
        // How far round a view's lines a click still picks it, in millimetres of paper.
        val MARGIN = Vec2(3.0, 3.0)

        // How near, in pixels, a click picks a point or edge; and how picks and the picked view's box are drawn.
        const val REACH = 8f
        const val VALUE_REACH = 14f
        const val DOT = 2.5f
        const val OUTLINE = 1.5f
        const val CORNER = 4f
    }
}

/** How far [point] is from the segment from [from] to [to]. */
internal fun distanceToSegment(point: Vec2, from: Vec2, to: Vec2): Double {
    val along = to - from
    val length = along dot along
    val t = if (length == 0.0) 0.0 else (((point - from) dot along) / length).coerceIn(0.0, 1.0)
    return point.distanceTo(from + along * t)
}
