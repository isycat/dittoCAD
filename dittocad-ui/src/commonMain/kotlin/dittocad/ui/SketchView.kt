package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.math.Vec2
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.SolvedSketch
import dittocad.numbers.Notation
import dittocad.viewport.Annotation
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The sketch being edited, drawn over the faded part on its plane: its axes, its curves and points, in the accent while
 * they can still move and plain once fully defined, what is picked, what the tool would draw next, and the point being
 * dragged.
 */
@Composable
fun SketchOverlay(session: Session, camera: Camera, width: Int, height: Int) {
    val mode = session.view.sketch
    val feature = mode.feature ?: return
    val sketch = sketchOf(session, feature) ?: return
    val solved = session.evaluation.sketches[feature] ?: return
    val colors = MaterialTheme.colorScheme
    val palette =
        SketchColours(defined = colors.onSurface, free = colors.primary, picked = Picked, conflict = colors.error, axis = colors.outline)
    Canvas(Modifier.fillMaxSize()) {
        val screen = { point: Vec2 ->
            camera.project(lifted(solved.frame, point), width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
        }
        val reach = AXIS_REACH
        drawLineOrNothing(screen(Vec2(-reach, 0.0)), screen(Vec2(reach, 0.0)), palette.axis, AXIS.toPx(), dashed = true)
        drawLineOrNothing(screen(Vec2(0.0, -reach)), screen(Vec2(0.0, reach)), palette.axis, AXIS.toPx(), dashed = true)
        val conflicting = conflictingItems(sketch, solved)
        sketch.curves.forEach { curve ->
            val item = SketchItem.Curve(curve.id)
            val colour = when {
                item in mode.picked -> palette.picked
                item in conflicting -> palette.conflict
                curveIsFree(curve, solved) -> palette.free
                else -> palette.defined
            }
            val stroke = if (item == mode.hovered || item in mode.picked) BOLD else STROKE
            polyline(curvePoints(curve, solved).mapNotNull(screen), colour, stroke.toPx())
        }
        (listOf(SketchPointId.ORIGIN) + sketch.points.map { it.id }).forEach { id ->
            val at = solved.geometry.points[id]?.let(screen) ?: return@forEach
            val item = SketchItem.Point(id)
            val colour = when {
                item in mode.picked -> palette.picked
                id in solved.freedom.points -> palette.free
                else -> palette.defined
            }
            drawCircle(colour, (if (item == mode.hovered) DOT_HOVERED else DOT).toPx(), at)
        }
        mode.dragged?.let { (_, to) ->
            screen(to)?.let { drawCircle(palette.picked, DOT_HOVERED.toPx(), it, style = Stroke(STROKE.toPx())) }
        }
        preview(mode, screen, palette.free)
    }
}

/** Where the drawing tool's next curve would go, from the points clicked so far to the pointer. */
private fun DrawScope.preview(mode: SketchMode, screen: (Vec2) -> Offset?, colour: Color) {
    val pointer = mode.pointer ?: return
    val placed = mode.placed.map { it.at }
    val width = STROKE.toPx()
    when (mode.tool) {
        SketchTool.SELECT -> Unit
        SketchTool.LINE -> placed.lastOrNull()?.let { drawLineOrNothing(screen(it), screen(pointer), colour, width, dashed = true) }
        SketchTool.RECTANGLE -> placed.firstOrNull()?.let { corner ->
            polyline(
                listOf(corner, Vec2(pointer.x, corner.y), pointer, Vec2(corner.x, pointer.y), corner).mapNotNull(screen),
                colour,
                width,
                dashed = true,
            )
        }
        SketchTool.CIRCLE -> placed.firstOrNull()?.let { centre ->
            val radius = centre.distanceTo(pointer)
            polyline((0..CIRCLE_STEPS).map { centre + around(it) * radius }.mapNotNull(screen), colour, width, dashed = true)
        }
        SketchTool.ARC -> when (placed.size) {
            1 -> drawLineOrNothing(screen(placed[0]), screen(pointer), colour, width, dashed = true)
            2 -> {
                val (centre, start) = placed
                val radius = centre.distanceTo(start)
                polyline(
                    (0..CIRCLE_STEPS).map {
                        centre + around(it) * radius
                    }.mapNotNull(screen),
                    colour.copy(alpha = GHOST),
                    width,
                    dashed = true,
                )
                drawLineOrNothing(screen(centre), screen(pointer), colour, width, dashed = true)
            }
            else -> Unit
        }
    }
}

private fun around(step: Int): Vec2 = (2 * PI * step / CIRCLE_STEPS).let { Vec2(cos(it), sin(it)) }

private class SketchColours(val defined: Color, val free: Color, val picked: Color, val conflict: Color, val axis: Color)

private fun DrawScope.drawLineOrNothing(from: Offset?, to: Offset?, colour: Color, width: Float, dashed: Boolean = false) {
    if (from == null || to == null) return
    drawLine(colour, from, to, width, pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(DASH.toPx(), DASH.toPx())) else null)
}

