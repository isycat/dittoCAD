package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Icon
import dittocad.kernel.math.Vec2
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.lifted
import dittocad.viewport.Camera
import kotlin.math.roundToInt

/** Marks each constraint's mark on the drawing, by the constraint's number. */
const val CONSTRAINT_MARK = "constraint-mark"

/** A constraint's mark on the drawing: which constraint, its kind, and where on the sketch's plane it stands. */
class ConstraintMark(val index: Int, val kind: ConstraintKind, val at: Vec2)

/**
 * Where [sketch]'s constraints stand on its drawing: a level or upright line's at its middle, those between two curves
 * at each curve but touching, where they touch, and concentric, at the centre; a point's at the point. Sizes are drawn as dimensions instead, so they have no mark.
 */
fun constraintMarks(sketch: SketchDefinition, solved: SolvedSketch): List<ConstraintMark> {
    val points = solved.geometry.points
    val curveAt = { id: SketchCurveId -> sketch.curvesById[id]?.let { markOn(it, solved) } }
    val touchOf = { a: SketchCurveId, b: SketchCurveId ->
        sketch.curveOf(a)?.let { first -> sketch.curveOf(b)?.let { Nearest.between(first, it, solved) } }?.let { (p, q) -> (p + q) * HALF }
    }
    return sketch.constraints.flatMapIndexed { index, constraint ->
        val (kind, places) = when (constraint) {
            is SketchConstraint.Horizontal -> ConstraintKind.HORIZONTAL to listOf(curveAt(constraint.line))
            is SketchConstraint.Vertical -> ConstraintKind.VERTICAL to listOf(curveAt(constraint.line))
            is SketchConstraint.Parallel -> ConstraintKind.PARALLEL to listOf(curveAt(constraint.a), curveAt(constraint.b))
            is SketchConstraint.Collinear -> ConstraintKind.COLLINEAR to listOf(curveAt(constraint.a), curveAt(constraint.b))
            is SketchConstraint.Symmetric -> ConstraintKind.SYMMETRIC to listOf(points[constraint.a], points[constraint.b])
            is SketchConstraint.Perpendicular -> ConstraintKind.PERPENDICULAR to listOf(curveAt(constraint.a), curveAt(constraint.b))
            is SketchConstraint.Equal -> ConstraintKind.EQUAL to listOf(curveAt(constraint.a), curveAt(constraint.b))
            // Touching stands where the curves touch; concentric at the centre they share.
            is SketchConstraint.Tangent ->
                ConstraintKind.TANGENT to listOf(constraint.at?.let(points::get) ?: touchOf(constraint.line, constraint.curve))
            is SketchConstraint.RoundsTouching -> ConstraintKind.TANGENT to listOf(touchOf(constraint.a, constraint.b))
            is SketchConstraint.Concentric ->
                ConstraintKind.CONCENTRIC to listOf(sketch.curveOf(constraint.a)?.centre?.let(points::get))
            is SketchConstraint.Coincident -> ConstraintKind.COINCIDENT to listOf(points[constraint.a])
            is SketchConstraint.OnCurve -> ConstraintKind.ON_CURVE to listOf(points[constraint.point])
            is SketchConstraint.Midpoint -> ConstraintKind.MIDPOINT to listOf(points[constraint.point])
            is SketchConstraint.Fixed -> ConstraintKind.FIXED to listOf(points[constraint.point])
            is SketchConstraint.UsesEdge -> ConstraintKind.FIXED to listOf(curveAt(constraint.curve))
            is SketchConstraint.Distance, is SketchConstraint.HorizontalDistance,
            is SketchConstraint.VerticalDistance, is SketchConstraint.Radius, is SketchConstraint.Angle, is SketchConstraint.Offset,
            is SketchConstraint.PointGap, is SketchConstraint.CurveGap, is SketchConstraint.LinearPattern,
            is SketchConstraint.CircularPattern,
            -> return@flatMapIndexed emptyList()
        }
        places.filterNotNull().map { ConstraintMark(index, kind, it) }
    }
}

