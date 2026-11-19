package dittocad.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import dittocad.viewport.Gizmo
import dittocad.viewport.GizmoPart
import kotlin.math.abs

/**
 * The move handle among [handles] as the model view draws it, a thing in the model ([Gizmo]): its arrows, the squares
 * between each two and the cube where they stand, the same size on the screen as [seen] shows them at any zoom, in the
 * axes' colours, the part named [lit] lit; null where it is not among them or not in front of the eye. Its picks, as
 * the pointer finds them, are [drawnHandles]'.
 */
internal fun Density.gizmoOf(handles: List<Handle>, seen: Seen, lit: String?, centre: Color): Gizmo? {
    val arrows = handles.filter { it.gizmoAxis != null && !it.ring }
    val first = arrows.firstOrNull() ?: return null
    val length = GIZMO_LENGTH.toPx()
    val scale = gizmoReach(first, seen.camera, seen.width, seen.height, length) ?: return null
    fun units(pixels: Float) = (pixels / length).toDouble()
    fun colourOf(base: Color, key: String) = (if (key == lit) HANDLE_LIT else base).toRgb()
    val byAxis = arrows.associateBy { checkNotNull(it.gizmoAxis) }
    val parts = arrows.map { arrow ->
        val axis = checkNotNull(arrow.gizmoAxis)
        val facing = abs(arrow.direction.normalized() dot seen.camera.facing).toFloat()
        GizmoPart.Arrow(
            arrow.direction,
            GIZMO_SHAFT_FROM.toDouble(),
            1.0,
            units(GIZMO_SHAFT.toPx()),
            1.0 - GIZMO_HEAD_FROM,
            units(GIZMO_HEAD_HALF_WIDTH.toPx() * 2),
            colourOf(GIZMO_COLOURS.getOrElse(axis) { centre }, arrow.name),
            if (facing > END_ON_FACING) END_ON_ALPHA else 1f,
        )
    } + (0 until AXES_COUNT).mapNotNull { normal ->
        val (a, b) = (normal + 1) % AXES_COUNT to (normal + 2) % AXES_COUNT
        val (u, v) = (byAxis[minOf(a, b)] ?: return@mapNotNull null) to (byAxis[maxOf(a, b)] ?: return@mapNotNull null)
        val facing = abs((u.direction cross v.direction).normalized() dot seen.camera.facing)
        val shown = ((facing - PLANE_EDGE_ON) / (PLANE_FADED_IN - PLANE_EDGE_ON)).coerceIn(0.0, 1.0).toFloat()
        if (shown <= 0f) return@mapNotNull null
        val key = HandleName.MOVE_IN[normal]
        val corners = listOf(SQUARE_FROM to SQUARE_FROM, SQUARE_TO to SQUARE_FROM, SQUARE_TO to SQUARE_TO, SQUARE_FROM to SQUARE_TO)
            .map { (s, t) -> u.direction.normalized() * s + v.direction.normalized() * t }
        val fill = if (key == lit) SQUARE_LIT_FILL else SQUARE_FILL
        GizmoPart.Square(corners, units(SQUARE_EDGE.toPx()), colourOf(GIZMO_COLOURS[normal], key), fill * shown)
    } + listOfNotNull(
        arrows.takeIf { byAxis.size == AXES_COUNT }?.let {
            GizmoPart.Cube(it.map(Handle::direction), units(CENTRE_HALF.toPx()), colourOf(centre, HandleName.ORIGIN_POINT), 1f)
        },
    )
    return Gizmo(first.at, scale, parts)
}