private fun DrawScope.polyline(points: List<Offset>, colour: Color, width: Float, dashed: Boolean = false) {
    if (points.size < 2) return
    val path = Path().apply {
        moveTo(points.first().x, points.first().y)
        points.drop(1).forEach { lineTo(it.x, it.y) }
    }
    drawPath(
        path,
        colour,
        style = Stroke(width, pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(DASH.toPx(), DASH.toPx())) else null),
    )
}

/** Whether [curve] can still move: any point it is drawn through, or its radius, is free. */
private fun curveIsFree(curve: SketchCurve, solved: SolvedSketch): Boolean =
    pointsOf(curve).any { it in solved.freedom.points } || curve.id in solved.freedom.curves

/** The points and curves the constraints that cannot all hold refer to. */
private fun conflictingItems(sketch: SketchDefinition, solved: SolvedSketch): Set<SketchItem> =
    solved.conflicting.mapNotNull { sketch.constraints.getOrNull(it) }.flatMap(::itemsOf).toSet()

/** What [constraint] refers to. */
fun itemsOf(constraint: SketchConstraint): List<SketchItem> = when (constraint) {
    is SketchConstraint.Coincident -> listOf(SketchItem.Point(constraint.a), SketchItem.Point(constraint.b))
    is SketchConstraint.Horizontal -> listOf(SketchItem.Curve(constraint.line))
    is SketchConstraint.Vertical -> listOf(SketchItem.Curve(constraint.line))
    is SketchConstraint.Parallel -> listOf(SketchItem.Curve(constraint.a), SketchItem.Curve(constraint.b))
    is SketchConstraint.Perpendicular -> listOf(SketchItem.Curve(constraint.a), SketchItem.Curve(constraint.b))
    is SketchConstraint.Equal -> listOf(SketchItem.Curve(constraint.a), SketchItem.Curve(constraint.b))
    is SketchConstraint.OnCurve -> listOf(SketchItem.Point(constraint.point), SketchItem.Curve(constraint.curve))
    is SketchConstraint.Tangent -> listOf(SketchItem.Curve(constraint.line), SketchItem.Curve(constraint.curve))
    is SketchConstraint.Fixed -> listOf(SketchItem.Point(constraint.point))
    is SketchConstraint.Distance -> listOf(SketchItem.Point(constraint.a), SketchItem.Point(constraint.b))
    is SketchConstraint.HorizontalDistance -> listOf(SketchItem.Point(constraint.a), SketchItem.Point(constraint.b))
    is SketchConstraint.VerticalDistance -> listOf(SketchItem.Point(constraint.a), SketchItem.Point(constraint.b))
    is SketchConstraint.Radius -> listOf(SketchItem.Curve(constraint.curve))
}

