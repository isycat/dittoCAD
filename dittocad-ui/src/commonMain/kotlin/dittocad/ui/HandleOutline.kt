package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Density

/** Whether [handle] is drawn with a black outline: a face's arrow is; the move handle's arrows, squares and rings are not. */
internal fun outlined(handle: DrawnHandle): Boolean = (handle.grab as? Grab.Along)?.let { it.handle.gizmoAxis == null } == true

/**
 * The outline drawn under the face's arrow [handle], in [colour]: its shaft and foot [grow] wider and its head filled and
 * stroked, so it shows as a rim round the arrow drawn over it.
 */
internal fun DrawScope.outline(handle: DrawnHandle, colour: Color, lit: Boolean, grow: Float) {
    val head = handle.outlines.last()
    handle.shaft?.let { (from, _) ->
        drawLine(colour, from, (head[1] + head[2]) / 2f, SHAFT.toPx() * (if (lit) LIT_WIDER else 1f) + grow)
    }
    pathOf(head).let {
        drawPath(it, colour)
        drawPath(it, colour, style = Stroke(grow, join = StrokeJoin.Round))
    }
    val foot = handle.outlines.dropLast(1).firstOrNull()?.let(::pathOf)
    if (foot == null) {
        drawCircle(colour, FOOT.toPx() + grow / 2, handle.origin)
    } else {
        drawPath(foot, colour, style = Stroke(SHAFT.toPx() / 2 + grow))
    }
}

/**
 * The head of the picked face's arrow, as it is drawn in a view [width] by [height]: its tip, then the two corners of its
 * base, in pixels; null where no face's arrow is drawn.
 */
fun Session.pickedFaceArrowHead(width: Int, height: Int, density: Density): List<Offset>? {
    val handles = handlesShown(this)?.second ?: return null
    return with(density) { drawnHandles(handles, Seen(view.camera, width, height)) }.firstOrNull(::outlined)?.outlines?.last()
}

internal fun pathOf(points: List<Offset>) = Path().apply {
    moveTo(points[0].x, points[0].y)
    points.drop(1).forEach { lineTo(it.x, it.y) }
    close()
}
