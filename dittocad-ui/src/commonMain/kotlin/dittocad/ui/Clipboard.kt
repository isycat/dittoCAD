package dittocad.ui

import dittocad.kernel.math.Vec2
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId

/**
 * What was copied, of whatever kind, and where it can go: each kind is pasted only in the edit context it was copied
 * in, as a sketch's elements into a sketch open. One for the whole app: a sketch's elements, parts, and elements and
 * volumes (CopiedParts.kt).
 */
sealed interface Copied {
    /** Whether it can be pasted where [workspace] is now. */
    fun pastesIn(workspace: Workspace): Boolean

    /** Pastes it where [workspace] is now, and picks what was pasted: a linked instance wherever one can stand. */
    fun pasteIn(workspace: Workspace)

    /** Pastes it where [workspace] is now as a copy of its own, linked to nothing, and picks what was pasted. */
    fun pasteCopyIn(workspace: Workspace) = pasteIn(workspace)
}

/**
 * A sketch's elements copied: [curves], the [points] they run through, and the [constraints] among them alone, as
 * solved where they were copied. Pasted into any sketch open, as new elements, the middle of them where the pointer is.
 */
class CopiedSketchElements(
    private val points: List<SketchPoint>,
    private val curves: List<SketchCurve>,
    private val constraints: List<SketchConstraint>,
) : Copied {
    override fun pastesIn(workspace: Workspace) = workspace.front?.view?.sketch?.feature != null

    override fun pasteIn(workspace: Workspace) {
        val session = workspace.front ?: return
        val mode = session.view.sketch
        val sketch = mode.feature ?: return
        val middle = points.fold(Vec2(0.0, 0.0)) { sum, point -> sum + Vec2(point.x, point.y) } * (1.0 / points.size.coerceAtLeast(1))
        // Where the pointer is, or else a little aside, so the copy never lies over what it copies.
        val by = mode.pointer?.let { it - middle } ?: Vec2(ASIDE, ASIDE)
        var pasted = emptyList<SketchItem>()
        session.editSketch(sketch) { definition ->
            val (withPoints, pointIds) = points.fold(definition to emptyMap<SketchPointId, SketchPointId>()) { (next, ids), point ->
                next.addingPoint(point.x + by.x, point.y + by.y).let { (made, id) -> made to ids + (point.id to id) }
            }
            val (withCurves, curveIds) = curves.fold(withPoints to emptyMap<SketchCurveId, SketchCurveId>()) { (next, ids), curve ->
                next.addingCurve { id -> renamed(curve, id, pointIds) }.let { (made, id) -> made to ids + (curve.id to id) }
            }
            pasted = curveIds.values.map { SketchItem.Curve(it) } + pointIds.values.map { SketchItem.Point(it) }
            constraints.fold(withCurves) { next, constraint -> next.constrained(renamed(constraint, pointIds, curveIds)) }
        }
        mode.picked = pasted
    }
}

/**
 * Copies what is picked where [this] is: the open sketch's curves picked, with their points, the sketch's origin among
 * them copied as a point of its own, and the constraints among them.
 */
fun Workspace.copyPicked(): Copied? {
    val session = front ?: return null
    val mode = session.view.sketch
    // Outside a sketch, what the elements panel picks: a part, an element, a volume (owner report 239).
    if (mode.feature == null) return session.copyPiece()
    val definition = sketchOf(session, mode.feature)
    val solved = mode.feature?.let { session.evaluation.sketches[it] }
    val curves = mode.picked.filterIsInstance<SketchItem.Curve>().mapNotNull { item ->
        definition?.curves?.firstOrNull { it.id == item.id }
    }
    if (definition == null || solved == null || curves.isEmpty()) return null
    val used = curves.flatMap(SketchCurve::points).toSet()
    val points = used.mapNotNull { id -> solved.geometry.points[id]?.let { SketchPoint(id, it.x, it.y) } }
    val within = curves.map { SketchItem.Curve(it.id) }.toSet() + used.map { SketchItem.Point(it) }
    val constraints = definition.constraints.filter { constraint -> itemsOf(constraint).all { it in within } }
    return CopiedSketchElements(
        points,
        curves.map { curve ->
            solved.geometry.radii[curve.id]?.let(curve::withRadius) ?: curve
        },
        constraints,
    )
}