/**
 * The sizes [sketch]'s constraints give, each drawn where it measures and edited there: a distance between its points,
 * a horizontal or vertical distance along its axis, a radius from its centre. Each is keyed by its constraint's number.
 */
fun sketchSizes(sketch: SketchDefinition, solved: SolvedSketch, parameters: Map<String, Quantity>): List<Pair<Int, DrivenSize>> =
    sketch.constraints.mapIndexedNotNull { index, constraint ->
        val expression = sizeOf(constraint) ?: return@mapIndexedNotNull null
        annotationOf(constraint, sketch, solved, labelOf(expression, parameters))?.let {
            index to
                DrivenSize("Size ${index + 1}", expression, it)
        }
    }

/** Where a sizing constraint's size is drawn, reading [text]; null for one whose points are not there. */
private fun annotationOf(constraint: SketchConstraint, sketch: SketchDefinition, solved: SolvedSketch, text: String): Annotation? {
    val points = solved.geometry.points
    val frame = solved.frame
    fun lift(point: Vec2) = lifted(frame, point)
    fun between(a: SketchPointId, b: SketchPointId): Pair<Vec2, Vec2>? = points[a]?.let { from -> points[b]?.let { from to it } }
    return when (constraint) {
        is SketchConstraint.Distance -> between(constraint.a, constraint.b)?.let { (a, b) ->
            Annotation.Span(lift(a), lift(b), aside(frame, a, b, middleOf(solved)), text)
        }
        is SketchConstraint.HorizontalDistance -> between(constraint.a, constraint.b)?.let { (a, b) ->
            Annotation.Span(lift(a), lift(Vec2(b.x, a.y)), -frame.y, text)
        }
        is SketchConstraint.VerticalDistance -> between(constraint.a, constraint.b)?.let { (a, b) ->
            Annotation.Span(lift(a), lift(Vec2(a.x, b.y)), -frame.x, text)
        }
        is SketchConstraint.Radius -> sketch.curves.firstOrNull { it.id == constraint.curve }?.let { radiusOf(it, solved, text) }
        else -> null
    }
}

/** The side a distance from [a] to [b] is set off to, in model space: square to it, away from [middle]. */
internal fun aside(frame: dittocad.kernel.math.Frame, a: Vec2, b: Vec2, middle: Vec2): dittocad.kernel.math.Vec3 {
    val left = (b - a).let { Vec2(-it.y, it.x) }
    val length = sqrt(left.x * left.x + left.y * left.y)
    if (length == 0.0) return frame.y
    val outward = if ((left dot (a - middle)) >= 0) left else left * -1.0
    return lifted(frame, a + outward * (1 / length)) - lifted(frame, a)
}

/** The middle of a sketch's points: sizes are set off away from it, outside the shape they measure. */
internal fun middleOf(solved: SolvedSketch): Vec2 {
    val points = solved.geometry.points.values
    return points.fold(Vec2(0.0, 0.0)) { sum, point -> sum + point } * (1.0 / points.size)
}

/** A circle's or an arc's radius, from its centre along the plane's x axis. */
internal fun radiusOf(curve: SketchCurve, solved: SolvedSketch, text: String): Annotation? {
    val centre = when (curve) {
        is SketchCurve.Circle -> solved.geometry.points[curve.centre]
        is SketchCurve.Arc -> solved.geometry.points[curve.centre]
        is SketchCurve.Line -> null
    }
    val radius = solved.geometry.radii[curve.id]
    return if (centre == null ||
        radius == null
    ) {
        null
    } else {
        Annotation.Radius(lifted(solved.frame, centre), lifted(solved.frame, centre + Vec2(radius, 0.0)), text)
    }
}

/** The expression a sizing constraint holds, or null for a constraint with no size. */
fun sizeOf(constraint: SketchConstraint): String? = when (constraint) {
    is SketchConstraint.Distance -> constraint.value
    is SketchConstraint.HorizontalDistance -> constraint.value
    is SketchConstraint.VerticalDistance -> constraint.value
    is SketchConstraint.Radius -> constraint.value
    else -> null
}