internal fun List<CornerCut>.tangentContacts(): List<Vec2> = flatMap { cut ->
    if (cut.centre == null) emptyList() else listOf(cut.a, cut.b)
}

@Composable
private fun PreviewTangencies(corners: SketchCorners, project: (Vec2) -> Vec2?) {
    val kind = ConstraintKind.TANGENT
    val lift = with(LocalDensity.current) { MARK_LIFT.toPx() }
    val step = with(LocalDensity.current) { MARK_STEP.toPx() }
    corners.cuts.tangentContacts().forEach { contact ->
        val pixel = project(contact) ?: return@forEach
        val x = (pixel.x + lift).roundToInt()
        val y = (pixel.y - lift - step).roundToInt()
        Box(
            Modifier.offset { IntOffset(x, y) }.size(MARK)
                .background(Ditto.colors.surfaceHigh, RoundedCornerShape(8.dp)).padding(MARK_PADDING),
        ) {
            Icon(kind.icon, kind.title, size = MARK - MARK_PADDING * 2, tint = Ditto.colors.onSurfaceVariant)
        }
    }
}

/** Where a mark on [curve] stands: a line's middle, a quarter of the way round a circle or an arc. */
private fun markOn(curve: SketchCurve, solved: SolvedSketch): Vec2? = when (curve) {
    is SketchCurve.Line -> solved.geometry.points[curve.start]?.let { a -> solved.geometry.points[curve.end]?.let { b -> (a + b) * HALF } }
    else -> curvePoints(curve, solved).let { it.getOrNull(it.size / QUARTER) }
}

/**
 * The open sketch's constraints, each a small mark beside what it holds, those at one place side by side: hovered, it
 * lights what it holds; clicked, it is picked, as curves and points are, for Delete to take out. Those that cannot all
 * hold are drawn in the error colour.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ConstraintMarks(session: Session, camera: () -> Camera, width: Int, height: Int) {
    val mode = session.view.sketch
    val feature = mode.feature ?: return
    val sketch = sketchOf(session, feature) ?: return
    val solved = session.evaluation.sketches[feature] ?: return
    mode.corners?.let { corners ->
        PreviewTangencies(corners) { camera().project(lifted(solved.frame, it), width, height)?.pixel }
    }
    val colors = Ditto.colors
    val density = LocalDensity.current
    val step = with(density) { MARK_STEP.toPx() }
    val lift = with(density) { MARK_LIFT.toPx() }
    constraintMarks(sketch, solved).groupBy { it.at }.forEach { (at, marks) ->
        val pixel = camera().project(lifted(solved.frame, at), width, height)?.pixel ?: return@forEach
        marks.forEachIndexed { order, mark ->
            val item = SketchItem.Constraint(mark.index)
            val picked = item in mode.picked
            val tint = when {
                mark.index in solved.conflicting -> colors.error
                picked -> Picked
                else -> colors.onSurfaceVariant
            }
            val x = (pixel.x + lift + order * step).roundToInt()
            val y = (pixel.y - lift - step).roundToInt()
            Box(
                Modifier.offset { IntOffset(x, y) }.size(MARK).testTag("$CONSTRAINT_MARK:${mark.index}")
                    .background(if (item == mode.hovered || picked) colors.surfaceHighest else colors.surfaceHigh, RoundedCornerShape(8.dp))
                    .pointerPresses(item) { step ->
                        when (step.kind) {
                            StepKind.ENTER -> mode.hovered = item
                            StepKind.EXIT -> if (mode.hovered == item) mode.hovered = null
                            StepKind.PRESS -> mode.pick(item, adding = step.keyboardModifiers.addsToSelection)
                            else -> Unit
                        }
                    }.padding(MARK_PADDING),
            ) {
                Icon(mark.kind.icon, mark.kind.title, size = MARK - MARK_PADDING * 2, tint = tint)
            }
        }
    }
}

private const val HALF = 0.5
private const val QUARTER = 4
private val MARK = 18.dp
private val MARK_PADDING = 2.dp
private val MARK_STEP = 20.dp
private val MARK_LIFT = 6.dp
