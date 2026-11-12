package dittocad.drawing

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.model.document.DimensionKind
import dittocad.model.document.DistanceWay
import dittocad.model.document.DrawingDimension
import dittocad.model.document.EdgeAnchor
import dittocad.model.document.EdgePoint
import dittocad.model.document.UsedEdge
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.edgeOf
import dittocad.numbers.Notation
import kotlin.math.abs

/**
 * [dimension] measured on [view] of the part as [evaluation] made it: the edges it names found again among the part's
 * volumes, and their sizes seen in the view, written in [notation]. Where it cannot be measured, the problem says why.
 */
internal class Measuring(
    private val dimension: DrawingDimension,
    private val view: DrawnView,
    private val evaluation: Evaluation,
    private val notation: Notation,
    private val tolerance: Tolerance,
) {
    private var problem: DrawingProblem? = null

    /** The dimension as measured, or the problem that stops it. */
    fun measured(): Pair<DrawnDimension?, DrawingProblem?> {
        val drawn = when (val kind = dimension.kind) {
            is DimensionKind.Distance -> distance(kind)
            is DimensionKind.Radius -> round(kind.edge)?.let { circle ->
                DrawnDimension.Round(
                    dimension,
                    view.onSheet(circle.frame.origin),
                    circle.radius * view.scale,
                    false,
                    circle.radius,
                    "R" + notation.length(circle.radius),
                )
            }
            is DimensionKind.Diameter -> round(kind.edge)?.let { circle ->
                val diameter = 2 * circle.radius
                DrawnDimension.Round(
                    dimension,
                    view.onSheet(circle.frame.origin),
                    circle.radius * view.scale,
                    true,
                    diameter,
                    "Ø" + notation.length(diameter),
                )
            }
        }
        return drawn to problem
    }

    private fun distance(kind: DimensionKind.Distance): DrawnDimension? {
        val a = anchor(kind.from) ?: return null
        val b = anchor(kind.to) ?: return null
        val (seenA, seenB) = view.frame.seen(a, view.middle) to view.frame.seen(b, view.middle)
        val between = seenB - seenA
        val along = when (kind.way) {
            DistanceWay.ALIGNED -> if (between.length > 0.0) between * (1 / between.length) else ACROSS
            DistanceWay.ACROSS -> ACROSS
            DistanceWay.UPRIGHT -> UPRIGHT
        }
        val value = abs(between dot along)
        return DrawnDimension.Linear(dimension, view.onSheet(seenA), view.onSheet(seenB), along, value, notation.length(value))
    }

    private fun <T> problem(said: String, fix: String): T? = null.also {
        problem = DrawingProblem(said, view.view.id, dimension.id, fix)
    }

    private fun edge(used: UsedEdge): Edge? = edgeOf(used, evaluation.bodies) ?: problem(
        "the edge between ${used.edge.first} and ${used.edge.second} it measures is not in the part any more",
        "remove the dimension, or bring the edge back",
    )

    /** The circle of the round edge [used], seen round in the view. */
    private fun round(used: UsedEdge): Circle? {
        val circle = edge(used)?.let { edge ->
            edge.curve as? Circle ?: problem("the edge it measures is not round", "measure a round edge")
        }
        return when {
            circle == null -> null
            abs(abs(circle.frame.z dot view.frame.toward) - 1.0) > tolerance.angular ->
                problem("the round edge it measures is seen slanted in this view", "measure it on a view that sees it round")
            else -> circle
        }
    }

    private fun anchor(anchor: EdgeAnchor): Vec3? {
        val edge = edge(anchor.edge) ?: return null
        val ends = listOf(edge.startVertex.position, edge.endVertex.position).sortedWith(compareBy({ it.x }, { it.y }, { it.z }))
        return when (anchor.point) {
            EdgePoint.FIRST -> ends.first()
            EdgePoint.LAST -> ends.last()
            EdgePoint.MIDDLE -> edge.midpoint
            EdgePoint.CENTRE -> when (val curve = edge.curve) {
                is Circle -> curve.frame.origin
                is Ellipse -> curve.frame.origin
                else -> problem("the edge it measures from has no centre", "measure from a round edge's centre or an end")
            }
        }
    }

    private companion object {
        val ACROSS = Vec2(1.0, 0.0)
        val UPRIGHT = Vec2(0.0, 1.0)
    }
}