/** [constraint] holding [expression] as its size. */
fun resized(constraint: SketchConstraint, expression: String): SketchConstraint = when (constraint) {
    is SketchConstraint.Distance -> constraint.copy(value = expression)
    is SketchConstraint.HorizontalDistance -> constraint.copy(value = expression)
    is SketchConstraint.VerticalDistance -> constraint.copy(value = expression)
    is SketchConstraint.Radius -> constraint.copy(value = expression)
    else -> constraint
}

/** How a size reads: its value, after the expression that gives it where that says more. */
private fun labelOf(expression: String, parameters: Map<String, Quantity>): String {
    val value =
        dittocad.model.evaluation.evaluateExpression(expression, parameters).valueOrNull()?.takeIf {
            it.dimension == Dimension.LENGTH
        }?.written(Notation.DEFAULT)
            ?: return expression
    return if (value == expression.trim()) value else "${expression.trim()} = $value"
}

/** How the viewport's pointer draws and picks in the sketch [feature] of [session], seen through [camera]. */
class SketchPointer(
    private val session: Session,
    private val feature: FeatureId,
    private val camera: Camera,
    private val size: Pair<Int, Int>,
    private val reach: Float,
) {
    private val mode = session.view.sketch
    private val solved: SolvedSketch? get() = session.evaluation.sketches[feature]
    private val sketch: SketchDefinition? get() = sketchOf(session, feature)

    private fun onPlane(at: Offset): Vec2? = solved?.let {
        onPlane(camera, it.frame, Vec2(at.x.toDouble(), at.y.toDouble()), size.first, size.second)
    }

    private fun screen(point: Vec2): Offset? = solved?.let { solved ->
        camera.project(lifted(solved.frame, point), size.first, size.second)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
    }

    /** The point nearest [at] within reach, the sketch's origin among them. */
    private fun pointAt(at: Offset): SketchPointId? {
        val solved = solved ?: return null
        return solved.geometry.points.entries.mapNotNull { (id, point) -> screen(point)?.let { id to (it - at).getDistance() } }
            .filter { it.second <= reach }
            .minByOrNull { it.second }?.first
    }

    /** The point or curve under [at]: a point first, as it is the smaller target. */
    fun itemAt(at: Offset): SketchItem? {
        pointAt(at)?.let { return SketchItem.Point(it) }
        val solved = solved ?: return null
        return sketch?.curves?.map { curve ->
            curve to curvePoints(curve, solved).mapNotNull(::screen).zipWithNext().minOfOrNull { (a, b) -> distanceToSegment(at, a, b) }
        }?.filter { (_, distance) ->
            distance != null && distance <= reach
        }?.minByOrNull { it.second ?: Float.MAX_VALUE }?.first?.let { SketchItem.Curve(it.id) }
    }

    /** Where a click at [at] places the tool: on the point within reach, or at that place on the plane. */
    private fun placedAt(at: Offset): Placed? {
        val solved = solved ?: return null
        val point = pointAt(at)
        return if (point != null) solved.geometry.points[point]?.let { Placed.OnPoint(point, it) } else onPlane(at)?.let { Placed.Free(it) }
    }

    fun hover(at: Offset) {
        mode.pointer = (pointAt(at)?.let { solved?.geometry?.points?.get(it) }) ?: onPlane(at)
        mode.hovered = itemAt(at)
    }

    /** A click at [at]: it picks with the selection tool, and places the next point of the curve any other tool draws. */
    fun click(at: Offset, adding: Boolean) {
        if (mode.tool == SketchTool.SELECT) return mode.pick(itemAt(at), adding)
        val placed = placedAt(at) ?: return
        val before = mode.placed
        when (mode.tool) {
            SketchTool.SELECT -> Unit
            SketchTool.LINE -> line(before.lastOrNull(), placed)
            SketchTool.RECTANGLE -> if (before.isEmpty()) {
                mode.placed = listOf(placed)
            } else {
                draw {
                    it.withRectangle(before.first(), placed)
                }
            }
            SketchTool.CIRCLE -> if (before.isEmpty()) mode.placed = listOf(placed) else draw { it.withCircle(before.first(), placed.at) }
            SketchTool.ARC -> if (before.size < 2) mode.placed = before + placed else draw { it.withArc(before[0], before[1], placed) }
        }
    }

    /** The next line of a chain: from the last point placed to [placed], the chain going on unless it closed onto a point. */
    private fun line(from: Placed?, placed: Placed) {
        if (from == null) {
            mode.placed = listOf(placed)
            return
        }
        if (from.at == placed.at) return
        var end: SketchPointId? = null
        session.editSketch(feature) { sketch -> sketch.withLine(from, placed).let { (next, id) -> next.also { end = id } } }
        mode.placed = if (placed is Placed.OnPoint) emptyList() else listOfNotNull(end?.let { Placed.OnPoint(it, placed.at) })
    }

    private fun draw(change: (SketchDefinition) -> SketchDefinition) {
        session.editSketch(feature, change)
        mode.placed = emptyList()
    }

    /** A press at [at] that starts a drag: the sketch takes it when it lands on a point that can still move. */
    fun grab(at: Offset): Boolean {
        val point = pointAt(at)?.takeIf { mode.tool == SketchTool.SELECT && it in solved?.freedom?.points.orEmpty() } ?: return false
        mode.dragged = point to (solved?.geometry?.points?.get(point) ?: return false)
        return true
    }

    fun dragTo(at: Offset) {
        val (point, _) = mode.dragged ?: return
        onPlane(at)?.let { mode.dragged = point to it }
    }

    /** Lets the dragged point go where it was dragged, and the sketch solves from there. */
    fun drop() {
        val (point, to) = mode.dragged ?: return
        mode.dragged = null
        session.editSketch(feature) { sketch ->
            sketch.copy(
                points = sketch.points.map {
                    if (it.id ==
                        point
                    ) {
                        it.copy(x = to.x, y = to.y)
                    } else {
                        it
                    }
                },
            )
        }
    }
}

