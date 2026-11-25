package dittocad.ui

import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.HandleNames
import dittocad.model.evaluation.Tie
import dittocad.model.evaluation.edgePointAt
import dittocad.viewport.EdgeKey

/**
 * The plane square to a curve at a point (CON-05; Model: links): a curved edge and a point picked, the plane through the
 * point facing along the curve where it passes nearest, held there by link parts, so it follows the curve and the point;
 * and the line tangent to the curve there, through that place on it.
 */
internal object CurveWays {
    /** The plane through the point picked square to the curved edge picked where it passes nearest; null otherwise. */
    fun planeSquareToCurve(session: Session): Datum? = session.curveAndPoint()?.let { (edge, point) ->
        val way = edge.edge.curve.derivative(edge.edge.parameterOf(point)).takeIf { it.length > 0.0 } ?: return null
        planeWithNormal(point, way.normalized())
    }

    /** Its link parts: facing along the curve where it passes nearest the point, located at the point. */
    fun planeSquareToCurveTies(session: Session): List<Tie>? {
        val (edge, point) = session.curveAndPoint() ?: return null
        val along = alongNearest(session, edge, point) ?: return null
        val at = session.pickedPlaces().points.singleOrNull() ?: return null
        return listOf(Tie(listOf(HandleNames.FACING), along), Tie(HandleNames.LOCATION, at))
    }

    /** The line along the curved edge picked where it passes nearest the point picked, through that place on it. */
    fun lineTangentToCurve(session: Session): Datum? = session.curveAndPoint()?.let { (edge, point) ->
        val at = edge.edge.parameterOf(point)
        val way = edge.edge.curve.derivative(at).takeIf { it.length > 0.0 } ?: return null
        lineAt(edge.edge.curve.point(at), way, Direction.BOTH)
    }

    /** Its link parts: facing along the curve where it passes nearest the point, and located there on it. */
    fun lineTangentToCurveTies(session: Session): List<Tie>? {
        val (edge, point) = session.curveAndPoint() ?: return null
        val along = alongNearest(session, edge, point) ?: return null
        return listOf(Tie(listOf(HandleNames.FACING), along), Tie(HandleNames.LOCATION, along))
    }

    /** The one curved edge picked, with the one point picked; null where anything else is picked. */
    private fun Session.curveAndPoint(): Pair<EdgeKey, Vec3>? {
        val inputs = constructionInputs().takeIf { it.others == 1 && it.round == 1 } ?: return null
        val point = inputs.points.singleOrNull()?.takeIf { inputs.lines.isEmpty() && inputs.planes.isEmpty() } ?: return null
        val edge = view.selection.rows.flatMap { it.picks.edges }.singleOrNull()?.takeIf { it.edge.curve !is Line } ?: return null
        return edge to point
    }

    /** The place on [edge] nearest [point], as a link names it. */
    private fun alongNearest(session: Session, edge: EdgeKey, point: Vec3) =
        edgePointAt(session.active, BodyId(edge.body), edge.edge.curve.point(edge.edge.parameterOf(point)), NEAR, session.evaluation.bodies)

    // How near, in millimetres, the curve's nearest point is to the edge it is found on.
    private const val NEAR = 1e-6
}