/** [curve] as [id], running through the points [points] gives in place of its own. */
private fun renamed(curve: SketchCurve, id: SketchCurveId, points: Map<SketchPointId, SketchPointId>): SketchCurve =
    curve.through(id) { old -> points[old] ?: old }

/** [constraint] on the points and curves [points] and [curves] give in place of its own. */
private fun renamed(
    constraint: SketchConstraint,
    points: Map<SketchPointId, SketchPointId>,
    curves: Map<SketchCurveId, SketchCurveId>,
): SketchConstraint {
    val p = { old: SketchPointId -> points[old] ?: old }
    val c = { old: SketchCurveId -> curves[old] ?: old }
    return when (constraint) {
        is SketchConstraint.Coincident -> constraint.copy(a = p(constraint.a), b = p(constraint.b))
        is SketchConstraint.Horizontal -> constraint.copy(line = c(constraint.line))
        is SketchConstraint.Vertical -> constraint.copy(line = c(constraint.line))
        is SketchConstraint.Parallel -> constraint.copy(a = c(constraint.a), b = c(constraint.b))
        is SketchConstraint.Collinear -> constraint.copy(a = c(constraint.a), b = c(constraint.b))
        is SketchConstraint.Symmetric -> constraint.copy(a = p(constraint.a), b = p(constraint.b), line = c(constraint.line))
        is SketchConstraint.Perpendicular -> constraint.copy(a = c(constraint.a), b = c(constraint.b))
        is SketchConstraint.Equal -> constraint.copy(a = c(constraint.a), b = c(constraint.b))
        is SketchConstraint.OnCurve -> constraint.copy(point = p(constraint.point), curve = c(constraint.curve))
        is SketchConstraint.Midpoint -> constraint.copy(point = p(constraint.point), line = c(constraint.line))
        is SketchConstraint.Tangent -> constraint.copy(line = c(constraint.line), curve = c(constraint.curve), at = constraint.at?.let(p))
        is SketchConstraint.RoundsTouching -> constraint.copy(a = c(constraint.a), b = c(constraint.b))
        is SketchConstraint.Concentric -> constraint.copy(a = c(constraint.a), b = c(constraint.b))
        is SketchConstraint.PointGap -> constraint.copy(point = p(constraint.point), curve = c(constraint.curve))
        is SketchConstraint.CurveGap -> constraint.copy(a = c(constraint.a), b = c(constraint.b))
        is SketchConstraint.Fixed -> constraint.copy(point = p(constraint.point))
        is SketchConstraint.Distance -> constraint.copy(a = p(constraint.a), b = p(constraint.b))
        is SketchConstraint.HorizontalDistance -> constraint.copy(a = p(constraint.a), b = p(constraint.b))
        is SketchConstraint.VerticalDistance -> constraint.copy(a = p(constraint.a), b = p(constraint.b))
        is SketchConstraint.Radius -> constraint.copy(curve = c(constraint.curve))
        is SketchConstraint.Angle -> constraint.copy(a = c(constraint.a), b = c(constraint.b))
        is SketchConstraint.Offset -> constraint.copy(curve = c(constraint.curve), from = c(constraint.from))
        is SketchConstraint.UsesEdge -> constraint.copy(curve = c(constraint.curve))
        is SketchConstraint.LinearPattern ->
            constraint.copy(
                points = constraint.points.map(p),
                copies = constraint.copies.map {
                    it.map(p)
                },
                along = constraint.along?.let(c),
            )
        is SketchConstraint.CircularPattern ->
            constraint.copy(points = constraint.points.map(p), copies = constraint.copies.map { it.map(p) }, centre = p(constraint.centre))
    }
}

// Pasted with no pointer over the view, a copy goes this far aside, across and up.
private const val ASIDE = 5.0