private fun distanceToSegment(point: Offset, a: Offset, b: Offset): Float {
    val along = b - a
    val length = along.getDistanceSquared()
    if (length == 0f) return (point - a).getDistance()
    val t = (((point - a).x * along.x + (point - a).y * along.y) / length).coerceIn(0f, 1f)
    return (point - (a + along * t)).getDistance()
}

/** Where what is picked in the open sketch is, in model space: points where they are, curves along their run. */
fun pickedPlaces(session: Session): List<dittocad.kernel.math.Vec3> {
    val mode = session.view.sketch
    val sketch = sketchOf(session, mode.feature)
    val solved = mode.feature?.let { session.evaluation.sketches[it] }
    if (sketch == null || solved == null) return emptyList()
    return mode.picked.flatMap { item ->
        when (item) {
            is SketchItem.Point -> listOfNotNull(solved.geometry.points[item.id])
            is SketchItem.Curve -> sketch.curves.firstOrNull { it.id == item.id }?.let { curvePoints(it, solved) }.orEmpty()
        }
    }.map { lifted(solved.frame, it) }
}

/** The colour of what is picked in a sketch, apart from the accent its free curves are drawn in. */
val Picked = Color(0xFFFFB86B)

private val STROKE = 1.5.dp
private val BOLD = 2.5.dp
private val AXIS = 1.dp
private val DOT = 3.dp
private val DOT_HOVERED = 5.dp
private val DASH = 5.dp
private const val GHOST = 0.35f
private const val CIRCLE_STEPS = 72

// How far the sketch's axes run either way from its origin, in millimetres.
private const val AXIS_REACH = 10_000.0
