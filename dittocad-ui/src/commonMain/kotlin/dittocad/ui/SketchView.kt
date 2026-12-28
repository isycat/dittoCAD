// It names the model's edges to a sketch of the part where their solids stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.math.Vec2
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureId
import dittocad.model.document.ShownAt
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.lifted
import dittocad.model.evaluation.loopPoints
import dittocad.numbers.Notation
import dittocad.viewport.Annotation
import dittocad.viewport.Camera
import dittocad.viewport.InPart
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The sketch being edited, drawn over the faded part on its plane: its axes, its curves and points, in the accent while
 * they can still move and plain once fully defined, what is picked, what the tool would draw next, and the point being
 * dragged.
 */
@Composable
fun SketchOverlay(session: Session, camera: () -> Camera, width: Int, height: Int) {
    SideEffect { PanelWork.seen("SketchOverlay") }
    val mode = session.view.sketch
    val feature = mode.feature ?: return
    // Its flat points and curves: those off its plane are drawn in 3D (SpaceSketchOverlay).
    val sketch = sketchOf(session, feature)?.flat() ?: return
    val solved = session.evaluation.sketches[feature] ?: return
    val colors = MaterialTheme.colorScheme
    val palette =
        SketchColours(defined = colors.onSurface, free = colors.primary, picked = Picked, conflict = colors.error, axis = colors.outline)
    val related = relatedSketches(session, feature).mapNotNull { id ->
        sketchOf(session, id)?.let { other -> session.evaluation.sketches[id]?.let { other to it } }
    }
    Canvas(Modifier.fillMaxSize()) {
        val screen = { point: Vec2 ->
            camera().project(lifted(solved.frame, point), width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
        }
        // The sketches it is part of, beside it and in it, faded: there to see, not to edit.
        related.forEach { (other, otherSolved) ->
            val there = { point: Vec2 ->
                camera().project(lifted(otherSolved.frame, point), width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
            }
            other.flat().curves.forEach { curve ->
                polyline(
                    curvePoints(curve, otherSolved).mapNotNull(there),
                    palette.defined.copy(alpha = FADED),
                    STROKE.toPx(),
                    dashed = curve.construction,
                )
            }
        }
        // The box being drawn to pick in: solid taking what it holds, dashed taking what it crosses too.
        mode.box?.let { box ->
            val topLeft = Offset(minOf(box.from.x, box.to.x), minOf(box.from.y, box.to.y))
            val size = androidx.compose.ui.geometry.Size(kotlin.math.abs(box.to.x - box.from.x), kotlin.math.abs(box.to.y - box.from.y))
            drawRect(palette.picked.copy(alpha = BOX_FILL), topLeft, size)
            val dash = if (box.crossing) PathEffect.dashPathEffect(floatArrayOf(DASH.toPx(), DASH.toPx())) else null
            drawRect(palette.picked, topLeft, size, style = Stroke(STROKE.toPx(), pathEffect = dash))
        }
        val reach = AXIS_REACH
        drawLineOrNothing(screen(Vec2(-reach, 0.0)), screen(Vec2(reach, 0.0)), palette.axis, AXIS.toPx(), dashed = true)
        drawLineOrNothing(screen(Vec2(0.0, -reach)), screen(Vec2(0.0, reach)), palette.axis, AXIS.toPx(), dashed = true)
        // Regions picked are filled, the one under the pointer faintly.
        regionsOf(solved).forEach { region ->
            val item = SketchItem.Region(region.name)
            val alpha = when (item) {
                in mode.picked -> REGION_PICKED
                mode.hovered -> REGION_HOVERED
                else -> return@forEach
            }
            val fill = Path()
            (listOf(region.profile.outer) + region.profile.holes).map {
                loopPoints(it).mapNotNull(screen)
            }.filter { it.size > 2 }.forEach { loop ->
                fill.moveTo(loop.first().x, loop.first().y)
                loop.drop(1).forEach { fill.lineTo(it.x, it.y) }
                fill.close()
            }
            fill.fillType = PathFillType.EvenOdd
            drawPath(fill, palette.picked.copy(alpha = alpha))
        }
        val conflicting = conflictingItems(sketch, solved)
        // What a picked or hovered constraint holds is lit with it.
        val held = { items: List<SketchItem> ->
            items.filterIsInstance<SketchItem.Constraint>().flatMap { sketch.constraints.getOrNull(it.index)?.let(::itemsOf).orEmpty() }
        }
        val pickedHeld = held(mode.picked)
        val hoveredHeld = held(listOfNotNull(mode.hovered))
        sketch.curves.forEach { curve ->
            val item = SketchItem.Curve(curve.id)
            val lit = item in mode.picked || item in pickedHeld
            val colour = when {
                lit -> palette.picked
                item in conflicting -> palette.conflict
                curveIsFree(curve, solved) -> palette.free
                else -> palette.defined
            }
            val stroke = if (lit || item == mode.hovered || item in hoveredHeld) BOLD else STROKE
            polyline(curvePoints(curve, solved).mapNotNull(screen), colour, stroke.toPx(), dashed = curve.construction)
        }
        sketch.texts.forEach { text ->
            val item = SketchItem.Text(text.id)
            val colour = when {
                item in mode.picked -> palette.picked
                text.anchor in solved.freedom.points -> palette.free
                else -> palette.defined
            }
            val stroke = if (item == mode.hovered || item in mode.picked) BOLD else STROKE
            // A note is only written on the sketch, so it is drawn dashed, as construction curves are.
            textOutlines(text, solved).forEach { polyline((it + it.first()).mapNotNull(screen), colour, stroke.toPx(), dashed = text.note) }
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
        freeWays(sketch, solved, mode).forEach { (point, ways) ->
            val at = solved.geometry.points[point] ?: return@forEach
            ways.forEach { way -> wayArrow(at, way, screen, palette.free) }
        }
        preview(mode, screen, palette.free)
        tangentArcPreview(mode, sketch, solved)?.let { polyline(it.mapNotNull(screen), palette.free, STROKE.toPx(), dashed = true) }
        // With the trim tool, the piece a click would take is shown in the error colour, bold.
        mode.trimming?.let { piece -> polyline(trimmedPoints(sketch, solved, piece).mapNotNull(screen), palette.conflict, BOLD.toPx()) }
    }
}

/**
 * The free points whose ways to go are shown, with those ways: every free point while the list of what can move is
 * open, else those of what the pointer is on or what is picked.
 */
private fun freeWays(sketch: SketchDefinition, solved: SolvedSketch, mode: SketchMode): Map<SketchPointId, List<Vec2>> {
    val motions = solved.freedom.motions
    if (mode.showingFreedom) return motions
    val pointsOf = { item: SketchItem? ->
        when (item) {
            is SketchItem.Point -> listOf(item.id)
            is SketchItem.Curve -> sketch.curvesById[item.id]?.points.orEmpty()
            else -> emptyList()
        }
    }
    return (pointsOf(mode.hovered) + mode.picked.flatMap(pointsOf)).mapNotNull { id -> motions[id]?.let { id to it } }.toMap()
}

/** The tangent arc the next click would draw, from where it starts to the pointer; null with any other tool or no start. */
private fun tangentArcPreview(mode: SketchMode, sketch: SketchDefinition, solved: SolvedSketch): List<Vec2>? {
    if (mode.tool != SketchTool.TANGENT_ARC && mode.arcing == null) return null
    val from = mode.placed.lastOrNull() as? Placed.OnPoint ?: return null
    val start = tangentStart(sketch, solved, from.id) ?: return null
    return mode.previewPoint()?.let { tangentArcPoints(start, it, CIRCLE_STEPS) }
}

/** A double-headed arrow through the free point [at] along [way], one of the ways it can go, in [colour]. */
private fun DrawScope.wayArrow(at: Vec2, way: Vec2, screen: (Vec2) -> Offset?, colour: Color) {
    val centre = screen(at) ?: return
    val toward = screen(at + way * WAY_PROBE)?.minus(centre) ?: return
    val length = toward.getDistance().takeIf { it > 0f } ?: return
    val along = toward / length
    val across = Offset(-along.y, along.x)
    val reach = WAY_ARROW.toPx()
    val head = WAY_HEAD.toPx()
    val width = STROKE.toPx()
    listOf(1f, -1f).forEach { side ->
        val tip = centre + along * (reach * side)
        drawLine(colour, centre + along * (DOT_HOVERED.toPx() * side), tip, width)
        drawLine(colour, tip, tip - along * (head * side) + across * head, width)
        drawLine(colour, tip, tip - along * (head * side) - across * head, width)
    }
}

/** Where the drawing tool's next curve would go, from the points clicked so far to the pointer. */
private fun DrawScope.preview(mode: SketchMode, screen: (Vec2) -> Offset?, colour: Color) {
    val pointer = mode.previewPoint() ?: return
    if (pointer == mode.pointer) snapMark(mode.snap, screen, colour)
    val placed = mode.placed.map { it.at }
    val width = STROKE.toPx()
    when (mode.tool) {
        SketchTool.SELECT, SketchTool.TRIM, SketchTool.SPLIT, SketchTool.EXTEND, SketchTool.FILLET, SketchTool.CHAMFER,
        SketchTool.OFFSET, SketchTool.USE_EDGE,
        SketchTool.TEXT, SketchTool.TANGENT_ARC,
        -> Unit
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
        SketchTool.CENTRE_RECTANGLE, SketchTool.POLYGON, SketchTool.CIRCLE_2_POINTS, SketchTool.CIRCLE_3_POINTS,
        SketchTool.ARC_3_POINTS,
        -> otherWayPreview(mode, pointer, screen, colour, width)
        SketchTool.SLOT -> when (placed.size) {
            1 -> drawLineOrNothing(screen(placed[0]), screen(pointer), colour, width, dashed = true)
            2 -> polyline(slotOutline(placed[0], placed[1], pointer).mapNotNull(screen), colour, width, dashed = true)
            else -> Unit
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

/** What a tool's other way (report 503) would draw next, from what [mode] placed so far to its pointer. */
private fun DrawScope.otherWayPreview(mode: SketchMode, pointer: Vec2, screen: (Vec2) -> Offset?, colour: Color, width: Float) {
    val placed = mode.placed.map { it.at }
    when (mode.tool) {
        SketchTool.CENTRE_RECTANGLE -> placed.firstOrNull()?.let { centre ->
            val far = centre * 2.0 - pointer
            polyline(
                listOf(far, Vec2(pointer.x, far.y), pointer, Vec2(far.x, pointer.y), far).mapNotNull(screen),
                colour,
                width,
                dashed = true,
            )
        }
        SketchTool.POLYGON -> placed.firstOrNull()?.let { centre ->
            polyline(polygonCorners(centre, pointer, mode.previewSides).mapNotNull(screen), colour, width, dashed = true)
        }
        SketchTool.CIRCLE_2_POINTS, SketchTool.CIRCLE_3_POINTS, SketchTool.ARC_3_POINTS -> {
            val through = placed + pointer
            val centre = when (through.size) {
                2 -> circleCentre(through[0], through[1]).takeIf { mode.tool == SketchTool.CIRCLE_2_POINTS }
                3 -> circleCentre(through[0], through[1], through[2])
                else -> null
            }
            if (centre == null) {
                placed.lastOrNull()?.let { drawLineOrNothing(screen(it), screen(pointer), colour, width, dashed = true) }
            } else {
                val radius = centre.distanceTo(pointer)
                polyline((0..CIRCLE_STEPS).map { centre + around(it) * radius }.mapNotNull(screen), colour, width, dashed = true)
            }
        }
        else -> Unit
    }
}

/** Where the next point snaps, [snap]: a ring round a point it lands on, a triangle on a line's middle, a diamond on a curve. */
private fun DrawScope.snapMark(snap: Placed?, screen: (Vec2) -> Offset?, colour: Color) {
    when (snap) {
        is Placed.OnPoint -> screen(snap.at)?.let { drawCircle(colour, SNAP.toPx(), it, style = Stroke(STROKE.toPx())) }
        is Placed.OnCurve -> screen(snap.at)?.let { at ->
            val r = SNAP.toPx()
            val diamond = Path().apply {
                moveTo(at.x, at.y - r)
                lineTo(at.x + r, at.y)
                lineTo(at.x, at.y + r)
                lineTo(at.x - r, at.y)
                close()
            }
            drawPath(diamond, colour, style = Stroke(STROKE.toPx()))
        }
        is Placed.OnMiddle -> screen(snap.at)?.let { at ->
            val r = SNAP.toPx()
            val triangle = Path().apply {
                moveTo(at.x, at.y - r)
                lineTo(at.x + r, at.y + r)
                lineTo(at.x - r, at.y + r)
                close()
            }
            drawPath(triangle, colour, style = Stroke(STROKE.toPx()))
        }
        is Placed.Free, null -> Unit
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
internal fun curveIsFree(curve: SketchCurve, solved: SolvedSketch): Boolean =
    curve.points.any { it in solved.freedom.points } || curve.id in solved.freedom.curves

/** The points and curves the constraints that cannot all hold refer to. */
private fun conflictingItems(sketch: SketchDefinition, solved: SolvedSketch): Set<SketchItem> =
    solved.conflicting.mapNotNull { sketch.constraints.getOrNull(it) }.flatMap(::itemsOf).toSet()

/** What [constraint] refers to. */
fun itemsOf(constraint: SketchConstraint): List<SketchItem> = when (constraint) {
    is SketchConstraint.Coincident -> listOf(SketchItem.Point(constraint.a), SketchItem.Point(constraint.b))
    is SketchConstraint.Horizontal -> listOf(SketchItem.Curve(constraint.line))
    is SketchConstraint.Vertical -> listOf(SketchItem.Curve(constraint.line))
    is SketchConstraint.Parallel -> listOf(SketchItem.Curve(constraint.a), SketchItem.Curve(constraint.b))
    is SketchConstraint.Collinear -> listOf(SketchItem.Curve(constraint.a), SketchItem.Curve(constraint.b))
    is SketchConstraint.Symmetric -> listOf(
        SketchItem.Point(constraint.a),
        SketchItem.Point(constraint.b),
        SketchItem.Curve(constraint.line),
    )
    is SketchConstraint.Perpendicular -> listOf(SketchItem.Curve(constraint.a), SketchItem.Curve(constraint.b))
    is SketchConstraint.Equal -> listOf(SketchItem.Curve(constraint.a), SketchItem.Curve(constraint.b))
    is SketchConstraint.OnCurve -> listOf(SketchItem.Point(constraint.point), SketchItem.Curve(constraint.curve))
    is SketchConstraint.Midpoint -> listOf(SketchItem.Point(constraint.point), SketchItem.Curve(constraint.line))
    is SketchConstraint.Tangent ->
        listOf(SketchItem.Curve(constraint.line), SketchItem.Curve(constraint.curve)) + listOfNotNull(constraint.at?.let(SketchItem::Point))
    is SketchConstraint.RoundsTouching -> listOf(SketchItem.Curve(constraint.a), SketchItem.Curve(constraint.b))
    is SketchConstraint.Concentric -> listOf(SketchItem.Curve(constraint.a), SketchItem.Curve(constraint.b))
    is SketchConstraint.PointGap -> listOf(SketchItem.Point(constraint.point), SketchItem.Curve(constraint.curve))
    is SketchConstraint.CurveGap -> listOf(SketchItem.Curve(constraint.a), SketchItem.Curve(constraint.b))
    is SketchConstraint.Fixed -> listOf(SketchItem.Point(constraint.point))
    is SketchConstraint.Distance -> listOf(SketchItem.Point(constraint.a), SketchItem.Point(constraint.b))
    is SketchConstraint.HorizontalDistance -> listOf(SketchItem.Point(constraint.a), SketchItem.Point(constraint.b))
    is SketchConstraint.VerticalDistance -> listOf(SketchItem.Point(constraint.a), SketchItem.Point(constraint.b))
    is SketchConstraint.Radius -> listOf(SketchItem.Curve(constraint.curve))
    is SketchConstraint.Angle -> listOf(SketchItem.Curve(constraint.a), SketchItem.Curve(constraint.b))
    is SketchConstraint.Offset -> listOf(SketchItem.Curve(constraint.curve), SketchItem.Curve(constraint.from))
    is SketchConstraint.UsesEdge -> listOf(SketchItem.Curve(constraint.curve))
    is SketchConstraint.LinearPattern ->
        (constraint.points + constraint.copies.flatten()).map(SketchItem::Point) + listOfNotNull(constraint.along?.let(SketchItem::Curve))
    is SketchConstraint.CircularPattern -> (constraint.points + constraint.copies.flatten() + constraint.centre).map(SketchItem::Point)
}

/**
 * The sizes [sketch]'s constraints give, each drawn where it measures and edited there: a distance between its points,
 * a horizontal or vertical distance along its axis, a radius from its centre, an angle between two lines' arms. Each
 * is keyed by its constraint's number.
 */
fun sketchSizes(sketch: SketchDefinition, solved: SolvedSketch, parameters: Map<String, Quantity>): List<Pair<Int, DrivenSize>> =
    sketch.constraints.mapIndexedNotNull { index, constraint ->
        val expression = sizeOf(constraint)?.takeIf { shownOnce(sketch, index) } ?: return@mapIndexedNotNull null
        // A radius reads "R", as the radius it measures does before it is a dimension.
        val text = labelOf(expression, parameters).let { if (constraint is SketchConstraint.Radius) "R $it" else it }
        val dimension = if (constraint is SketchConstraint.Angle || constraint is SketchConstraint.CircularPattern) {
            Dimension.ANGLE
        } else {
            Dimension.LENGTH
        }
        annotationOf(constraint, sketch, solved, text)?.let {
            index to
                // Named by what it holds; told apart from the others by its place among the constraints.
                DrivenSize(
                    holdsOf(constraint),
                    expression,
                    it,
                    dimension = dimension,
                    key = sizeKey(index),
                    stands = SketchItem.Constraint(index),
                )
        }
    }

/**
 * Where a sizing constraint's size is drawn, reading [text]: where it was dragged to, else where it reads best; null for
 * one whose points are not there.
 */
private fun annotationOf(constraint: SketchConstraint, sketch: SketchDefinition, solved: SolvedSketch, text: String): Annotation? {
    val frame = solved.frame
    fun lift(point: Vec2) = lifted(frame, point)
    val (a, b) = measuredBetween(constraint, sketch, solved) ?: return when (constraint) {
        is SketchConstraint.Radius ->
            sketch.curvesById[constraint.curve]?.let { radiusOf(it, solved, text, constraint.shownAt) }
        is SketchConstraint.Angle -> angleOf(constraint, sketch, solved, text)
        is SketchConstraint.CircularPattern -> patternAngleOf(constraint, solved, text)
        else -> null
    }
    val label = shownAtOf(constraint)?.let { lift((a + b) * HALF + Vec2(it.x, it.y)) }
    val away = when (constraint) {
        is SketchConstraint.HorizontalDistance -> -frame.y
        is SketchConstraint.VerticalDistance -> -frame.x
        else -> aside(frame, a, b, solved.geometry.middle)
    }
    // A distance between points spans them where they are in the model, a free one off the plane at its height.
    val ends = (constraint as? SketchConstraint.Distance)?.let { inModel(solved, it.a) to inModel(solved, it.b) } ?: (lift(a) to lift(b))
    return Annotation.Span(ends.first, ends.second, away, text, label = label)
}

/** The side a distance from [a] to [b] is set off to, in model space: square to it, away from [middle]. */
internal fun aside(frame: dittocad.kernel.math.Frame, a: Vec2, b: Vec2, middle: Vec2): dittocad.kernel.math.Vec3 {
    val left = (b - a).let { Vec2(-it.y, it.x) }
    val length = sqrt(left.x * left.x + left.y * left.y)
    if (length == 0.0) return frame.y
    val outward = if ((left dot (a - middle)) >= 0) left else left * -1.0
    return lifted(frame, a + outward * (1 / length)) - lifted(frame, a)
}

/**
 * A circle's or an arc's radius, from its centre towards where it was dragged to, [shownAt], or else up and to the
 * right, off the level and upright sizes that meet at a centre.
 */
internal fun radiusOf(curve: SketchCurve, solved: SolvedSketch, text: String, shownAt: ShownAt? = null): Annotation? {
    val centre = curve.centre?.let(solved.geometry.points::get) ?: return null
    val radius = solved.geometry.radii[curve.id] ?: return null
    val toward = shownAt?.let { Vec2(it.x, it.y) }?.takeIf { it.x != 0.0 || it.y != 0.0 } ?: Vec2(1.0, 1.0)
    val rim = centre + toward * (radius / sqrt(toward.x * toward.x + toward.y * toward.y))
    val label = shownAt?.let { lifted(solved.frame, centre + Vec2(it.x, it.y)) }
    return Annotation.Radius(lifted(solved.frame, centre), lifted(solved.frame, rim), text, label)
}

/** The expression a sizing constraint holds, or null for a constraint with no size. */
fun sizeOf(constraint: SketchConstraint): String? = when (constraint) {
    is SketchConstraint.Distance -> constraint.value
    is SketchConstraint.HorizontalDistance -> constraint.value
    is SketchConstraint.VerticalDistance -> constraint.value
    is SketchConstraint.Radius -> constraint.value
    is SketchConstraint.Angle -> constraint.value
    is SketchConstraint.Offset -> constraint.value
    is SketchConstraint.PointGap -> constraint.value
    is SketchConstraint.CurveGap -> constraint.value
    is SketchConstraint.LinearPattern -> constraint.value
    is SketchConstraint.CircularPattern -> constraint.value
    else -> null
}

/** [constraint] holding [expression] as its size. */
fun resized(constraint: SketchConstraint, expression: String): SketchConstraint = when (constraint) {
    is SketchConstraint.Distance -> constraint.copy(value = expression)
    is SketchConstraint.HorizontalDistance -> constraint.copy(value = expression)
    is SketchConstraint.VerticalDistance -> constraint.copy(value = expression)
    is SketchConstraint.Radius -> constraint.copy(value = expression)
    is SketchConstraint.Angle -> constraint.copy(value = expression)
    is SketchConstraint.Offset -> constraint.copy(value = expression)
    is SketchConstraint.PointGap -> constraint.copy(value = expression)
    is SketchConstraint.CurveGap -> constraint.copy(value = expression)
    is SketchConstraint.LinearPattern -> constraint.copy(value = expression)
    is SketchConstraint.CircularPattern -> constraint.copy(value = expression)
    else -> constraint
}

/** How a size reads: its value, after the expression that gives it where that says more. */
private fun labelOf(expression: String, parameters: Map<String, Quantity>): String =
    dittocad.model.evaluation.evaluateExpression(expression, parameters).valueOrNull()
        ?.takeIf { it.dimension == Dimension.LENGTH || it.dimension == Dimension.ANGLE }
        ?.let { sizeLabel(expression, it) }
        ?: expression

/** How the viewport's pointer draws and picks in the sketch [feature] of [session], seen through [camera]. */
class SketchPointer(
    private val session: Session,
    private val feature: FeatureId,
    private val cameraOf: () -> Camera,
    private val size: Pair<Int, Int>,
    private val reach: Float,
    private val hit: (Offset) -> ModelHit? = { null },
) {
    /** Seen through a [camera] that stays as it is. */
    constructor(
        session: Session,
        feature: FeatureId,
        camera: Camera,
        size: Pair<Int, Int>,
        reach: Float,
        hit: (Offset) -> ModelHit? = { null },
    ) :
        this(session, feature, { camera }, size, reach, hit)

    // The pointer in 3D: it draws the Line tool's points off the plane, and picks and drags the 3D points and lines.
    private val space = SpacePointer(session, feature, cameraOf, size, reach, hit)

    // The view as it is when the pointer asks: made with the viewport, it is not made again as the view turns.
    private val camera: Camera get() = cameraOf()

    private val mode = session.view.sketch
    private val solved: SolvedSketch? get() = session.evaluation.sketches[feature]

    // Its flat points and curves: those off its plane are picked in 3D ([space]).
    private val sketch: SketchDefinition? get() = sketchOf(session, feature)?.flat()

    private fun onPlane(at: Offset): Vec2? = solved?.let {
        onPlane(camera, it.frame, Vec2(at.x.toDouble(), at.y.toDouble()), size.first, size.second)
    }

    private fun screen(point: Vec2): Offset? = solved?.let { solved ->
        camera.project(lifted(solved.frame, point), size.first, size.second)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
    }

    /** The point nearest [at] within reach, the sketch's origin among them, but those in [except]. */
    private fun pointAt(at: Offset, except: Set<SketchPointId> = emptySet()): SketchPointId? {
        val solved = solved ?: return null
        val near = nearOnPlane(at)
        val free = freePointsOf(sketchOf(session, feature))
        return solved.geometry.points.entries.filter { it.key !in except && it.key !in free && (near == null || near.holds(it.value)) }
            .mapNotNull { (id, point) -> screen(point)?.let { id to (it - at).getDistance() } }
            .filter { it.second <= reach }
            .minByOrNull { it.second }?.first
    }

    /** The point, curve, text or region under [at]: a point first, as it is the smaller target, a region last. */
    fun itemAt(at: Offset): SketchItem? = space.itemAt(at) ?: planeItemAt(at)

    // Whether a click places a 3D line's next point: the Line tool, drawing in 3D.
    private val drawsInSpace get() = mode.threeD && mode.tool == SketchTool.LINE

    private fun planeItemAt(at: Offset): SketchItem? {
        pointAt(at)?.let { return SketchItem.Point(it) }
        val solved = solved ?: return null
        return curveAt(at)?.let { SketchItem.Curve(it) }
            ?: textAt(at)?.let { SketchItem.Text(it) }
            ?: onPlane(at)?.let { regionAt(solved, it) }?.let { SketchItem.Region(it) }
    }

    /** The text whose letters' box, give or take reach, holds [at]. */
    private fun textAt(at: Offset): String? {
        val solved = solved ?: return null
        return sketch?.texts?.firstOrNull { text ->
            val corners = textOutlines(text, solved).flatten().mapNotNull(::screen)
            corners.isNotEmpty() &&
                at.x in corners.minOf { it.x } - reach..corners.maxOf { it.x } + reach &&
                at.y in corners.minOf { it.y } - reach..corners.maxOf { it.y } + reach
        }?.id
    }

    /** The curve drawn within reach of [at], the nearest, but those in [except]. */
    private fun curveAt(at: Offset, except: Set<SketchCurveId> = emptySet()): SketchCurveId? {
        val solved = solved ?: return null
        // Only a curve whose box on the plane comes near the pointer is looked at on the screen: a large sketch's others
        // are passed over without a point of them projected.
        val near = nearOnPlane(at)
        val looked = sketch?.curves?.filter { it.id !in except && (near == null || mayReach(it, solved, near.centre, near.room)) }
        return looked?.mapNotNull { curve ->
            curvePoints(curve, solved).mapNotNull(::screen).zipWithNext().minOfOrNull { (a, b) -> distanceToSegment(at, a, b) }
                ?.takeIf { it <= reach }?.let { curve.id to it }
        }?.minByOrNull { it.second }?.first
    }

    /** Where on the plane the pointer at [at] reaches, with room to spare; null where the plane cannot say. */
    private fun nearOnPlane(at: Offset): PlaneReach? {
        val centre = onPlane(at) ?: return null
        val across = listOf(Offset(reach, 0f), Offset(0f, reach), Offset(-reach, 0f), Offset(0f, -reach))
            .map { onPlane(at + it) ?: return null }
        return PlaneReach(centre, across.maxOf { it.distanceTo(centre) } * REACH_ROOM)
    }

    /**
     * Where a click at [at] places the tool, or a point dragged there of those [moving] lands: on the point within
     * reach, else halfway along the line whose middle is within reach, else on the curve, else at that place on the
     * plane. What is moved never lands on itself, nor on a curve it is a point of.
     */
    private fun placedAt(at: Offset, moving: Set<SketchPointId> = emptySet()): Placed? {
        val solved = solved ?: return null
        val own = sketch?.curves.orEmpty().filter { curve -> curve.points.any { it in moving } }
        val except = own.map { it.id }.toSet()
        val point = pointAt(at, moving + own.flatMap { it.points })
        return when {
            point != null -> solved.geometry.points[point]?.let { Placed.OnPoint(point, it) }
            else -> middleAt(at, except)
                ?: onPlane(at)?.let { on -> curveAt(at, except)?.let { Placed.OnCurve(it, on) } ?: Placed.Free(on) }
        }
    }

    /** The middle of the line, but those in [except], drawn within reach of [at], the nearest. */
    private fun middleAt(at: Offset, except: Set<SketchCurveId>): Placed.OnMiddle? {
        val solved = solved ?: return null
        val near = nearOnPlane(at)
        return sketch?.curves?.filterIsInstance<SketchCurve.Line>()?.filter { it.id !in except }?.mapNotNull { line ->
            val ends = listOf(line.start, line.end).mapNotNull(solved.geometry.points::get).takeIf { it.size == 2 }
            val middle = ends?.let { (a, b) -> (a + b) * HALF }?.takeIf { near == null || near.holds(it) }
            middle?.let(::screen)?.let { (it - at).getDistance() }?.takeIf { it <= reach }?.let { Placed.OnMiddle(line.id, middle) to it }
        }?.minByOrNull { it.second }?.first
    }

    /** [point] of the plane as a tool would place it there: on a point of the sketch drawn within reach of it, or free. */
    private fun placedNear(point: Vec2): Placed = screen(point)?.let(::pointAt)?.let { id ->
        solved?.geometry?.points?.get(id)?.let { Placed.OnPoint(id, it) }
    } ?: Placed.Free(point)

    fun hover(at: Offset) {
        if (drawsInSpace) return space.hover(at)
        mode.spaceAim = null
        mode.pointer = (pointAt(at)?.let { solved?.geometry?.points?.get(it) }) ?: onPlane(at)
        mode.hovered = mode.arming?.let { armedAt(it, at) } ?: itemAt(at).takeIf { mode.arming == null }
        mode.trimming = if (mode.tool == SketchTool.TRIM) trimAt(at) else null
        mode.snap = if (mode.tool.places) placedAt(at) else null
        mode.offsetting?.takeIf { mode.madeInput?.blank != false && it.follows(at, reach) }?.let {
            onPlane(at)?.let { on -> session.offsetTo(feature, on) }
        }
    }

    /** A click at [at]: it picks with the selection tool, and places the next point of the curve any other tool draws. */
    fun click(at: Offset, adding: Boolean) {
        // A sketch just made is solved as its evaluation comes: a click before it, as the view seen then, is held till
        // then, never lost (a click as soon as a new sketch opened wrote nothing, at random).
        if (solved == null && session.evaluating) {
            val seen = camera
            mode.held += { SketchPointer(session, feature, seen, size, reach, hit).click(at, adding) }
            return
        }
        if (drawsInSpace) space.click(at, adding) else planeClick(at, adding)
    }

    private fun planeClick(at: Offset, adding: Boolean) {
        if (session.placeOnClick()) return
        // A size waiting to be typed waits no more once anything else is clicked.
        mode.sizing = null
        mode.arming?.let { return armedClick(it, at) }
        if (mode.tool in PICKING) return pickOrOffset(at, adding)
        val placed = placedAt(at) ?: return
        if (mode.drawingInput?.blank == true) mode.stopTyping()
        if (mode.drawingInput == null) {
            placeNext(at, placed)
        } else {
            mode.pointer = placed.at
            session.placeTyped()
        }
    }

    /** The tool's next point [placed] where the click at [at] landed. */
    private fun placeNext(at: Offset, placed: Placed) {
        val before = mode.placed
        when (mode.tool) {
            SketchTool.SELECT, SketchTool.OFFSET, SketchTool.USE_EDGE -> Unit
            SketchTool.LINE -> line(before.lastOrNull(), placed)
            SketchTool.RECTANGLE -> if (before.isEmpty()) {
                mode.placed = listOf(placed)
            } else {
                val first = before.first()
                draw {
                    it.withRectangle(first, placed, placedNear(Vec2(placed.at.x, first.at.y)), placedNear(Vec2(first.at.x, placed.at.y)))
                }
            }
            SketchTool.CIRCLE -> if (before.isEmpty()) {
                mode.placed = listOf(placed)
            } else if (before.first().at != placed.at) {
                draw { it.withCircle(before.first(), placed) }
            }
            SketchTool.ARC -> if (before.size < 2) {
                mode.placed = before + placed
            } else {
                draw { heldAtTypedRadius(it.withArc(before[0], before[1], placed), mode) }
            }
            SketchTool.FILLET, SketchTool.CHAMFER, SketchTool.TRIM, SketchTool.SPLIT, SketchTool.EXTEND -> reshape(at)
            SketchTool.TEXT -> write(placed)
            SketchTool.SLOT -> if (before.size < 2) {
                mode.placed = before + placed
            } else {
                draw { it.withSlot(before[0], before[1], placed, mode.slotLength) }
                mode.slotLength = null
            }
            SketchTool.CENTRE_RECTANGLE, SketchTool.POLYGON, SketchTool.CIRCLE_2_POINTS, SketchTool.CIRCLE_3_POINTS,
            SketchTool.ARC_3_POINTS,
            -> otherWay(before, placed)
            SketchTool.TANGENT_ARC -> tangentArc(before.firstOrNull(), placed)
        }
    }

    /**
     * A click placing [placed] with the tangent arc: the first on the end of a line or an arc, where it starts; the next
     * where it ends, drawn touching what it starts from, and going on from there as a line does. A click that cannot
     * says why there.
     */
    private fun tangentArc(from: Placed?, placed: Placed) {
        val sketch = sketch ?: return
        val solved = solved ?: return
        val at = lifted(solved.frame, placed.at)
        val start = startOf(from ?: placed, sketch, solved) ?: return session.refuse(noTangentStart(at)).also { mode.placed = emptyList() }
        session.view.refused = null
        if (from == null) {
            mode.placed = listOf(placed)
            return
        }
        var end: SketchPointId? = null
        session.editSketch(feature) { drawn ->
            drawn.withTangentArc(start, placed)?.let { (next, id) -> marked(drawn, next).also { end = id } } ?: drawn
        }
        if (end == null) return session.refuse(tangentArcInLine(at))
        mode.placed = if (placed is Placed.Free) listOfNotNull(end?.let { Placed.OnPoint(it, placed.at) }) else emptyList()
        mode.drawn()
    }

    /** A text written from [placed], picked so the inspector shows it to type what it says (report 509). */
    private fun write(placed: Placed) {
        var made: String? = null
        session.editSketch(feature) { sketch ->
            sketch.withText(placed, NEW_TEXT_HEIGHT).let { (written, id) ->
                made = id
                written
            }
        }
        mode.placed = emptyList()
        mode.drawn()
        made?.let { mode.picked = listOf(SketchItem.Text(it)) }
    }

    /** The next point of a tool's other way (report 503), placed at [placed] after [before]: drawn once it has all it needs. */
    private fun otherWay(before: List<Placed>, placed: Placed) {
        val needs = if (mode.tool == SketchTool.CIRCLE_3_POINTS || mode.tool == SketchTool.ARC_3_POINTS) 3 else 2
        val all = before + placed
        if (all.size < needs) {
            mode.placed = all
            return
        }
        draw { sketch ->
            when (mode.tool) {
                SketchTool.CENTRE_RECTANGLE -> sketch.withCentreRectangle(all[0], all[1])
                SketchTool.POLYGON -> sketch.withPolygon(all[0], all[1], mode.sides)?.first
                SketchTool.ARC_3_POINTS -> sketch.withArcThrough(all[0], all[1], all[2])
                else -> sketch.withCircleThrough(all)
            } ?: sketch
        }
    }

    /**
     * What a constraint of [kind] waiting for its picks takes at [at]: the point there, else the curve, whichever with
     * what is picked makes the constraint or a start on it; or one already picked, to let go of.
     */
    private fun armedAt(kind: ConstraintKind, at: Offset): SketchItem? {
        val sketch = sketch ?: return null
        val solved = solved ?: return null
        return listOfNotNull(pointAt(at)?.let { SketchItem.Point(it) }, curveAt(at)?.let { SketchItem.Curve(it) })
            .firstOrNull { it in mode.picked || kind.accepts(mode.picked + it, sketch, solved) }
    }

    /**
     * A click at [at] while a constraint of [kind] waits: what it takes there is picked, or let go of, and the constraint
     * is added once nothing more could be picked for it. A click on nothing adds the one picked so far, as a line's
     * length before a second line for an angle; with none to add, it stops the tool, which never holds the pointer
     * silently. A click on what it cannot take says what it takes.
     */
    private fun armedClick(kind: ConstraintKind, at: Offset) {
        val sketch = sketch ?: return
        val item = armedAt(kind, at)
        if (item == null) {
            val under = pointAt(at) ?: curveAt(at)
            if (under != null) return session.refuse(Problem("${kind.title} takes ${kind.wants()}", remedy = "Pick ${kind.wants()}"))
            if (!session.constrainArmed(feature)) mode.stopTool()
            return
        }
        session.chooseInSketch(feature, item, adding = true)
    }

    /**
     * A click at [at] with a tool that reshapes what is drawn: a fillet rounds the corner there where two lines meet, at
     * a radius that always fits, a dimension to set; a chamfer cuts it off, as far back along each line, a dimension too; a trim takes away the piece of the curve there; a split parts it there, an extend lengthens it.
     */
    private fun reshape(at: Offset) {
        val solved = solved ?: return
        val sketch = sketch ?: return
        if (mode.tool == SketchTool.FILLET || mode.tool == SketchTool.CHAMFER) {
            cornerClicked(at, sketch, solved)
        } else if (mode.tool == SketchTool.TRIM) {
            trimClicked(at, solved)
        } else {
            // A split near a line's middle parts it there, on the point held in it where there is one.
            val middle = if (mode.tool == SketchTool.SPLIT) middleAt(at, emptySet()) else null
            (middle?.at ?: onPlane(at))?.let { on -> lengthenOrPart(sketch, solved, middle?.line ?: curveAt(at), on) }
        }
    }

    /**
     * A click at [at] with the fillet or the chamfer tool: the corner there rounded or cut, and its size, the radius or
     * the distance back, waiting to be typed; or, where no two lines meet there, why not said there.
     */
    private fun cornerClicked(at: Offset, sketch: SketchDefinition, solved: SolvedSketch) {
        val corner = pointAt(at)?.let { FilletCorner.at(sketch, solved, it) }
            ?: return onPlane(at)?.let { session.refuse(noCorner(lifted(solved.frame, it), mode.tool)) } ?: Unit
        session.view.refused = null
        val fillet = mode.tool == SketchTool.FILLET
        val size = if (fillet) startingRadius(solved, corner) else startingChamfer(solved, corner)
        draw { drawn ->
            if (fillet) {
                drawn.filleted(solved, corner, size, startingSize(size)) ?: drawn
            } else {
                drawn.chamfered(solved, corner, size, startingSize(size)) ?: drawn
            }
        }
        val sized: (SketchConstraint) -> Boolean = { if (fillet) it is SketchConstraint.Radius else it is SketchConstraint.Distance }
        mode.sizing = this.sketch?.constraints?.indexOfLast(sized)?.takeIf { it >= 0 }
    }

    /** A click at [at] with the trim tool: the piece of the curve there taken away; or, on no curve, why not said there. */
    private fun trimClicked(at: Offset, solved: SolvedSketch) {
        mode.trimming = null
        val piece = trimAt(at) ?: return onPlane(at)?.let { session.refuse(noCurveToTrim(lifted(solved.frame, it))) } ?: Unit
        session.view.refused = null
        reshaped { it.trimmed(solved, piece) }
    }

    /** A click at [on] with the split or the extend tool, on [curve]: that curve parted there or lengthened; or why not, said there. */
    private fun lengthenOrPart(sketch: SketchDefinition, solved: SolvedSketch, curve: SketchCurveId?, on: Vec2) {
        val at = lifted(solved.frame, on)
        if (mode.tool == SketchTool.SPLIT) {
            val place = curve?.let { splitPlace(sketch, solved, it, on) } ?: return session.refuse(notSplit(at, curve == null))
            session.view.refused = null
            reshaped { it.split(solved, place) }
        } else {
            when (val extension = curve?.let { extension(sketch, solved, it, on) }) {
                null -> session.refuse(noCurveToExtend(at))
                is Extension.Refused -> session.refuse(notExtended(extension, at))
                is Extension.To -> {
                    session.view.refused = null
                    extendDropped(sketch.heldAgainst(extension))?.let(session.view::announce)
                    reshaped { it.extended(extension) }
                }
            }
        }
    }

    /** Whether a drag from [at] draws a box to pick in: with the selection tool, from nothing of the sketch. */
    fun boxesFrom(at: Offset): Boolean =
        mode.tool == SketchTool.SELECT && mode.arming == null && solved != null && pointAt(at) == null && curveAt(at) == null

    /**
     * Picks what the box from [from] to [to] takes, [adding] it to what is picked: drawn rightwards, the points and
     * curves wholly inside it; leftwards, also those it crosses.
     */
    fun boxed(from: Offset, to: Offset, adding: Boolean) {
        mode.box = null
        val solved = solved ?: return
        val sketch = sketch ?: return
        val box = SketchBox(from, to)
        val points = solved.geometry.points.filterKeys { it != SketchPointId.ORIGIN }
            .filterValues { point -> screen(point)?.let(box::holds) == true }.keys.map { SketchItem.Point(it) }
        val curves = sketch.curves.filter { curve ->
            val shown = curvePoints(curve, solved).map(::screen)
            val crossed = box.crossing && shown.filterNotNull().zipWithNext().any { (a, b) -> box.crosses(a, b) }
            shown.all { it != null && box.holds(it) } || crossed
        }.map { SketchItem.Curve(it.id) }
        val taken = curves + points
        mode.picked = if (adding) (mode.picked + taken).distinct() else taken
    }

    /** The piece of the curve under [at] a trim there would take, or null over no curve. */
    fun trimAt(at: Offset): TrimPiece? {
        val solved = solved ?: return null
        val sketch = sketch ?: return null
        val curve = curveAt(at) ?: return null
        return onPlane(at)?.let { trimPiece(sketch, solved, curve, it) }
    }

    /** A click at [at] with the use-edge tool: the model's edge there drawn into the sketch as the curve it is, held on it. */
    private fun useEdgeAt(at: Offset) {
        val model = hit(at) as? ModelHit.OnEdge
            ?: return session.noEdgeToUse(solved?.let { solved -> onPlane(at)?.let { lifted(solved.frame, it) } })
        session.useEdge(feature, BodyId(model.key.body), model.key.edge, model.at)
    }

    /** A click at [at] with the selection tool, which picks, the offset tool or the use-edge tool. */
    private fun pickOrOffset(at: Offset, adding: Boolean) = when (mode.tool) {
        SketchTool.OFFSET -> offsetAt(at)
        SketchTool.USE_EDGE -> useEdgeAt(at)
        else -> mode.pick(itemAt(at), adding)
    }

    /**
     * A click at [at] with the offset tool: the chain or loop of curves joined to the curve there drawn again alongside,
     * following the pointer till the next click places it; a click while one follows places it.
     */
    private fun offsetAt(at: Offset) {
        if (mode.offsetting != null) return session.placeOffset()
        val solved = solved ?: return
        val sketch = sketch ?: return
        val curve = curveAt(at) ?: return
        val chain = connected(sketch, SketchItem.Curve(curve)).filterIsInstance<SketchItem.Curve>().map { it.id }.toSet()
        mode.placed = emptyList()
        session.startOffset(feature, curve, at) { drawn ->
            val made = drawn.offset(solved, drawn.curves.filter { it.id in chain })
            if (made == null) onPlane(at)?.let { session.refuse(offsetRefused(listOf(lifted(solved.frame, it)))) }
            marked(drawn, made ?: drawn)
        }
    }

    /**
     * A double click at [at] with the selection tool: everything joined to what is there, curves and their points; on
     * nothing of the sketch, it finishes the sketch.
     */
    fun pickConnected(at: Offset) {
        if (mode.tool != SketchTool.SELECT || mode.arming != null) return
        val sketch = sketch ?: return
        val start = itemAt(at) ?: return mode.open(null)
        mode.picked = connected(sketch, start)
    }

    /** The next line of a chain: from the last point placed to [placed], the chain going on unless it closed onto a point. */
    private fun line(from: Placed?, placed: Placed) {
        if (from == null) {
            mode.placed = listOf(placed)
            return
        }
        if (from.at == placed.at) return
        var end: SketchPointId? = null
        session.editSketch(feature) { sketch -> marked(sketch, sketch.withLine(from, placed).let { (next, id) -> next.also { end = id } }) }
        // Ending on what is drawn already, a point or a curve, ends the chain; ending anywhere else goes on from there.
        mode.placed = if (placed is Placed.Free) listOfNotNull(end?.let { Placed.OnPoint(it, placed.at) }) else emptyList()
        mode.drawn()
    }

    private fun draw(change: (SketchDefinition) -> SketchDefinition) {
        session.editSketch(feature) { before -> marked(before, change(before)) }
        mode.placed = emptyList()
        mode.drawn()
    }

    /** [change] made to what is drawn, its pieces construction where the curves they come from are, whatever is drawn now. */
    private fun reshaped(change: (SketchDefinition) -> SketchDefinition) {
        session.editSketch(feature, change)
        mode.placed = emptyList()
        mode.drawn()
    }

    /** [after], drawn from [before]: while construction drawing is on, the curves drawn are construction curves. */
    private fun marked(before: SketchDefinition, after: SketchDefinition): SketchDefinition {
        if (!mode.construction) return after
        val old = before.curves.map { it.id }.toSet()
        return after.copy(curves = after.curves.map { if (it.id in old) it else it.asConstruction(true) })
    }

    /**
     * A press at [at] that starts a drag: the sketch takes it with the selection tool when it lands on a point, or on a
     * curve, that can still move; a curve moves all its points together.
     */
    fun grab(at: Offset): Boolean = when {
        drawsInSpace -> false
        mode.tool == SketchTool.SELECT && space.itemAt(at) != null -> space.grab(at)
        else -> planeGrab(at)
    }

    private fun planeGrab(at: Offset): Boolean {
        val solved = solved ?: return false
        val sketch = sketch ?: return false
        if (mode.arming != null) return false
        if (mode.tool == SketchTool.LINE) return arcFrom(at, sketch, solved)
        if (mode.tool == SketchTool.TRIM) return sweepFrom(at)
        if (mode.tool != SketchTool.SELECT) return false
        val item = itemAt(at)
        val from = onPlane(at) ?: return false
        mode.dragged = radiusAt(item, from, sketch, solved) ?: pointsAt(item, from, sketch, solved) ?: return false
        session.beginGesture()
        return true
    }

    /** A press at [at] with the trim tool: a drag from it trims every piece of a curve it crosses, all one edit. */
    private fun sweepFrom(at: Offset): Boolean {
        mode.sweeping = TrimSweep(at)
        session.beginGesture()
        return true
    }

    /** The trim tool's drag on to [at]: each piece of a curve it passes over on the way trimmed, as a click there would. */
    private fun sweepTo(sweep: TrimSweep, at: Offset) {
        val along = at - sweep.last
        val steps = max(1, ceil(along.getDistance() / (reach / 2)).toInt())
        var trimmed = sweep.trimmed
        for (step in (if (sweep.moved) 1 else 0)..steps) {
            val solved = solved ?: break
            val piece = trimAt(sweep.last + along * (step.toFloat() / steps)) ?: continue
            session.editSketch(feature) { it.trimmed(solved, piece) }
            trimmed++
        }
        mode.sweeping = TrimSweep(at, trimmed, moved = true)
        mode.trimming = null
    }

    /** Lets the trim tool's drag go: what it trimmed is one edit; one that crossed no curve says so. */
    private fun sweepDone(sweep: TrimSweep) {
        mode.sweeping = null
        session.endGesture()
        when {
            // Let go where it was pressed, it is a click, which trims there as any click does.
            !sweep.moved -> Unit
            sweep.trimmed == 0 -> session.view.announce(NOTHING_SWEPT)
            else -> {
                session.view.refused = null
                mode.placed = emptyList()
                mode.drawn()
            }
        }
    }

    /** Where a tangent arc from [placed] starts: the end of a line or an arc there; null where it is no such end. */
    private fun startOf(placed: Placed, sketch: SketchDefinition, solved: SolvedSketch): TangentStart? =
        (placed as? Placed.OnPoint)?.let { tangentStart(sketch, solved, it.id) }

    /** A press at [at] with the Line tool on its chain's end, where a line or an arc ends: a drag from it draws a tangent arc. */
    private fun arcFrom(at: Offset, sketch: SketchDefinition, solved: SolvedSketch): Boolean {
        val end = mode.placed.lastOrNull() as? Placed.OnPoint ?: return false
        if (pointAt(at) != end.id || tangentStart(sketch, solved, end.id) == null) return false
        mode.arcing = at
        return true
    }

    /** A drag of the radius of the circle or arc [item], from [from], where that can still change. */
    private fun radiusAt(item: SketchItem?, from: Vec2, sketch: SketchDefinition, solved: SolvedSketch): SketchDrag? {
        val round = (item as? SketchItem.Curve)?.let { picked -> sketch.curvesById[picked.id] }
            ?.takeIf { it is SketchCurve.Round && it.id in solved.freedom.curves }
        return round?.centre?.let(solved.geometry.points::get)?.let {
            SketchDrag(from, emptyMap(), SketchCurveRadius(round.id, it))
        }
    }

    /** A drag of the point [item], or of all a curve's points, from [from], where one of them can still move. */
    private fun pointsAt(item: SketchItem?, from: Vec2, sketch: SketchDefinition, solved: SolvedSketch): SketchDrag? {
        val moved = when (item) {
            is SketchItem.Point -> listOf(item.id)
            is SketchItem.Curve -> sketch.curvesById[item.id]?.points.orEmpty()
            is SketchItem.Text -> listOfNotNull(sketch.textOf(item.id)?.anchor)
            else -> emptyList()
        }.filter { it != SketchPointId.ORIGIN }
        if (moved.none { it in solved.freedom.points }) return null
        return SketchDrag(from, moved.mapNotNull { id -> solved.geometry.points[id]?.let { id to it } }.toMap())
    }

    /** Moves the dragged points as far as the pointer has come; the sketch solves from there, its constraints holding. */
    fun dragTo(at: Offset) = if (mode.spaceDragged != null) space.dragTo(at) else planeDragTo(at)

    private fun planeDragTo(at: Offset) {
        val sweep = mode.sweeping
        when {
            sweep != null -> sweepTo(sweep, at)
            mode.arcing != null -> {
                mode.arcing = at
                mode.pointer = onPlane(at)
            }
            else -> dragPoints(at)
        }
    }

    /** The selection tool's drag on to [at]: the points, or the radius, it took moved that far. */
    private fun dragPoints(at: Offset) {
        val drag = mode.dragged ?: return
        val pointer = onPlane(at) ?: return
        drag.radius?.let { round ->
            val radius = pointer.distanceTo(round.centre).takeIf { it > 0.0 } ?: return
            session.editSketch(feature) { sketch ->
                sketch.copy(
                    curves = sketch.curves.map { curve ->
                        if (curve.id == round.curve) curve.withRadius(radius) else curve
                    },
                )
            }
            return
        }
        // One point dragged lands exactly on a point or a line's middle it comes within reach of, marked as it would be drawn.
        val single = drag.starts.entries.singleOrNull()
        mode.snap = single?.let { placedAt(at, setOf(it.key)) }?.takeIf { it !is Placed.Free }
        val landed = mode.snap?.takeIf { it is Placed.OnPoint || it is Placed.OnMiddle }?.at
        val by = if (single != null && landed != null) landed - single.value else pointer - drag.from
        session.editSketch(feature) { sketch ->
            sketch.copy(
                points = sketch.points.map { point ->
                    drag.starts[point.id]?.let { point.copy(x = it.x + by.x, y = it.y + by.y) }
                        ?: point
                },
            )
        }
    }

    /**
     * Lets the drag go: all it moved is one edit; a point let go on a point stays on it, halfway along a line stays
     * there, and on a curve stays on it.
     */
    fun drop() = if (mode.spaceDragged != null) space.drop() else planeDrop()

    private fun planeDrop() {
        mode.sweeping?.let { return sweepDone(it) }
        mode.arcing?.let { to ->
            mode.arcing = null
            // Let go where it was pressed, it was a click on the chain's end, which ends nothing.
            val from = mode.placed.lastOrNull()
            placedAt(to)?.takeIf { from != null && it.at.distanceTo(from.at) > 0.0 }?.let { tangentArc(from, it) }
            return
        }
        val drag = mode.dragged ?: return
        mode.dragged = null
        val held = drag.starts.keys.singleOrNull()?.let { point ->
            when (val snap = mode.snap) {
                is Placed.OnPoint -> SketchConstraint.Coincident(point, snap.id)
                is Placed.OnMiddle -> SketchConstraint.Midpoint(point, snap.line)
                is Placed.OnCurve -> SketchConstraint.OnCurve(point, snap.curve)
                is Placed.Free, null -> null
            }
        }
        mode.snap = null
        held?.let { constraint -> session.editSketch(feature) { it.constrained(constraint) } }
        session.endGesture()
    }
}

/** The pointer's reach on a sketch's plane: within [room] of [centre], the place under it. */
private class PlaneReach(val centre: Vec2, val room: Double) {
    /** Whether [point] may be within the pointer's reach: false where it surely is not. */
    fun holds(point: Vec2) = abs(point.x - centre.x) <= room && abs(point.y - centre.y) <= room
}

/** Whether [curve], as [solved] has it, has a box on the plane within [room] of [centre]: false where it surely is not near. */
private fun mayReach(curve: SketchCurve, solved: SolvedSketch, centre: Vec2, room: Double): Boolean {
    val points = solved.geometry.points
    fun near(min: Vec2, max: Vec2) =
        centre.x >= min.x - room && centre.x <= max.x + room && centre.y >= min.y - room && centre.y <= max.y + room
    return when (curve) {
        is SketchCurve.Line -> {
            val a = points[curve.start] ?: return true
            val b = points[curve.end] ?: return true
            near(Vec2(minOf(a.x, b.x), minOf(a.y, b.y)), Vec2(maxOf(a.x, b.x), maxOf(a.y, b.y)))
        }
        is SketchCurve.Circle -> roundNear(points[curve.centre], solved.geometry.radii[curve.id] ?: curve.radius, ::near)
        is SketchCurve.Arc -> roundNear(points[curve.centre], solved.geometry.radii[curve.id] ?: curve.radius, ::near)
        else -> true
    }
}

/** Whether the box round a circle about [middle] of [radius] is [near]; true where its centre is not known. */
private fun roundNear(middle: Vec2?, radius: Double, near: (Vec2, Vec2) -> Boolean): Boolean =
    middle == null || near(middle - Vec2(radius, radius), middle + Vec2(radius, radius))

// How much further than the pointer's reach measured on the plane a curve's box is still looked at: room for the view's
// perspective across the reach.
private const val REACH_ROOM = 2.0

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
    fun places(item: SketchItem): List<Vec2> = when (item) {
        is SketchItem.Point -> listOfNotNull(solved.geometry.points[item.id])
        is SketchItem.Curve -> sketch.curvesById[item.id]?.let { curvePoints(it, solved) }.orEmpty()
        is SketchItem.Constraint -> sketch.constraints.getOrNull(item.index)?.let(::itemsOf).orEmpty().flatMap(::places)
        is SketchItem.Region -> regionsOf(solved).firstOrNull { it.name == item.name }?.let { loopPoints(it.profile.outer) }.orEmpty()
        is SketchItem.Text -> sketch.textOf(item.id)?.let { textOutlines(it, solved) }.orEmpty().flatten()
    }
    return mode.picked.flatMap(::places).map { lifted(solved.frame, it) }
}

// What a size's place is measured from: halfway between the two ends it measures.
private const val HALF = 0.5

// How strongly a picked region, and the one under the pointer, is filled.
private const val REGION_PICKED = 0.35f

// How strongly the sketches related to the one open are drawn.
private const val FADED = 0.3f

// How strongly a box drawn to pick in is filled.
private const val BOX_FILL = 0.08f
private const val REGION_HOVERED = 0.15f

/** The colour of what is picked in a sketch, apart from the accent its free curves are drawn in. */
val Picked = Color(0xFFFFB86B)

private val STROKE = 1.5.dp
private val BOLD = 2.5.dp
private val AXIS = 1.dp
private val DOT = 3.dp
private val DOT_HOVERED = 5.dp

// A free point's ways to go: how far each arrow reaches from it and how big its head is, and how far along the way,
// in the sketch's own units, the screen is asked which way it runs.
private val WAY_ARROW = 16.dp
private val WAY_HEAD = 4.dp
private const val WAY_PROBE = 1.0
private val SNAP = 7.dp
private val DASH = 5.dp
private const val GHOST = 0.35f
private const val CIRCLE_STEPS = 72

// How far the sketch's axes run either way from its origin, in millimetres.
private const val AXIS_REACH = 10_000.0

// The tools a click picks with rather than places a point: what is under it is what they act on.
private val PICKING = setOf(SketchTool.SELECT, SketchTool.OFFSET, SketchTool.USE_EDGE)

/**
 * [this] sketch's flat part, on its plane: without its free points and the curves through them, which are drawn and
 * picked in 3D. Its constraints stay, by their places, as they are named.
 */
fun SketchDefinition.flat(): SketchDefinition {
    if (!hasFreePoints) return this
    val free = freePointsOf(this)
    return copy(points = points.filter { it.id !in free }, curves = curves.filter { curve -> curve.points.none { it in free } })
}
