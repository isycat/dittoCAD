package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sin
import kotlin.math.tan

/**
 * Chamfers and fillets on straight edges between planar faces, by removing the exact volume each edge's blend takes
 * away. The tools of all edges are made from the body before any is removed, so where blended edges meet, the corner
 * is what both tools leave. What is not supported yet is refused with the reason, never approximated.
 */
object Blends {
    fun chamfer(
        body: Body,
        edges: List<Edge>,
        distance: Double,
        name: String,
        tolerance: Tolerance = Tolerance.DEFAULT,
    ): Outcome<Body> = outcomeOf { apply(body, edges, name, tolerance) { corner -> chamferSection(corner, distance) } }

    fun fillet(
        body: Body,
        edges: List<Edge>,
        radius: Double,
        name: String,
        tolerance: Tolerance = Tolerance.DEFAULT,
    ): Outcome<Body> = outcomeOf { apply(body, edges, name, tolerance) { corner -> filletSection(corner, radius) } }

    /** The edges between faces descended from [a] and from [b]: every piece of the edge the two faces had when named. */
    fun edgesBetween(body: Body, a: FaceName, b: FaceName): List<Edge> {
        val users = body.faces.flatMap { face -> face.edges.map { it to face } }.groupBy({ it.first }, { it.second })
        return body.edges.filter { edge ->
            val faces = users[edge].orEmpty()
            faces.size == 2 &&
                ((a in faces[0].origins && b in faces[1].origins) || (b in faces[0].origins && a in faces[1].origins))
        }
    }

    private fun apply(
        body: Body,
        edges: List<Edge>,
        name: String,
        tolerance: Tolerance,
        section: (Corner) -> Profile,
    ): Body {
        if (edges.isEmpty()) fail(FailureKind.INVALID_INPUT, "no edge to blend", remedy = "select at least one edge")
        val tools = edges.mapIndexed { index, edge ->
            val corner = corner(body, edge, tolerance)
            val length = edge.end - edge.start
            when (val tool = Solids.extrude(section(corner), corner.frame, length, "$name.e$index", tolerance)) {
                is Outcome.Done -> tool.value
                is Outcome.Failed -> throw dittocad.kernel.diagnostics.FailureException(tool.failure)
            }
        }
        return tools.fold(body) { current, tool ->
            when (val cut = Booleans.subtract(current, tool, tolerance)) {
                is Outcome.Done -> cut.value
                is Outcome.Failed -> throw dittocad.kernel.diagnostics.FailureException(cut.failure)
            }
        }
    }

    /** Where two planar faces meet along a straight edge: a frame along the edge and the directions into each face. */
    private class Corner(val frame: Frame, val intoA: Vec2, val intoB: Vec2, val angle: Double)

    private fun corner(body: Body, edge: Edge, tolerance: Tolerance): Corner {
        val faces = body.faces.filter { edge in it.edges }
        val at = listOf(edge.midpoint)
        if (edge.curve !is Line) fail(FailureKind.UNSUPPORTED_GEOMETRY, "only straight edges can be blended yet", at)
        if (faces.size != 2 || faces.any { it.surface !is Plane }) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "only edges between two planar faces can be blended yet",
                at,
                faces.map(Face::name),
            )
        }
        val (a, b) = faces
        val along = (edge.curve as Line).direction
        val intoA = into(a, edge)
        val intoB = into(b, edge)
        if ((intoA dot b.normalAt(edge.midpoint)) >= -tolerance.angular) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "the edge is concave; blending it adds material, which is not supported yet",
                at,
                faces.map(Face::name),
            )
        }
        requireSquareEnds(body, edge, along, faces)
        val frame = Frame(edge.startVertex.position, intoA, along cross intoA)
        val angle = acos((intoA dot intoB).coerceIn(-1.0, 1.0))
        return Corner(frame, Vec2(1.0, 0.0), Vec2(intoB dot frame.x, intoB dot frame.y), angle)
    }

    /** The direction square to the edge, in [face]'s plane, pointing into the face. */
    private fun into(face: Face, edge: Edge): Vec3 {
        val use = face.loops.flatMap { it.coedges }.first { it.edge === edge }
        val travel = if (use.forward) edge.curve.derivative(edge.start) else -edge.curve.derivative(edge.end)
        return (face.normalAt(edge.midpoint) cross travel).normalized()
    }

    /** The blend's ends are flat cuts square to the edge, so the faces the edge ends on must be square to it as well. */
    private fun requireSquareEnds(body: Body, edge: Edge, along: Vec3, faces: List<Face>) {
        for (end in listOf(edge.startVertex, edge.endVertex)) {
            val ending = body.faces.filter { face ->
                face !in faces &&
                    face.edges.any { it.startVertex === end || it.endVertex === end }
            }
            val slanted = ending.filter { abs(abs(it.normalAt(end.position) dot along) - 1.0) > SQUARE }
            if (slanted.isNotEmpty()) {
                fail(
                    FailureKind.UNSUPPORTED_GEOMETRY,
                    "the edge ends on a face that is not square to it; blend ends there are not supported yet",
                    listOf(end.position),
                    slanted.map(Face::name),
                )
            }
        }
    }

    private fun chamferSection(corner: Corner, distance: Double): Profile {
        if (distance <=
            0.0
        ) {
            fail(
                FailureKind.INVALID_INPUT,
                "a chamfer of $distance mm removes nothing",
                remedy = "use a positive distance",
            )
        }
        return Profile.polygon(listOf(Vec2(0.0, 0.0), corner.intoA * distance, corner.intoB * distance))
    }

    /** The section a rolling ball of [radius] leaves: from the corner to the two tangent lines and the arc between them. */
    private fun filletSection(corner: Corner, radius: Double): Profile {
        if (radius <=
            0.0
        ) {
            fail(
                FailureKind.INVALID_INPUT,
                "a fillet of radius $radius mm removes nothing",
                remedy = "use a positive radius",
            )
        }
        val tangent = radius / tan(corner.angle / 2)
        val centre = (corner.intoA + corner.intoB) * (radius / sin(corner.angle))
        val onA = corner.intoA * tangent
        val onB = corner.intoB * tangent
        val counterclockwise = ((onA - centre) cross (onB - centre)) > 0.0
        return Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(
                    Segment.LineTo(onA),
                    Segment.ArcTo(onB, centre, counterclockwise),
                    Segment.LineTo(Vec2(0.0, 0.0)),
                ),
            ),
        )
    }

    private const val SQUARE = 1e-9
}
