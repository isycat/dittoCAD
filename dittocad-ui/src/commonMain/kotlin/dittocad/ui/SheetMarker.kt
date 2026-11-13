package dittocad.ui

import dittocad.drawing.DrawnDrawing
import dittocad.drawing.DrawnView
import dittocad.kernel.math.Vec2
import dittocad.model.document.CuttingLine
import dittocad.model.document.DrawingView
import dittocad.model.document.SheetPoint
import dittocad.model.document.ViewId
import dittocad.model.document.ViewKind
import kotlin.math.abs

/**
 * What a section or a detail is marked by on the view it is made from, which a drag moves: a cutting line, moved across
 * the view, or a detail's circle, moved about it. Where the drag has carried it [by] millimetres of paper, [moved] is the
 * view it marks as it then is.
 */
internal sealed interface SheetMarker {
    val view: ViewId

    fun moved(view: DrawingView, by: Vec2): DrawingView

    /** Section [view]'s cutting line, [start] millimetres of the part across [parent]'s middle, where it was grabbed. */
    class Cut(override val view: ViewId, private val parent: DrawnView, private val line: CuttingLine, private val start: Double) :
        SheetMarker {
        override fun moved(view: DrawingView, by: Vec2): DrawingView {
            val kind = view.kind as? ViewKind.Section ?: return view
            val across = if (line == CuttingLine.UPRIGHT) by.x else by.y
            return view.copy(kind = kind.copy(offset = Units.written.length(start + across / parent.scale)))
        }
    }

    /** Detail [view]'s circle, about [start] on [parent], in millimetres of the part from its middle, where it was grabbed. */
    class Circle(override val view: ViewId, private val parent: DrawnView, private val start: Vec2) : SheetMarker {
        override fun moved(view: DrawingView, by: Vec2): DrawingView {
            val kind = view.kind as? ViewKind.Detail ?: return view
            val centre = start + by * (1 / parent.scale)
            return view.copy(kind = kind.copy(centre = SheetPoint(centre.x, centre.y)))
        }
    }
}

/**
 * The cutting line or detail circle of [drawn] nearest [at], within [reach] millimetres of paper: a cutting line along
 * its length over the view it crosses, a circle on its rim.
 */
internal fun markerAt(drawn: DrawnDrawing, at: Vec2, reach: Double): SheetMarker? = drawn.views.mapNotNull { made ->
    val parent = made.view.kind.from?.let { from -> drawn.views.firstOrNull { it.view.id == from } } ?: return@mapNotNull null
    when (val kind = made.view.kind) {
        is ViewKind.Section -> made.cut?.let { cut ->
            val (low, high) = parent.extent
            val line = parent.onSheet(cut.point)
            val upright = kind.line == CuttingLine.UPRIGHT
            val off = if (upright) abs(at.x - line.x) else abs(at.y - line.y)
            val along = if (upright) at.y in low.y - reach..high.y + reach else at.x in low.x - reach..high.x + reach
            val across = if (upright) parent.frame.right else parent.frame.up
            (SheetMarker.Cut(made.view.id, parent, kind.line, (cut.point - parent.middle) dot across) to off).takeIf { along }
        }
        is ViewKind.Detail -> made.clip?.let { radius ->
            val centre = Vec2(kind.centre.x, kind.centre.y)
            SheetMarker.Circle(made.view.id, parent, centre) to abs(parent.onSheet(centre).distanceTo(at) - radius * parent.scale)
        }
        else -> null
    }
}.filter { it.second <= reach }.minByOrNull { it.second }?.first
